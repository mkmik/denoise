package pub.mkm.denoise

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val LINK = Regex("(?:https?://|file:///)[^\\s<>\"'`│|]+")

/** The address in [text] that covers the character at [at]. */
fun linkAt(text: String, at: Int): String? = LINK.findAll(text).firstOrNull { at in it.range }
    ?.let { m -> m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']').takeIf { at < m.range.first + it.length } }

/** An image that a program shows: which part of [picture] goes where in the terminal's bitmap. */
private class Placed(val picture: Bitmap, val overText: Boolean, val from: Rect, val to: RectF)

/**
 * One terminal: libghostty-vt keeps the screen, and [draw] paints the rows that changed into
 * [bitmap]. Not thread safe; everything runs on the main thread.
 */
class Vt(cols: Int, rows: Int, textSize: Float, private var face: Face, colors: TerminalColors?) : AutoCloseable {
    private val paint = paint(textSize, face)

    var cols = 0
        private set
    var rows = 0
        private set
    var cellW = 0
        private set
    var cellH = 0
        private set
    private var ascent = 0f

    /** How thick [Lines] are, in pixels: as an underline, rounded up, like in Ghostty. */
    private var thin = 1

    /** Where an underline starts, from the top of its row. Some fonts want it in the next row. */
    private var underline = 0
    val textSize get() = paint.textSize

    /** Where a cursor that is a line under the character starts, from the top of its cell. */
    val cursorLine get() = underline

    /** A new one each time the size changes, or after a [rest]. */
    lateinit var bitmap: Bitmap
        private set
    private lateinit var canvas: Canvas
    private var cells = IntArray(0)
    private var dirty = BooleanArray(0)
    private var redraw = true
    private var images = emptyList<Placed>()

    /** The images' pixels, by what [images] calls their generation. */
    private var pictures = emptyMap<Long, Bitmap>()
    private var resting = false

    /** What vt.c tells about the cursor. */
    private val about = intArrayOf(-1, 0, 0, 0, 0)

    /** The cursor's cell, counted from the top left, or -1. */
    val cursor get() = about[0]

    /** Its shape: one of [Cursor]. */
    val cursorShape get() = about[1]
    val cursorBlinks get() = about[2] != 0
    val cursorColor get() = about[3]

    /** How many cells it covers. After a [layout], the cursor may be off the screen until the next [draw]. */
    val cursorCells get() = if (cells.getOrElse(cursor * 4 + 3) { 0 } and WIDE != 0) 2 else 1

    /** What a block cursor looks like: its cells in its color, with the text in the background's. */
    var block: Bitmap? = null
        private set

    private var handle = create(cols, rows).also { check(it != 0L) { "libghostty-vt: no memory" } }

    init {
        if (colors != null) setColors(handle, colors.toArray())
        layout(cols, rows, textSize, face)
    }

    /** Changes the size, in cells, that of the letters, in pixels, and their font. */
    fun layout(cols: Int, rows: Int, textSize: Float, face: Face) {
        if (handle == 0L || (cols == this.cols && rows == this.rows && textSize == paint.textSize && face === this.face)) return
        this.face = face
        paint.typeface = face.regular
        paint.textSize = textSize
        val (w, h) = cell(textSize, face)
        cellW = w
        cellH = h
        ascent = -paint.fontMetrics.ascent
        // The bit less is for sizes that a float can't hold exactly.
        thin = max(1, ceil(paint.underlineThickness - 0.001f).toInt())
        underline = min((ascent + paint.underlinePosition).roundToInt(), cellH + cellH / 4 - thin)
        check(resize(handle, cols, rows, cellW, cellH)) { "libghostty-vt: no memory" }
        this.cols = cols
        this.rows = rows
        cells = IntArray(cols * rows * 4)
        dirty = BooleanArray(rows)
        paper()
    }

    private fun paper() {
        bitmap = if (resting) Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) else Bitmap.createBitmap(cols * cellW, rows * cellH, Bitmap.Config.ARGB_8888)
        canvas = Canvas(bitmap)
        images = emptyList()
        pictures = emptyMap()
        redraw = true
    }

    /** Stops drawing, and gives up the [bitmap]'s memory, or starts again with the next [draw]. */
    fun rest(on: Boolean) {
        if (handle == 0L || on == resting) return
        resting = on
        paper()
    }

    /** Clears everything, for a new snapshot. */
    fun reset() {
        if (handle != 0L) reset(handle)
    }

    fun write(data: ByteArray, off: Int) {
        if (handle != 0L) write(handle, data, off)
    }

    /** Paints the changed rows and returns how many there were. */
    fun draw(): Int {
        if (handle == 0L || resting) return 0
        render(handle, cells, dirty, about, redraw)
        images(handle, redraw)?.let {
            place(it)
            dirty.fill(true)
        }
        redraw = false
        // An underline can reach into the row below.
        if (underline + thin > cellH) for (y in rows - 1 downTo 1) if (dirty[y - 1]) dirty[y] = true
        var n = 0
        for (y in 0 until rows) if (dirty[y]) {
            drawRow(y)
            dirty[y] = false
            n++
        }
        drawBlock()
        return n
    }

    private fun drawBlock() {
        if (cursor < 0 || cursorShape != Cursor.BLOCK) return
        val w = cursorCells * cellW
        val to = block?.takeIf { it.width == w && it.height == cellH } ?: Bitmap.createBitmap(w, cellH, Bitmap.Config.ARGB_8888).also { block = it }
        to.eraseColor(cursorColor)
        val screen = canvas
        canvas = Canvas(to)
        drawText(cursor % cols, cursor / cols, 0, 0, about[4])
        canvas = screen
    }

    /** Takes over the [list] of images from vt.c, sorted by what is drawn first. */
    private fun place(list: LongArray) {
        val each = list.asList().chunked(12).sortedWith(compareBy({ it[2] }, { it[3] }, { it[0] }))
        val old = pictures
        pictures = buildMap {
            for (i in each) if (i[1] !in this) (old[i[1]] ?: picture(i[0].toInt()))?.let { put(i[1], it) }
        }
        images = each.mapNotNull { i ->
            val (x, y, w, h) = i.subList(4, 8).map { it.toFloat() }
            val (fx, fy, fw, fh) = i.subList(8, 12).map { it.toInt() }
            pictures[i[1]]?.let { Placed(it, i[2] == ABOVE_TEXT, Rect(fx, fy, fx + fw, fy + fh), RectF(x, y, x + w, y + h)) }
        }
    }

    private fun picture(id: Int): Bitmap? = pixels(handle, id)?.let { Bitmap.createBitmap(it, 2, it[0], it[0], it[1], Bitmap.Config.ARGB_8888) }

    /** Draws what the images have in the row at [top]. */
    private fun drawImages(top: Float, overText: Boolean) {
        for (i in images) if (i.overText == overText && i.to.top < top + cellH && i.to.bottom > top) {
            canvas.save()
            canvas.clipRect(0f, top, (cols * cellW).toFloat(), top + cellH)
            canvas.drawBitmap(i.picture, i.from, i.to, smooth)
            canvas.restore()
        }
    }

    private fun drawRow(y: Int) {
        val top = (y * cellH).toFloat()
        // All backgrounds first: a wide character reaches into the next cell.
        for (x in 0 until cols) {
            paint.color = cells[(y * cols + x) * 4 + 2]
            canvas.drawRect((x * cellW).toFloat(), top, ((x + 1) * cellW).toFloat(), top + cellH, paint)
        }
        // ponytail: images for below the backgrounds cover them, too. For more, vt.c has to tell which cells have one.
        drawImages(top, overText = false)
        // Only the part in this row: the row above is not drawn again with this one.
        if (y > 0 && underline + thin > cellH) drawUnderlines(y - 1, max(underline, cellH), underline + thin)
        // Below the last row there is nothing to draw on.
        val from = if (y == rows - 1) min(underline, cellH - thin) else underline
        drawUnderlines(y, from, from + thin)
        for (x in 0 until cols) drawText(x, y, x * cellW, y * cellH)
        drawImages(top, overText = true)
    }

    /** Sets the paint to the color of the text whose [flags] and color are at [i] in the [cells]. */
    private fun ink(i: Int) {
        paint.color = cells[i + 1]
        if (cells[i + 3] and FAINT != 0) paint.alpha = 128
    }

    /** Underlines the text of row [y], from [from] to [to] pixels below its top. */
    private fun drawUnderlines(y: Int, from: Int, to: Int) {
        val top = (y * cellH + from).toFloat()
        val bottom = (y * cellH + to).toFloat()
        for (x in 0 until cols) {
            val i = (y * cols + x) * 4
            if (cells[i + 3] and UNDERLINE == 0 || cells[i + 3] and INVISIBLE != 0) continue
            ink(i)
            canvas.drawRect((x * cellW).toFloat(), top, ((x + 1) * cellW).toFloat(), bottom, paint)
        }
    }

    /** Draws what is in cell [x], [y] with its corner at [left], [top], in its own color or in [color]. */
    private fun drawText(x: Int, y: Int, left: Int, top: Int, color: Int? = null) {
        val i = (y * cols + x) * 4
        val cp = cells[i]
        val flags = cells[i + 3]
        if (flags and INVISIBLE != 0 || (cp <= 32 && flags and STRIKE == 0) || cp == IMAGE_HERE) return
        if (color != null) paint.color = color else ink(i)
        val bold = flags and BOLD != 0
        paint.textScaleX = face.scale
        // With more after it, it can ask for the colorful picture.
        val symbol = if (flags and MORE == 0) face.symbol(cp) else null
        paint.typeface = symbol ?: if (bold && face.bold != null) face.bold else face.regular
        paint.isFakeBoldText = bold && face.bold == null && symbol == null
        paint.textSkewX = if (flags and ITALIC != 0) -0.2f else 0f
        paint.isStrikeThruText = flags and STRIKE != 0
        val drawn = flags and MORE == 0 && drawLines(cp, left, top)
        val text = when {
            cp == 0 || drawn -> if (flags and STRIKE == 0) return else " "
            flags and MORE != 0 -> grapheme(handle, x, y).let { String(it, 0, it.size) }
            else -> String(Character.toChars(cp))
        }
        // What comes from another font doesn't get narrower with this one.
        if (face.look.width < 100 && cp > 0x7f) {
            val room = if (flags and WIDE != 0) 2 * cellW else cellW
            val wide = paint.measureText(text)
            if (wide > room) paint.textScaleX *= room / wide
        }
        canvas.drawText(text, left.toFloat(), top + ascent, paint)
    }

    /** Draws [char] as Ghostty does, in the paint's color, if it is one of [Lines]. Its cell's corner is at [left], [top]. */
    private fun drawLines(char: Int, left: Int, top: Int): Boolean {
        if (char !in 0x2500..0x259f) return false
        val alpha = paint.alpha
        paint.alpha = alpha * Lines.shade(char) / 255
        val boxes = Lines.boxes(char, cellW, cellH, thin) { x0, y0, x1, y1 ->
            canvas.drawRect((left + x0).toFloat(), (top + y0).toFloat(), (left + x1).toFloat(), (top + y1).toFloat(), paint)
        }
        paint.alpha = alpha
        if (!boxes) drawCurve(char, left.toFloat(), top.toFloat())
        return true
    }

    /** A round corner, or a line from corner to corner: arc() and lightDiagonal…() in Ghostty's box.zig. */
    private fun drawCurve(char: Int, left: Float, top: Float) {
        val w = cellW.toFloat()
        val h = cellH.toFloat()
        val path = Path()
        if (char <= 0x2570) {
            val x = max(0, cellW - thin) / 2 + thin / 2f
            val y = max(0, cellH - thin) / 2 + thin / 2f
            // Where the lines go: ╭ and ╰ to the right, ╭ and ╮ down.
            val dx = if (char == 0x256d || char == 0x2570) 1 else -1
            val dy = if (char <= 0x256e) 1 else -1
            val r = min(w, h) / 2
            path.moveTo(x, if (dy > 0) h else 0f)
            path.lineTo(x, y + dy * r)
            path.cubicTo(x, y + dy * r / 4, x + dx * r / 4, y, x + dx * r, y)
            path.lineTo(if (dx > 0) w else 0f, y)
        } else {
            // A bit over the corners, so that the ends are not cut.
            val sx = min(1f, w / h) / 2
            val sy = min(1f, h / w) / 2
            if (char != 0x2572) {
                path.moveTo(w + sx, -sy)
                path.lineTo(-sx, h + sy)
            }
            if (char != 0x2571) {
                path.moveTo(-sx, -sy)
                path.lineTo(w + sx, h + sy)
            }
        }
        canvas.save()
        // The rows above and below are not drawn again with this one.
        canvas.clipRect(0f, top, (cols * cellW).toFloat(), top + h)
        canvas.translate(left, top)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = thin.toFloat()
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        canvas.restore()
    }

    /** Whether the newest lines are in view. */
    val atBottom get() = handle == 0L || atBottom(handle)

    fun toBottom() {
        if (handle != 0L) toBottom(handle)
    }

    /**
     * Scrolls by [lines], up when negative. When [typing] into a program that scrolls by
     * itself, returns what to send it instead.
     */
    fun scroll(lines: Int, x: Int, y: Int, typing: Boolean): ByteArray? = if (handle == 0L) null else scroll(handle, lines, x, y, typing)

    /** What the program wants to know of the mouse: 0 for nothing, 1 for clicks, 2 for clicks and drags. */
    val wantsMouse get() = if (handle == 0L) 0 else wantsMouse(handle)

    /** What to send when a [button] does [action] on cell x, y, both from [Mouse]. Nothing when the program doesn't want to know. */
    fun mouse(action: Int, button: Int, x: Int, y: Int): ByteArray = if (handle == 0L) ByteArray(0) else mouse(handle, action, button, x, y)

    /** What to send for a key: one of [Key], or [char], with the modifiers [mods]. */
    fun key(key: Int, mods: Int = 0, char: Int = 0): ByteArray = if (handle == 0L) ByteArray(0) else key(handle, key, mods, char)

    fun paste(text: String): ByteArray = (if (handle == 0L) null else paste(handle, text.toByteArray())) ?: ByteArray(0)

    /** What is on the screen, for a screen reader. */
    fun text(): String = (0 until rows).joinToString("\n") { y ->
        String(CharArray(cols) { x -> cells[(y * cols + x) * 4].let { if (it in 33..0xffff) it.toChar() else ' ' } }).trimEnd()
    }.trim()

    /** What is on the screen, for copying: a line that didn't fit is one line again. */
    fun copy(): String = (if (handle == 0L) null else copy(handle))?.let { String(it) }.orEmpty()

    /** The link at a cell: one the program set, or an address in the text. */
    fun link(x: Int, y: Int): String? {
        if (handle == 0L || x !in 0 until cols || y !in 0 until rows) return null
        String(link(handle, x, y)).ifEmpty { null }?.let { return it }
        // An address can go on in the rows below and above, so look at the whole screen as one line.
        val text = String(CharArray(cols * rows) { i -> cells[i * 4].let { if (it in 33..0xffff) it.toChar() else ' ' } })
        return linkAt(text, y * cols + x)
    }

    override fun close() {
        if (handle != 0L) free(handle)
        handle = 0
    }

    /** GHOSTTY_KEY_* and GHOSTTY_MODS_* in ghostty/vt/key/event.h. */
    object Key {
        const val A = 20
        const val BACKSPACE = 53
        const val ENTER = 58
        const val TAB = 64
        const val DELETE = 68
        const val END = 69
        const val HOME = 71
        const val PAGE_DOWN = 73
        const val PAGE_UP = 74
        const val DOWN = 75
        const val LEFT = 76
        const val RIGHT = 77
        const val UP = 78
        const val ESCAPE = 120

        const val SHIFT = 1
        const val CTRL = 1 shl 1
        const val ALT = 1 shl 2

        /** The key that types [c], or 0 when it isn't a letter. */
        fun of(c: Char) = if (c in 'a'..'z') A + (c - 'a') else 0
    }

    /** GHOSTTY_MOUSE_ACTION_* and GHOSTTY_MOUSE_BUTTON_* in ghostty/vt/mouse/event.h. */
    object Mouse {
        const val PRESS = 0
        const val RELEASE = 1
        const val MOVE = 2

        const val LEFT = 1
        const val RIGHT = 2
    }

    /** GHOSTTY_CURSOR_STYLE_* in ghostty/vt/types.h. */
    object Cursor {
        const val BAR = 0
        const val BLOCK = 1
        const val UNDERLINE = 2
    }

    companion object {
        // GHOSTTY_STYLE_FLAG_* in ghostty/vt/style.h; UNDERLINE covers all its kinds.
        private const val BOLD = 1
        private const val ITALIC = 1 shl 1
        private const val FAINT = 1 shl 2
        private const val INVISIBLE = 1 shl 5
        private const val STRIKE = 1 shl 6
        private const val UNDERLINE = 7 shl 8

        /** FLAG_MORE in vt.c. */
        private const val MORE = 1 shl 30

        /** FLAG_WIDE in vt.c. */
        private const val WIDE = 1 shl 29

        /** GHOSTTY_IMAGE_LAYER_ABOVE_TEXT in ghostty/vt/types.h. */
        private const val ABOVE_TEXT = 2L

        /** The character that a program writes where a part of an image belongs. */
        private const val IMAGE_HERE = 0x10eeee

        private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

        private fun paint(textSize: Float, face: Face) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face.regular
            textScaleX = face.scale
            this.textSize = textSize
        }

        /** The width and height of a cell, in pixels, for letters of [textSize]. */
        fun cell(textSize: Float, face: Face): Pair<Int, Int> = paint(textSize, face).run {
            ceil(measureText("M")).toInt() to ceil(fontMetrics.run { descent - ascent }).toInt()
        }

        init {
            System.loadLibrary("denoise")
        }

        @JvmStatic private external fun create(cols: Int, rows: Int): Long
        @JvmStatic private external fun free(h: Long)
        @JvmStatic private external fun reset(h: Long)
        @JvmStatic private external fun setColors(h: Long, colors: IntArray)
        @JvmStatic private external fun resize(h: Long, cols: Int, rows: Int, cellW: Int, cellH: Int): Boolean
        @JvmStatic private external fun write(h: Long, data: ByteArray, off: Int)
        @JvmStatic private external fun render(h: Long, cells: IntArray, dirty: BooleanArray, cursor: IntArray, all: Boolean)
        @JvmStatic private external fun images(h: Long, all: Boolean): LongArray?
        @JvmStatic private external fun pixels(h: Long, id: Int): IntArray?
        @JvmStatic private external fun grapheme(h: Long, x: Int, y: Int): IntArray
        @JvmStatic private external fun link(h: Long, x: Int, y: Int): ByteArray
        @JvmStatic private external fun copy(h: Long): ByteArray?
        @JvmStatic private external fun atBottom(h: Long): Boolean
        @JvmStatic private external fun toBottom(h: Long)
        @JvmStatic private external fun key(h: Long, key: Int, mods: Int, char: Int): ByteArray
        @JvmStatic private external fun wantsMouse(h: Long): Int
        @JvmStatic private external fun mouse(h: Long, action: Int, button: Int, x: Int, y: Int): ByteArray
        @JvmStatic private external fun scroll(h: Long, lines: Int, x: Int, y: Int, typing: Boolean): ByteArray?
        @JvmStatic private external fun paste(h: Long, text: ByteArray): ByteArray?
    }
}
