package pub.mkm.denoise

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.ceil

/**
 * One terminal: libghostty-vt keeps the screen, and [draw] paints the rows that changed into
 * [bitmap]. Not thread safe; everything runs on the main thread.
 */
class Vt(val cols: Int, val rows: Int) : AutoCloseable {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 24f
    }
    val cellW = ceil(paint.measureText("M")).toInt()
    val cellH = ceil(paint.fontMetrics.run { descent - ascent }).toInt()
    private val ascent = -paint.fontMetrics.ascent

    val bitmap: Bitmap = Bitmap.createBitmap(cols * cellW, rows * cellH, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val cells = IntArray(cols * rows * 4)
    private val dirty = BooleanArray(rows)

    /** The cursor's cell, counted from the top left, or -1. */
    var cursor = -1
        private set

    private var handle = create(cols, rows).also { check(it != 0L) { "libghostty-vt: no memory" } }

    fun write(data: ByteArray, off: Int) {
        if (handle != 0L) write(handle, data, off)
    }

    /** Paints the changed rows and returns how many there were. */
    fun draw(): Int {
        if (handle == 0L) return 0
        cursor = render(handle, cells, dirty)
        var n = 0
        for (y in 0 until rows) if (dirty[y]) {
            drawRow(y)
            dirty[y] = false
            n++
        }
        return n
    }

    private fun drawRow(y: Int) {
        val top = (y * cellH).toFloat()
        // All backgrounds first: a wide character reaches into the next cell.
        for (x in 0 until cols) {
            paint.color = cells[(y * cols + x) * 4 + 2]
            canvas.drawRect((x * cellW).toFloat(), top, ((x + 1) * cellW).toFloat(), top + cellH, paint)
        }
        for (x in 0 until cols) {
            val i = (y * cols + x) * 4
            val cp = cells[i]
            val flags = cells[i + 3]
            if (flags and INVISIBLE != 0 || (cp <= 32 && flags and (UNDERLINE or STRIKE) == 0)) continue
            paint.color = cells[i + 1]
            if (flags and FAINT != 0) paint.alpha = 128
            paint.isFakeBoldText = flags and BOLD != 0
            paint.textSkewX = if (flags and ITALIC != 0) -0.2f else 0f
            paint.isUnderlineText = flags and UNDERLINE != 0
            paint.isStrikeThruText = flags and STRIKE != 0
            canvas.drawText(if (cp == 0) " " else String(Character.toChars(cp)), (x * cellW).toFloat(), top + ascent, paint)
        }
    }

    override fun close() {
        if (handle != 0L) free(handle)
        handle = 0
    }

    companion object {
        // GHOSTTY_STYLE_FLAG_* in ghostty/vt/style.h; UNDERLINE covers all its kinds.
        private const val BOLD = 1
        private const val ITALIC = 1 shl 1
        private const val FAINT = 1 shl 2
        private const val INVISIBLE = 1 shl 5
        private const val STRIKE = 1 shl 6
        private const val UNDERLINE = 7 shl 8

        init {
            System.loadLibrary("denoise")
        }

        @JvmStatic private external fun create(cols: Int, rows: Int): Long
        @JvmStatic private external fun free(h: Long)
        @JvmStatic private external fun write(h: Long, data: ByteArray, off: Int)
        @JvmStatic private external fun render(h: Long, cells: IntArray, dirty: BooleanArray): Int
    }
}
