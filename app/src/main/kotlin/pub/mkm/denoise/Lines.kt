package pub.mkm.denoise

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The lines and blocks, U+2500 to U+259F, that Ghostty draws itself instead of taking them from
 * the font, so that they join and are as thin as an underline. This does the same, to the pixel:
 * see box.zig and block.zig in ghostty/src/font/sprite/draw.
 */
object Lines {
    /**
     * For each character from U+2500, the lines from its middle: up, right, down, left. 1 is a
     * thin one, 2 a thick one, 3 a double one. Dots are for characters that are made otherwise.
     */
    private const val ARMS =
        "0101 0202 1010 2020 .... .... .... .... .... .... .... .... 0110 0210 0120 0220 " +
        "0011 0012 0021 0022 1100 1200 2100 2200 1001 1002 2001 2002 1110 1210 2110 1120 " +
        "2120 2210 1220 2220 1011 1012 2011 1021 2021 2012 1022 2022 0111 0112 0211 0212 " +
        "0121 0122 0221 0222 1101 1102 1201 1202 2101 2102 2201 2202 1111 1112 1211 1212 " +
        "2111 1121 2121 2112 2211 1122 1221 2212 1222 2122 2221 2222 .... .... .... .... " +
        "0303 3030 0310 0130 0330 0013 0031 0033 1300 3100 3300 1003 3001 3003 1310 3130 " +
        "3330 1013 3031 3033 0313 0131 0333 1303 3101 3303 1313 3131 3333 .... .... .... " +
        ".... .... .... .... 0001 1000 0100 0010 0002 2000 0200 0020 0201 1020 0102 2010 "

    /** The quarters that U+2596 to U+259F fill: 1 top left, 2 top right, 4 bottom left, 8 bottom right. */
    private val QUARTERS = intArrayOf(4, 8, 1, 13, 9, 7, 11, 2, 6, 14)

    /** ╭╮╯╰ and ╱╲╳, which aren't made of boxes. */
    fun curved(char: Int) = char in 0x256d..0x2573

    /** How much of the color [char] has, of 255: less than all for ░▒▓. */
    fun shade(char: Int) = if (char in 0x2591..0x2593) (char - 0x2590) * 64 else 255

    /**
     * Calls [box] with the left, top, right and bottom of each box that [char] is made of, in a
     * cell of [w] by [h] pixels, with thin lines of [thin] pixels. Returns false, and calls
     * nothing, when it isn't made of boxes.
     */
    fun boxes(char: Int, w: Int, h: Int, thin: Int, box: (Int, Int, Int, Int) -> Unit): Boolean {
        when (char) {
            in 0x2504..0x250b -> dashes(if (char < 0x2508) 3 else 4, char and 2 != 0, char and 1 != 0, max(4, thin), w, h, thin, box)
            // Ghostty has the wider gap for ╎, too.
            in 0x254c..0x254f -> dashes(2, char and 2 != 0, char and 1 != 0, if (char == 0x254c) thin else 2 * thin, w, h, thin, box)
            in 0x256d..0x2573 -> return false
            in 0x2500..0x257f -> arms(char - 0x2500, w, h, thin, box)
            0x2580 -> box(0, 0, w, eighths(h, 4))
            in 0x2581..0x2587 -> box(0, h - eighths(h, char - 0x2580), w, h)
            0x2588, in 0x2591..0x2593 -> box(0, 0, w, h)
            in 0x2589..0x258f -> box(0, 0, eighths(w, 0x2590 - char), h)
            0x2590 -> box(w - eighths(w, 4), 0, w, h)
            0x2594 -> box(0, 0, w, eighths(h, 1))
            0x2595 -> box(w - eighths(w, 1), 0, w, h)
            in 0x2596..0x259f -> {
                val q = QUARTERS[char - 0x2596]
                val x = eighths(w, 4)
                val y = eighths(h, 4)
                if (q and 1 != 0) box(0, 0, x, y)
                if (q and 2 != 0) box(w - x, 0, w, y)
                if (q and 4 != 0) box(0, h - y, x, h)
                if (q and 8 != 0) box(w - x, h - y, w, h)
            }
            else -> return false
        }
        return true
    }

    private fun eighths(size: Int, n: Int) = (size * n / 8f).roundToInt()

    private fun arms(index: Int, w: Int, h: Int, thin: Int, box: (Int, Int, Int, Int) -> Unit) {
        val (up, right, down, left) = IntArray(4) { ARMS[index * 5 + it] - '0' }
        val x = max(0, w - thin) / 2
        val y = max(0, h - thin) / 2

        // The lines up and left are the same, and so are down and right, but for the direction.
        // So this has the boxes along one axis, and [put] turns them.
        fun arm(style: Int, other: Int, before: Int, after: Int, end: Boolean, middle: Int, size: Int, across: Int, acrossSize: Int, put: (Int, Int, Int, Int) -> Unit) {
            if (style == 0) return
            val heavy = max(0, size - 2 * thin) / 2
            // How far it reaches over the middle, to join the lines that cross it.
            val (from, to) = when {
                before == 2 || after == 2 -> heavy to heavy + 2 * thin
                before != after || other == style -> if (before == 3 || after == 3) max(0, middle - thin) to middle + 2 * thin else middle to middle + thin
                before == 0 -> middle to middle + thin
                else -> middle + thin to middle
            }
            fun line(a: Int, b: Int, crossed: Boolean) = when {
                end -> put(if (crossed) middle + thin else from, a, size, b)
                else -> put(0, a, if (crossed) middle else to, b)
            }
            when (style) {
                1 -> line(across, across + thin, false)
                2 -> (max(0, acrossSize - 2 * thin) / 2).let { line(it, it + 2 * thin, false) }
                3 -> {
                    line(max(0, across - thin), across, before == 3)
                    line(across + thin, across + 2 * thin, after == 3)
                }
            }
        }
        val upright = { a: Int, b: Int, c: Int, d: Int -> box(b, a, d, c) }
        arm(up, down, left, right, false, y, h, x, w, upright)
        arm(down, up, left, right, true, y, h, x, w, upright)
        arm(left, right, up, down, false, x, w, y, h, box)
        arm(right, left, up, down, true, x, w, y, h, box)
    }

    private fun dashes(count: Int, upright: Boolean, heavy: Boolean, wantedGap: Int, w: Int, h: Int, thin: Int, box: (Int, Int, Int, Int) -> Unit) {
        val size = if (upright) h else w
        // Too small for dashes: a thin line.
        val fits = size >= 2 * count
        val thick = if (heavy && fits) 2 * thin else thin
        val across = max(0, (if (upright) w else h) - thick) / 2
        fun dash(from: Int, to: Int) = if (upright) box(across, from, across + thick, to) else box(from, across, to, across + thick)
        if (!fits) return dash(0, size)
        val gap = min(wantedGap, size / (2 * count))
        val dashes = size - count * gap
        var from = if (upright) 0 else gap / 2
        for (i in 0 until count) {
            // What is left over makes the first ones a pixel longer.
            val to = from + dashes / count + if (i < dashes % count) 1 else 0
            dash(from, to)
            from = to + gap
        }
    }
}
