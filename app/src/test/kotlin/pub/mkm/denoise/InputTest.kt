package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputTest {
    @Test
    fun aPictureThatFitsStaysPut() = assertEquals(0f, top(room = 500f, height = 400f, needed = 400f))

    @Test
    fun aPromptNearTheTopStaysPut() = assertEquals(0f, top(room = 300f, height = 500f, needed = 200f))

    @Test
    fun aPromptBehindTheMessageMovesUpJustEnough() = assertEquals(-50f, top(room = 300f, height = 500f, needed = 350f))

    @Test
    fun thePictureNeverMovesPastItsEnd() = assertEquals(-200f, top(room = 300f, height = 500f, needed = 560f))

    @Test
    fun aFewLinesAreNear() {
        val fit = Fit(48, 20, 30f)
        assertTrue(fit.near(fit.copy(rows = 24)))
        assertFalse(fit.near(fit.copy(rows = 34)))
        assertFalse(fit.near(fit.copy(cols = 47)))
        assertFalse(fit.near(fit.copy(textSize = 31f)))
    }

    @Test
    fun readsSizes() {
        assertEquals(11.25f, parseSize("11.25"))
        assertEquals(11.5f, parseSize(" 11,5 "))
        for (no in listOf("", ".", "5.9", "31", "x", "NaN")) assertNull(no, parseSize(no))
    }

    @Test
    fun writesSizes() = assertEquals(listOf("10", "12.5", "11.25", "12.35"), listOf(10f, 12.5f, 11.25f, 12.3478f).map(::sizeText))
}
