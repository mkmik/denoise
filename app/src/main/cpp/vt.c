// The JNI side of Vt.kt: a libghostty-vt terminal that hands out its changed rows.

#include <ghostty/vt.h>
#include <jni.h>
#include <stdlib.h>

typedef struct {
    GhosttyTerminal term;
    GhosttyRenderState state;
    GhosttyRenderStateRowIterator rows;
    GhosttyRenderStateRowCells cells;
    uint16_t cols, lines;
} Vt;

#define FN(name) Java_pub_mkm_denoise_Vt_##name

JNIEXPORT void JNICALL FN(free)(JNIEnv *env, jclass cls, jlong h) {
    (void)env, (void)cls;
    Vt *vt = (Vt *)h;
    ghostty_render_state_row_cells_free(vt->cells);
    ghostty_render_state_row_iterator_free(vt->rows);
    ghostty_render_state_free(vt->state);
    ghostty_terminal_free(vt->term);
    free(vt);
}

JNIEXPORT jlong JNICALL FN(create)(JNIEnv *env, jclass cls, jint cols, jint rows) {
    Vt *vt = calloc(1, sizeof *vt);
    if (!vt) return 0;
    vt->cols = (uint16_t)cols;
    vt->lines = (uint16_t)rows;
    if (ghostty_terminal_new(NULL, &vt->term, vt->cols, vt->lines) != GHOSTTY_SUCCESS ||
        ghostty_render_state_new(NULL, &vt->state) != GHOSTTY_SUCCESS ||
        ghostty_render_state_row_iterator_new(NULL, &vt->rows) != GHOSTTY_SUCCESS ||
        ghostty_render_state_row_cells_new(NULL, &vt->cells) != GHOSTTY_SUCCESS) {
        FN(free)(env, cls, (jlong)vt);
        return 0;
    }
    return (jlong)vt;
}

JNIEXPORT void JNICALL FN(write)(JNIEnv *env, jclass cls, jlong h, jbyteArray data, jint off) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, data);
    if (off < 0 || off >= len) return;
    jbyte *p = (*env)->GetByteArrayElements(env, data, NULL);
    if (!p) return;
    ghostty_terminal_vt_write(((Vt *)h)->term, (const uint8_t *)p + off, (size_t)(len - off));
    (*env)->ReleaseByteArrayElements(env, data, p, JNI_ABORT);
}

static jint argb(GhosttyColorRgb c) {
    return (jint)(0xff000000u | (uint32_t)c.r << 16 | (uint32_t)c.g << 8 | c.b);
}

// Fills `cells` (4 ints a cell: code point, foreground, background, style
// flags) and sets `dirty`, for the rows that changed since the last call.
// Returns the cursor's cell index, or -1 if it is hidden.
//
// ponytail: only the first code point of a cell, so combined emoji and accents
// written as separate code points lose their other parts. M1 can add them.
JNIEXPORT jint JNICALL FN(render)(JNIEnv *env, jclass cls, jlong h, jintArray cells, jbooleanArray dirty) {
    (void)cls;
    Vt *vt = (Vt *)h;
    if (ghostty_render_state_update(vt->state, vt->term) != GHOSTTY_SUCCESS) return -1;
    GhosttyRenderStateColors colors = GHOSTTY_INIT_SIZED(GhosttyRenderStateColors);
    ghostty_render_state_get(vt->state, GHOSTTY_RENDER_STATE_DATA_COLORS, &colors);
    ghostty_render_state_get(vt->state, GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR, &vt->rows);

    jint *line = malloc(vt->cols * 4 * sizeof *line);
    if (!line) return -1;
    uint16_t y;
    while (ghostty_render_state_row_iterator_next_dirty(vt->rows, &y)) {
        if (y >= vt->lines) continue;
        ghostty_render_state_row_get(vt->rows, GHOSTTY_RENDER_STATE_ROW_DATA_CELLS, &vt->cells);
        jsize n = 0;
        while (n < vt->cols && ghostty_render_state_row_cells_next(vt->cells)) {
            uint32_t cp = 0;
            GhosttyCodepointBuffer text = {.ptr = &cp, .cap = 1};
            GhosttyColorRgb fg = colors.foreground, bg = colors.background;
            GhosttyStyle style;
            // These two leave the default in place when the cell has no color of its own.
            ghostty_render_state_row_cells_get(vt->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_FG_COLOR, &fg);
            ghostty_render_state_row_cells_get(vt->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_BG_COLOR, &bg);
            ghostty_render_state_row_cells_get(vt->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_STYLE, &style);
            ghostty_render_state_row_cells_get(vt->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_BUF, &text);
            bool inverse = style.flags & GHOSTTY_STYLE_FLAG_INVERSE;
            line[n * 4] = (jint)cp;
            line[n * 4 + 1] = argb(inverse ? bg : fg);
            line[n * 4 + 2] = argb(inverse ? fg : bg);
            line[n * 4 + 3] = style.flags;
            n++;
        }
        (*env)->SetIntArrayRegion(env, cells, y * vt->cols * 4, n * 4, line);
        jboolean yes = JNI_TRUE;
        (*env)->SetBooleanArrayRegion(env, dirty, y, 1, &yes);
    }
    free(line);
    ghostty_render_state_clean(vt->state);

    GhosttyRenderStateCursor cur = GHOSTTY_INIT_SIZED(GhosttyRenderStateCursor);
    ghostty_render_state_get(vt->state, GHOSTTY_RENDER_STATE_DATA_CURSOR, &cur);
    return cur.visible && cur.viewport_has_value ? cur.viewport_y * vt->cols + cur.viewport_x : -1;
}
