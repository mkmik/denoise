package pub.mkm.denoise

import androidx.compose.ui.unit.dp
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

    @Test
    fun aKeyChangesPlacesWithTheOneItReplaces() {
        val all = SpecialKey.entries
        val order = all.placed(SpecialKey.PASTE, 1)
        assertEquals(listOf(SpecialKey.CTRL, SpecialKey.PASTE, SpecialKey.TAB), order.take(3))
        assertEquals(SpecialKey.ESCAPE, order[all.indexOf(SpecialKey.PASTE)])
        // Also within the bar, and back.
        assertEquals(listOf(SpecialKey.TAB, SpecialKey.PASTE, SpecialKey.CTRL), order.placed(SpecialKey.TAB, 0).take(3))
        assertEquals(order, order.placed(SpecialKey.PASTE, 1))
        assertEquals(all, order.placed(SpecialKey.ESCAPE, 1))
    }

    @Test
    fun namesOfFilesAreSafeToType() {
        assertEquals("My_report_1_.pdf", safeName("My report (1).pdf"))
        assertEquals("_.._etc_passwd", safeName("../../etc/passwd"))
        assertEquals("a_rm_-rf_b", safeName("a; rm -rf\n$`b"))
        assertEquals("rf", safeName("-rf"))
        assertEquals("env", safeName(".env"))
        assertEquals("file", safeName(".."))
        assertEquals("file", safeName(""))
        assertEquals(100, safeName("x".repeat(300) + ".pdf").length)
        assertTrue(safeName("x".repeat(300) + ".pdf").endsWith("x.pdf"))
    }

    @Test
    fun savesTheKeys() {
        val order = SpecialKey.entries.placed(SpecialKey.END, 0)
        assertEquals(order, SpecialKey.read(SpecialKey.write(order)))
        // Nothing saved yet, and names from another version.
        assertEquals(SpecialKey.entries, SpecialKey.read(null))
        assertEquals(SpecialKey.entries.placed(SpecialKey.ESCAPE, 0).toSet(), SpecialKey.read("ESCAPE GONE").toSet())
        assertEquals(SpecialKey.ESCAPE, SpecialKey.read("ESCAPE GONE").first())
    }

    @Test
    fun theBarHasAtLeastOneKey() {
        assertEquals(1, places(0.dp, 48.dp))
        assertEquals(4, places(411.dp, 48.dp))
        assertEquals(3, places(411.dp, 60.dp))
        assertEquals(SpecialKey.entries.size, places(3000.dp, 48.dp))
    }

    @Test
    fun aWordGrowsInTheTerminalWhileItIsTyped() {
        assertEquals(0 to "l", retype("", "l"))
        assertEquals(0 to "s", retype("l", "ls"))
        // The keyboard is done with it, and adds a space.
        assertEquals(0 to "", retype("ls", "ls"))
        assertEquals(0 to " ", retype("ls", "ls "))
        assertEquals(1 to "", retype("ls", "l"))
        assertEquals(2 to "he", retype("teh", "the"))
        // Emoji are one character each, also when they start with the same char.
        assertEquals(1 to "😁", retype("a😀", "a😁"))
    }
}
