package pub.mkm.denoise

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Checks that images get on the screen of a terminal. It needs Android, for libghostty and the
 * bitmaps. docs/src/contribute/build.md says how to run it.
 */
class ImagesCheck : Instrumentation() {
    override fun onCreate(arguments: Bundle?) = start()

    override fun onStart() {
        val problem = runCatching { runOnMainSync(::check) }.exceptionOrNull()
        val result = Bundle().apply { putString(REPORT_KEY_STREAMRESULT, problem?.stackTraceToString() ?: "OK\n") }
        finish(if (problem == null) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }

    private fun check() = Vt(20, 6, 40f, Face("", "", Typeface.MONOSPACE), null).use { vt ->
        fun write(text: String) {
            vt.write(text.toByteArray(), 0)
            vt.draw()
        }
        fun expect(what: String, color: Int, x: Int, y: Int) =
            check(vt.bitmap.getPixel(x, y) == color) { "$what: at $x, $y is ${Integer.toHexString(vt.bitmap.getPixel(x, y))}" }
        fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val h = vt.cellH
        val right = vt.bitmap.width - 1

        // A thin line, as a separator between prompts: one column of pixels, made as wide as the terminal.
        val column = ByteArray(h * 4).also { byteArrayOf(-1, 0, 0, -1).copyInto(it, h / 2 * 4) }
        write("one\r\n\u001b_Ga=T,f=32,s=1,v=$h,c=20,r=1,C=1;${encode(column)}\u001b\\\n$ ")
        for (x in listOf(0, right / 2, right)) {
            expect("the line", Color.RED, x, h + h / 2)
            expect("above the line", Color.BLACK, x, h + h / 2 - 2)
            expect("below the line", Color.BLACK, x, h + h / 2 + 2)
        }

        // It moves with the text, and leaves nothing behind.
        write("\r\n\n\n\n")
        expect("the line, one row up", Color.RED, right, h / 2)
        expect("where the line was", Color.BLACK, right, h + h / 2)

        // A PNG over two rows, that text is written over.
        val png = ByteArrayOutputStream()
        Bitmap.createBitmap(intArrayOf(Color.BLUE), 1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, png)
        write("\u001b[2J\u001b[H\u001b_Ga=T,f=100,c=4,r=2,C=1,z=-1;${encode(png.toByteArray())}\u001b\\")
        expect("the picture", Color.BLUE, 0, 0)
        expect("the picture's end", Color.BLUE, 4 * vt.cellW - 1, 2 * h - 1)
        expect("next to the picture", Color.BLACK, 4 * vt.cellW, 0)

        // Of two in the same place, the one with the higher number is on top.
        for (id in listOf(8, 7)) write("\u001b[H\u001b_Ga=T,f=24,s=1,v=1,c=1,r=1,C=1,i=$id;${encode(byteArrayOf(if (id == 8) -1 else 0, -1, 0))}\u001b\\")
        expect("the image on top", Color.YELLOW, 0, 0)
        write("\u001b_Ga=d,d=i,i=7\u001b\\\u001b_Ga=d,d=i,i=8\u001b\\")

        // It is there again after the terminal was off the screen, and gone when it is deleted.
        vt.rest(true)
        vt.rest(false)
        vt.draw()
        expect("the picture, again", Color.BLUE, 0, 0)
        write("\u001b_Ga=d\u001b\\")
        expect("no picture", Color.BLACK, 0, 0)

        // What a broken program does must not stop us: a huge PNG, and an image that it places again and again.
        val huge = ByteArrayOutputStream()
        Bitmap.createBitmap(4000, 4000, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, huge)
        for (part in encode(huge.toByteArray()).chunked(4096)) write("\u001b_Ga=T,f=100,q=2,m=1;$part\u001b\\")
        write("\u001b_Gm=0;\u001b\\")
        write("\u001b_Ga=t,f=24,s=1,v=1,i=1,q=2;${encode(byteArrayOf(0, -1, 0))}\u001b\\")
        val start = System.nanoTime()
        write("\u001b_Ga=p,i=1,c=1,r=1,C=1,q=2\u001b\\".repeat(20_000))
        expect("one of many", Color.GREEN, 0, 0)
        val ms = (System.nanoTime() - start) / 1_000_000
        check(ms < 5_000) { "Many images took $ms ms" }

        // Ghostty's lines: in the middle of the cell, and joined with a round corner.
        write("\u001b_Ga=d,d=A\u001b\\\u001b[2J\u001b[H\u001b[38;2;255;0;0m╭─\r\n│")
        val middle = vt.cellW / 2
        expect("the line", Color.RED, vt.cellW, h / 2)
        expect("the line's other end", Color.RED, 2 * vt.cellW - 1, h / 2)
        expect("the corner's right end", Color.RED, vt.cellW - 1, h / 2)
        expect("the corner's lower end", Color.RED, middle, h - 1)
        expect("the line below the corner", Color.RED, middle, h)
        expect("outside the corner", Color.BLACK, 0, 0)

        // An underline stays when the row below is drawn, also with a font that wants it down there.
        Vt(4, 2, 54f, checkNotNull(Faces(targetContext).inconsolata), null).use { small ->
            small.write("\u001b[38;2;255;0;0;4m \r\n\u001b[0m ".toByteArray(), 0)
            small.draw()
            check((0 until small.bitmap.height).any { small.bitmap.getPixel(0, it) == Color.RED }) { "no underline" }

            // The cursor, as in Ghostty: a block that blinks and covers a wide character, or what the program asks for.
            small.write("\u001b[2J\u001b[H\u001b]12;#00ff00\u001b\\█\u001b[H".toByteArray(), 0)
            small.draw()
            check(small.cursor == 0 && small.cursorShape == Vt.Cursor.BLOCK && small.cursorBlinks && small.cursorColor == Color.GREEN) { "the cursor" }
            check(small.block!!.getPixel(1, 1) == Color.BLACK) { "text under the cursor" }
            small.write("\u001b[2J\u001b[H界\u001b[H\u001b[6 q".toByteArray(), 0)
            small.draw()
            check(small.cursorCells == 2 && small.cursorShape == Vt.Cursor.BAR && !small.cursorBlinks) { "the bar" }
        }
    }
}
