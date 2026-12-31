package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.abs

class LinesTest {
    /**
     * Compares with the pictures that Ghostty tests its own drawing with. They are copies from
     * ghostty/src/font/sprite/testdata, and show U+2500 to U+25FF, 16 in a row, each with a
     * quarter of its size around it.
     */
    @Test
    fun sameAsGhostty() {
        for ((w, h, thin) in listOf(Triple(9, 17, 1), Triple(11, 21, 2), Triple(12, 24, 3), Triple(18, 36, 4))) {
            val picture = gray("/ghostty/${w}x$h+$thin.png")
            val padX = w / 4
            val padY = h / 4
            for (char in 0x2500..0x259f) {
                val mine = Array(h) { IntArray(w) }
                val drawn = Lines.boxes(char, w, h, thin) { left, top, right, bottom ->
                    for (y in top until bottom) for (x in left until right) mine[y][x] = Lines.shade(char)
                }
                assertEquals(!Lines.curved(char), drawn)
                if (!drawn) continue
                val left = (char - 0x2500) % 16 * (w + 2 * padX) + padX
                val top = (char - 0x2500) / 16 * (h + 2 * padY) + padY
                fun show(at: (Int, Int) -> Int) = (0 until h).joinToString("\n") { y -> (0 until w).joinToString(" ") { x -> "%3d".format(at(x, y)) } }
                assertEquals("${Char(char)} in $w x $h", show { x, y -> picture[top + y][left + x] }, show { x, y -> mine[y][x] })
            }
        }
    }

    @Test
    fun leavesOthersToTheFont() {
        for (char in listOf('a'.code, 0x24ff, 0x25a0, 0x1f600)) assertFalse(Lines.boxes(char, 9, 17, 1) { _, _, _, _ -> error("drawn") })
    }

    /** Reads a PNG with 8 bits of gray per pixel. Tests have no Android, and don't see Java's own reader. */
    private fun gray(name: String): Array<IntArray> {
        val file = DataInputStream(javaClass.getResourceAsStream(name)!!.buffered())
        file.skipBytes(8)
        var width = 0
        var height = 0
        val data = ByteArrayOutputStream()
        while (true) {
            val bytes = ByteArray(file.readInt())
            val type = ByteArray(4).also(file::readFully).decodeToString()
            file.readFully(bytes)
            file.readInt()
            when (type) {
                "IHDR" -> DataInputStream(bytes.inputStream()).run {
                    width = readInt()
                    height = readInt()
                }
                "IDAT" -> data.write(bytes)
                "IEND" -> break
            }
        }
        val raw = DataInputStream(InflaterInputStream(data.toByteArray().inputStream()))
        val rows = Array(height) { IntArray(width) }
        for (y in 0 until height) {
            val filter = raw.readUnsignedByte()
            for (x in 0 until width) {
                val a = if (x > 0) rows[y][x - 1] else 0
                val b = if (y > 0) rows[y - 1][x] else 0
                val c = if (x > 0 && y > 0) rows[y - 1][x - 1] else 0
                val guess = when (filter) {
                    0 -> 0
                    1 -> a
                    2 -> b
                    3 -> (a + b) / 2
                    else -> (a + b - c).let { p -> listOf(a, b, c).minBy { abs(p - it) } }
                }
                rows[y][x] = (raw.readUnsignedByte() + guess) and 255
            }
        }
        return rows
    }
}
