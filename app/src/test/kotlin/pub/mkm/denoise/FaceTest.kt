package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class FaceTest {
    private fun axes(font: String) = fontAxes(ByteBuffer.wrap(File("src/main/res/font/$font.ttf").readBytes()))

    @Test
    fun whatCanChange() {
        assertEquals(mapOf("wght" to 200..900, "wdth" to 50..200), axes("inconsolata"))
        assertEquals(mapOf("wght" to 100..800), axes("maple_mono"))
        assertEquals("not a variable font", emptyMap<String, IntRange>(), axes("symbols"))
    }
}
