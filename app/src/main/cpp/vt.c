// The JNI side of Vt.kt: a libghostty-vt terminal that hands out its changed rows.

#include <android/imagedecoder.h>
#include <ghostty/vt.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    GhosttyTerminal term;
    GhosttyRenderState state;
    GhosttyRenderStateRowIterator rows;
    GhosttyRenderStateRowCells cells;
    GhosttyRenderStateImageIterator images;
    uint64_t images_seen;
    GhosttyKeyEncoder keys;
    GhosttyMouseEncoder mouse;
    uint16_t cols, lines;
} Vt;

#define FN(name) Java_pub_mkm_denoise_Vt_##name

// How many bytes of pixels a screen keeps. It is libghostty's default, and den's.
#define MAX_IMAGE_BYTES 10000000

// How many images to draw at most. A program can pile up any number of them in one place.
#define MAX_IMAGES 1000

// Programs may send their images as PNG. libghostty leaves reading that to Android.
static bool decode_png(void *user, const GhosttyAllocator *alloc, const uint8_t *data, size_t len, GhosttySysImage *out) {
    (void)user;
    AImageDecoder *d;
    if (AImageDecoder_createFromBuffer(data, len, &d) != ANDROID_IMAGE_DECODER_SUCCESS) return false;
    const AImageDecoderHeaderInfo *info = AImageDecoder_getHeaderInfo(d);
    size_t w = (size_t)AImageDecoderHeaderInfo_getWidth(info), h = (size_t)AImageDecoderHeaderInfo_getHeight(info), size = w * h * 4;
    uint8_t *pixels = NULL;
    // libghostty keeps none that is larger than its limit, but only says so after all the work.
    bool ok = size <= MAX_IMAGE_BYTES &&
              AImageDecoder_setAndroidBitmapFormat(d, ANDROID_BITMAP_FORMAT_RGBA_8888) == ANDROID_IMAGE_DECODER_SUCCESS &&
              AImageDecoder_setUnpremultipliedRequired(d, true) == ANDROID_IMAGE_DECODER_SUCCESS &&
              (pixels = ghostty_alloc(alloc, size)) != NULL &&
              AImageDecoder_decodeImage(d, pixels, w * 4, size) == ANDROID_IMAGE_DECODER_SUCCESS;
    AImageDecoder_delete(d);
    if (ok) *out = (GhosttySysImage){.width = (uint32_t)w, .height = (uint32_t)h, .data = pixels, .data_len = size};
    else if (pixels) ghostty_free(alloc, pixels, size);
    return ok;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)vm, (void)reserved;
    ghostty_sys_set(GHOSTTY_SYS_OPT_DECODE_PNG, (const void *)decode_png);
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL FN(free)(JNIEnv *env, jclass cls, jlong h) {
    (void)env, (void)cls;
    Vt *vt = (Vt *)h;
    ghostty_mouse_encoder_free(vt->mouse);
    ghostty_key_encoder_free(vt->keys);
    ghostty_render_state_image_iterator_free(vt->images);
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
        ghostty_render_state_row_cells_new(NULL, &vt->cells) != GHOSTTY_SUCCESS ||
        ghostty_render_state_image_iterator_new(NULL, &vt->images) != GHOSTTY_SUCCESS ||
        ghostty_key_encoder_new(NULL, &vt->keys) != GHOSTTY_SUCCESS ||
        ghostty_mouse_encoder_new(NULL, &vt->mouse) != GHOSTTY_SUCCESS) {
        FN(free)(env, cls, (jlong)vt);
        return 0;
    }
    // den keeps 5000 lines unless its spec says otherwise. The default here is a single page.
    size_t scrollback = 32 << 20;
    ghostty_terminal_set(vt->term, GHOSTTY_TERMINAL_OPT_SCROLLBACK_MAX_BYTES, &scrollback);
    // As in Ghostty, unless the program chooses something else.
    bool blink = true;
    ghostty_terminal_set(vt->term, GHOSTTY_TERMINAL_OPT_DEFAULT_CURSOR_BLINK, &blink);
    return (jlong)vt;
}

JNIEXPORT void JNICALL FN(reset)(JNIEnv *env, jclass cls, jlong h) {
    (void)env, (void)cls;
    ghostty_terminal_reset(((Vt *)h)->term);
}

// Sets the default colors, as 0xRRGGBB: text, background, cursor, and the 16 ANSI colors.
JNIEXPORT void JNICALL FN(setColors)(JNIEnv *env, jclass cls, jlong h, jintArray colors) {
    (void)cls;
    GhosttyTerminal term = ((Vt *)h)->term;
    jint in[3 + 16];
    GhosttyColorRgb c[3 + 16], palette[256];
    if ((*env)->GetArrayLength(env, colors) != 3 + 16) return;
    (*env)->GetIntArrayRegion(env, colors, 0, 3 + 16, in);
    for (int i = 0; i < 3 + 16; i++) c[i] = (GhosttyColorRgb){(uint8_t)(in[i] >> 16), (uint8_t)(in[i] >> 8), (uint8_t)in[i]};
    ghostty_terminal_set(term, GHOSTTY_TERMINAL_OPT_COLOR_FOREGROUND, &c[0]);
    ghostty_terminal_set(term, GHOSTTY_TERMINAL_OPT_COLOR_BACKGROUND, &c[1]);
    ghostty_terminal_set(term, GHOSTTY_TERMINAL_OPT_COLOR_CURSOR, &c[2]);
    // The other 240 stay as they are.
    if (ghostty_terminal_get(term, GHOSTTY_TERMINAL_DATA_COLOR_PALETTE_DEFAULT, palette) != GHOSTTY_SUCCESS) return;
    for (int i = 0; i < 16; i++) palette[i] = c[3 + i];
    ghostty_terminal_set(term, GHOSTTY_TERMINAL_OPT_COLOR_PALETTE, palette);
}

JNIEXPORT jboolean JNICALL FN(resize)(JNIEnv *env, jclass cls, jlong h, jint cols, jint rows, jint w, jint hpx) {
    (void)env, (void)cls;
    Vt *vt = (Vt *)h;
    if (ghostty_terminal_resize(vt->term, (uint16_t)cols, (uint16_t)rows, (uint32_t)w, (uint32_t)hpx) != GHOSTTY_SUCCESS)
        return JNI_FALSE;
    vt->cols = (uint16_t)cols;
    vt->lines = (uint16_t)rows;
    return JNI_TRUE;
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

// Set in a cell's flags when it has more code points than the one in `cells`;
// `grapheme` gets them all. libghostty's own flags use the low bits.
#define FLAG_MORE (1 << 30)
// Set for a character that also takes the next cell.
#define FLAG_WIDE (1 << 29)

// Fills `cells` (4 ints a cell: code point, foreground, background, style
// flags) and sets `dirty`, for the rows that changed since the last call, or
// for all of them. Sets `cursor` to its cell's index, or -1 if it is hidden, its
// shape (GHOSTTY_CURSOR_STYLE_*), whether it blinks, its color, and the
// background's. Leaves it as it is when there is no memory.
JNIEXPORT void JNICALL FN(render)(JNIEnv *env, jclass cls, jlong h, jintArray cells, jbooleanArray dirty, jintArray cursor, jboolean all) {
    (void)cls;
    Vt *vt = (Vt *)h;
    if (ghostty_render_state_update(vt->state, vt->term) != GHOSTTY_SUCCESS) return;
    if (all) {
        GhosttyRenderStateDirty full = GHOSTTY_RENDER_STATE_DIRTY_FULL;
        ghostty_render_state_set(vt->state, GHOSTTY_RENDER_STATE_OPT_DIRTY, &full);
    }
    GhosttyRenderStateColors colors = GHOSTTY_INIT_SIZED(GhosttyRenderStateColors);
    ghostty_render_state_get(vt->state, GHOSTTY_RENDER_STATE_DATA_COLORS, &colors);
    ghostty_render_state_get(vt->state, GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR, &vt->rows);

    jint *line = malloc(vt->cols * 4 * sizeof *line);
    if (!line) return;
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
            GhosttyCell cell = 0;
            GhosttyCellWide wide = GHOSTTY_CELL_WIDE_NARROW;
            ghostty_render_state_row_cells_get(vt->cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_RAW, &cell);
            ghostty_cell_get(cell, GHOSTTY_CELL_DATA_WIDE, &wide);
            bool inverse = style.flags & GHOSTTY_STYLE_FLAG_INVERSE;
            line[n * 4] = (jint)cp;
            line[n * 4 + 1] = argb(inverse ? bg : fg);
            line[n * 4 + 2] = argb(inverse ? fg : bg);
            line[n * 4 + 3] = style.flags | (text.len > 1 ? FLAG_MORE : 0) | (wide == GHOSTTY_CELL_WIDE_WIDE ? FLAG_WIDE : 0);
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
    bool shown = cur.visible && cur.viewport_has_value;
    jint out[5] = {
        // On the second half of a wide character, it covers both.
        shown ? cur.viewport_y * vt->cols + cur.viewport_x - (cur.wide_tail && cur.viewport_x > 0) : -1,
        (jint)cur.visual_style,
        cur.blinking,
        argb(colors.cursor_has_value ? colors.cursor : colors.foreground),
        argb(colors.background),
    };
    (*env)->SetIntArrayRegion(env, cursor, 0, 5, out);
}

// The images in the viewport as of the last `render`, or NULL when they are the same as
// the last time, unless `all`. 12 numbers each: the image's id, its generation (another one
// when its pixels change), layer, z, where it goes (x, y, width, height), and which part of
// it (x, y, width, height), all in pixels.
JNIEXPORT jlongArray JNICALL FN(images)(JNIEnv *env, jclass cls, jlong h, jboolean all) {
    (void)cls;
    Vt *vt = (Vt *)h;
    uint64_t seen = 0;
    ghostty_render_state_get(vt->state, GHOSTTY_RENDER_STATE_DATA_IMAGE_PLACEMENTS_GENERATION, &seen);
    if (!all && seen == vt->images_seen) return NULL;
    uint32_t cell_w = 0, cell_h = 0;
    ghostty_terminal_get(vt->term, GHOSTTY_TERMINAL_DATA_WIDTH_PX, &cell_w);
    ghostty_terminal_get(vt->term, GHOSTTY_TERMINAL_DATA_HEIGHT_PX, &cell_h);
    cell_w /= vt->cols;
    cell_h /= vt->lines;

    jlong *list = NULL;
    size_t n = 0;
    ghostty_render_state_get(vt->state, GHOSTTY_RENDER_STATE_DATA_IMAGE_ITERATOR, &vt->images);
    while (n < 12 * MAX_IMAGES && ghostty_render_state_image_iterator_next(vt->images)) {
        GhosttyImageProtocol protocol;
        GhosttyImageLayer layer;
        uint32_t id, dx, dy, w, height, sx, sy, sw, sh;
        uint64_t generation;
        int32_t col, row, z;
        const GhosttyRenderStateImageData keys[] = {
            GHOSTTY_RENDER_STATE_IMAGE_DATA_PROTOCOL,      GHOSTTY_RENDER_STATE_IMAGE_DATA_IMAGE_ID,
            GHOSTTY_RENDER_STATE_IMAGE_DATA_IMAGE_GENERATION, GHOSTTY_RENDER_STATE_IMAGE_DATA_LAYER,
            GHOSTTY_RENDER_STATE_IMAGE_DATA_Z,             GHOSTTY_RENDER_STATE_IMAGE_DATA_VIEWPORT_COL,
            GHOSTTY_RENDER_STATE_IMAGE_DATA_VIEWPORT_ROW,  GHOSTTY_RENDER_STATE_IMAGE_DATA_CELL_OFFSET_X,
            GHOSTTY_RENDER_STATE_IMAGE_DATA_CELL_OFFSET_Y, GHOSTTY_RENDER_STATE_IMAGE_DATA_PIXEL_WIDTH,
            GHOSTTY_RENDER_STATE_IMAGE_DATA_PIXEL_HEIGHT,  GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_X,
            GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_Y,      GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_WIDTH,
            GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_HEIGHT,
        };
        void *values[] = {&protocol, &id, &generation, &layer, &z, &col, &row, &dx, &dy, &w, &height, &sx, &sy, &sw, &sh};
        if (ghostty_render_state_image_get_multi(vt->images, sizeof keys / sizeof *keys, keys, values, NULL) != GHOSTTY_SUCCESS ||
            protocol != GHOSTTY_IMAGE_PROTOCOL_KITTY)
            continue;
        jlong *more = realloc(list, (n + 12) * sizeof *list);
        if (!more) break;
        list = more;
        const jlong it[12] = {id, (jlong)generation, layer, z, (jlong)col * cell_w + dx, (jlong)row * cell_h + dy, w, height, sx, sy, sw, sh};
        memcpy(list + n, it, sizeof it);
        n += 12;
    }
    jlongArray out = (*env)->NewLongArray(env, (jsize)n);
    if (out) {
        (*env)->SetLongArrayRegion(env, out, 0, (jsize)n, list);
        vt->images_seen = seen;
    }
    free(list);
    return out;
}

// An image's width and height, and then its pixels as 0xAARRGGBB. NULL when it is gone.
JNIEXPORT jintArray JNICALL FN(pixels)(JNIEnv *env, jclass cls, jlong h, jint id) {
    (void)cls;
    GhosttyKittyGraphics storage = NULL;
    if (ghostty_terminal_get(((Vt *)h)->term, GHOSTTY_TERMINAL_DATA_KITTY_GRAPHICS, &storage) != GHOSTTY_SUCCESS) return NULL;
    GhosttyKittyGraphicsImage image = ghostty_kitty_graphics_image(storage, (uint32_t)id);
    uint32_t w = 0, height = 0;
    GhosttyKittyImageFormat format;
    GhosttyString data = {0};
    const GhosttyKittyGraphicsImageData keys[] = {
        GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_WIDTH, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_HEIGHT,
        GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_FORMAT, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_PIXELS,
    };
    void *values[] = {&w, &height, &format, &data};
    if (!image || ghostty_kitty_graphics_image_get_multi(image, 4, keys, values, NULL) != GHOSTTY_SUCCESS) return NULL;
    size_t n = (size_t)w * height, each;
    switch (format) {
    case GHOSTTY_KITTY_IMAGE_FORMAT_GRAY: each = 1; break;
    case GHOSTTY_KITTY_IMAGE_FORMAT_GRAY_ALPHA: each = 2; break;
    case GHOSTTY_KITTY_IMAGE_FORMAT_RGB: each = 3; break;
    case GHOSTTY_KITTY_IMAGE_FORMAT_RGBA: each = 4; break;
    default: return NULL;
    }
    if (n == 0 || n > INT32_MAX - 2 || data.len < n * each) return NULL;
    jintArray out = (*env)->NewIntArray(env, (jsize)n + 2);
    jint *to = out ? (*env)->GetPrimitiveArrayCritical(env, out, NULL) : NULL;
    if (!to) return NULL;
    to[0] = (jint)w;
    to[1] = (jint)height;
    for (size_t i = 0; i < n; i++) {
        const uint8_t *p = data.ptr + i * each;
        const uint8_t *g = each > 2 ? p + 1 : p, *b = each > 2 ? p + 2 : p;
        uint32_t a = each % 2 ? 255 : p[each - 1];
        to[i + 2] = (jint)(a << 24 | (uint32_t)*p << 16 | (uint32_t)*g << 8 | *b);
    }
    (*env)->ReleasePrimitiveArrayCritical(env, out, to, 0);
    return out;
}

static bool ref_at(Vt *vt, jint x, jint y, GhosttyGridRef *ref) {
    GhosttyPoint at = {.tag = GHOSTTY_POINT_TAG_VIEWPORT, .value = {.coordinate = {.x = (uint16_t)x, .y = (uint32_t)y}}};
    *ref = (GhosttyGridRef){0};
    return ghostty_terminal_grid_ref(vt->term, at, ref) == GHOSTTY_SUCCESS;
}

// All code points of a cell of the viewport.
JNIEXPORT jintArray JNICALL FN(grapheme)(JNIEnv *env, jclass cls, jlong h, jint x, jint y) {
    (void)cls;
    GhosttyGridRef ref;
    uint32_t text[32];
    size_t n = 0;
    if (!ref_at((Vt *)h, x, y, &ref) || ghostty_grid_ref_graphemes(&ref, text, 32, &n) != GHOSTTY_SUCCESS) n = 0;
    jintArray out = (*env)->NewIntArray(env, (jsize)n);
    if (out) (*env)->SetIntArrayRegion(env, out, 0, (jsize)n, (const jint *)text);
    return out;
}

static jbyteArray bytes(JNIEnv *env, const uint8_t *p, size_t n) {
    jbyteArray out = (*env)->NewByteArray(env, (jsize)n);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, (jsize)n, (const jbyte *)p);
    return out;
}

// The address a program linked a cell of the viewport to (OSC 8), empty for none.
JNIEXPORT jbyteArray JNICALL FN(link)(JNIEnv *env, jclass cls, jlong h, jint x, jint y) {
    (void)cls;
    GhosttyGridRef ref;
    uint8_t uri[4096];
    size_t n = 0;
    if (!ref_at((Vt *)h, x, y, &ref) || ghostty_grid_ref_hyperlink_uri(&ref, uri, sizeof uri, &n) != GHOSTTY_SUCCESS) n = 0;
    return bytes(env, uri, n);
}

// The text in the viewport as UTF-8, without the line breaks that are only
// there because a line didn't fit. NULL when it can't be had.
JNIEXPORT jbyteArray JNICALL FN(copy)(JNIEnv *env, jclass cls, jlong h) {
    (void)cls;
    Vt *vt = (Vt *)h;
    GhosttySelection all = {0};
    GhosttyFormatter f;
    if (!ref_at(vt, 0, 0, &all.start) || !ref_at(vt, vt->cols - 1, vt->lines - 1, &all.end) ||
        ghostty_formatter_terminal_new(NULL, &f, vt->term) != GHOSTTY_SUCCESS)
        return NULL;
    bool unwrap = true;
    uint8_t *text = NULL;
    size_t n = 0;
    jbyteArray out = NULL;
    if (ghostty_formatter_set(f, GHOSTTY_FORMATTER_OPT_UNWRAP, &unwrap) == GHOSTTY_SUCCESS &&
        ghostty_formatter_set(f, GHOSTTY_FORMATTER_OPT_SELECTION, &all) == GHOSTTY_SUCCESS &&
        ghostty_formatter_format_alloc(f, NULL, &text, &n) == GHOSTTY_SUCCESS) {
        out = bytes(env, text, n);
        ghostty_free(NULL, text, n);
    }
    ghostty_formatter_free(f);
    return out;
}

static bool mode(Vt *vt, GhosttyMode m) {
    GhosttyTerminalModeConfig c = {.mode = m};
    return ghostty_terminal_get(vt->term, GHOSTTY_TERMINAL_DATA_MODE, &c) == GHOSTTY_SUCCESS && c.value;
}

// Whether the viewport is at the bottom, where the program draws.
JNIEXPORT jboolean JNICALL FN(atBottom)(JNIEnv *env, jclass cls, jlong h) {
    (void)env, (void)cls;
    bool active = true;
    ghostty_terminal_get(((Vt *)h)->term, GHOSTTY_TERMINAL_DATA_VIEWPORT_ACTIVE, &active);
    return active;
}

JNIEXPORT void JNICALL FN(toBottom)(JNIEnv *env, jclass cls, jlong h) {
    (void)env, (void)cls;
    ghostty_terminal_scroll_viewport(((Vt *)h)->term, (GhosttyTerminalScrollViewport){.tag = GHOSTTY_TERMINAL_SCROLL_VIEWPORT_BOTTOM});
}

static size_t encode_key(Vt *vt, jint key, jint mods, jint cp, const char *utf8, size_t len, uint8_t *buf, size_t cap) {
    GhosttyKeyEvent e;
    if (ghostty_key_event_new(NULL, &e) != GHOSTTY_SUCCESS) return 0;
    ghostty_key_event_set_action(e, GHOSTTY_KEY_ACTION_PRESS);
    ghostty_key_event_set_key(e, (GhosttyKey)key);
    ghostty_key_event_set_mods(e, (GhosttyMods)mods);
    if (cp) ghostty_key_event_set_unshifted_codepoint(e, (uint32_t)cp);
    if (len) ghostty_key_event_set_utf8(e, (GhosttyString){.ptr = (const uint8_t *)utf8, .len = len});
    ghostty_key_encoder_set_from_terminal(vt->keys, vt->term);
    size_t n = 0;
    if (ghostty_key_encoder_encode(vt->keys, e, buf, cap, &n) != GHOSTTY_SUCCESS) n = 0;
    ghostty_key_event_free(e);
    return n;
}

// The bytes a key press sends, in the way the program asked for. `cp` is the
// character on the key without modifiers, or 0.
JNIEXPORT jbyteArray JNICALL FN(key)(JNIEnv *env, jclass cls, jlong h, jint key, jint mods, jint cp) {
    (void)cls;
    uint8_t buf[128];
    char c = (char)cp;
    size_t n = encode_key((Vt *)h, key, mods, cp, &c, cp > 32 && cp < 127 ? 1 : 0, buf, sizeof buf);
    return bytes(env, buf, n);
}

static bool tracks_mouse(Vt *vt) {
    bool tracking = false;
    ghostty_terminal_get(vt->term, GHOSTTY_TERMINAL_DATA_MOUSE_TRACKING, &tracking);
    return tracking;
}

// What the program wants to know of the mouse: 0 for nothing, 1 for clicks,
// 2 for clicks and how it moves with a button down.
JNIEXPORT jint JNICALL FN(wantsMouse)(JNIEnv *env, jclass cls, jlong h) {
    (void)env, (void)cls;
    Vt *vt = (Vt *)h;
    if (!tracks_mouse(vt)) return 0;
    return mode(vt, GHOSTTY_MODE_MOUSE_EVENT_BUTTON) || mode(vt, GHOSTTY_MODE_MOUSE_EVENT_ANY) ? 2 : 1;
}

// Encodes the event `times` times. Nothing comes out when the program didn't ask for it.
static size_t encode_mouse(Vt *vt, GhosttyMouseAction action, GhosttyMouseButton button, jint x, jint y, int times, uint8_t *buf, size_t cap) {
    GhosttyMouseEvent e;
    if (ghostty_mouse_event_new(NULL, &e) != GHOSTTY_SUCCESS) return 0;
    GhosttyMouseEncoderSize size = GHOSTTY_INIT_SIZED(GhosttyMouseEncoderSize);
    size.screen_width = vt->cols;
    size.screen_height = vt->lines;
    size.cell_width = size.cell_height = 1;
    bool pressed = action == GHOSTTY_MOUSE_ACTION_MOTION;
    ghostty_mouse_encoder_set_from_terminal(vt->mouse, vt->term);
    ghostty_mouse_encoder_set(vt->mouse, GHOSTTY_MOUSE_ENCODER_OPT_SIZE, &size);
    ghostty_mouse_encoder_set(vt->mouse, GHOSTTY_MOUSE_ENCODER_OPT_ANY_BUTTON_PRESSED, &pressed);
    ghostty_mouse_event_set_action(e, action);
    ghostty_mouse_event_set_button(e, button);
    ghostty_mouse_event_set_position(e, (GhosttyMousePosition){(float)x + 0.5f, (float)y + 0.5f});
    size_t n = 0;
    for (int i = 0; i < times; i++) {
        size_t m = 0;
        if (ghostty_mouse_encoder_encode(vt->mouse, e, buf + n, cap - n, &m) != GHOSTTY_SUCCESS) break;
        n += m;
    }
    ghostty_mouse_event_free(e);
    return n;
}

// The bytes that tell the program what a mouse button does on cell x, y.
JNIEXPORT jbyteArray JNICALL FN(mouse)(JNIEnv *env, jclass cls, jlong h, jint action, jint button, jint x, jint y) {
    (void)cls;
    uint8_t buf[128];
    return bytes(env, buf, encode_mouse((Vt *)h, (GhosttyMouseAction)action, (GhosttyMouseButton)button, x, y, 1, buf, sizeof buf));
}

// Scrolls by `lines` (up is negative) with the finger on cell x, y. When
// `typing` into a program that scrolls by itself, returns the bytes that ask
// it to. Otherwise moves the viewport and returns nothing.
JNIEXPORT jbyteArray JNICALL FN(scroll)(JNIEnv *env, jclass cls, jlong h, jint lines, jint x, jint y, jboolean typing) {
    (void)cls;
    Vt *vt = (Vt *)h;
    uint8_t buf[1024];
    size_t n = 0;
    int count = abs(lines) < 20 ? abs(lines) : 20;
    GhosttyTerminalScreen screen = GHOSTTY_TERMINAL_SCREEN_PRIMARY;
    ghostty_terminal_get(vt->term, GHOSTTY_TERMINAL_DATA_ACTIVE_SCREEN, &screen);
    if (typing && tracks_mouse(vt)) {
        n = encode_mouse(vt, GHOSTTY_MOUSE_ACTION_PRESS, lines < 0 ? GHOSTTY_MOUSE_BUTTON_FOUR : GHOSTTY_MOUSE_BUTTON_FIVE, x, y, count, buf, sizeof buf);
        return bytes(env, buf, n);
    }
    if (typing && screen == GHOSTTY_TERMINAL_SCREEN_ALTERNATE && mode(vt, GHOSTTY_MODE_MOUSE_ALTERNATE_SCROLL)) {
        jint key = lines < 0 ? GHOSTTY_KEY_ARROW_UP : GHOSTTY_KEY_ARROW_DOWN;
        for (int i = 0; i < count; i++) n += encode_key(vt, key, 0, 0, NULL, 0, buf + n, sizeof buf - n);
        return bytes(env, buf, n);
    }
    GhosttyTerminalScrollViewport by = {.tag = GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA, .value = {.delta = lines}};
    ghostty_terminal_scroll_viewport(vt->term, by);
    return NULL;
}

// The bytes that paste `text`. Control characters, which could press keys,
// are taken out.
JNIEXPORT jbyteArray JNICALL FN(paste)(JNIEnv *env, jclass cls, jlong h, jbyteArray text) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, text);
    char *in = malloc((size_t)len + 1);
    uint8_t *out = malloc((size_t)len + 32);
    jbyteArray result = NULL;
    size_t n = 0;
    if (in && out) {
        (*env)->GetByteArrayRegion(env, text, 0, len, (jbyte *)in);
        if (ghostty_paste_encode(in, (size_t)len, mode((Vt *)h, GHOSTTY_MODE_BRACKETED_PASTE), out, (size_t)len + 32, &n) == GHOSTTY_SUCCESS)
            result = bytes(env, out, n);
    }
    free(in);
    free(out);
    return result;
}
