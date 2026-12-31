package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTest {
    @Test
    fun remembersTheVoice() {
        for (voice in Voice.entries) assertEquals(voice, Voice.of(voice.name))
        assertEquals(Voice.AMERICAN_MAN, Voice.of(null))
        assertEquals(Voice.AMERICAN_MAN, Voice.of("gone"))
    }

    @Test
    fun leavesOutWhatIsOnlyForTheEye() {
        assertEquals(listOf("Run make test?", "1. Yes\n2. No"), speakable("╭──────╮\n│ Run make test? │\n╰──────╯\n❯ 1. Yes\n  2. No\n"))
        assertEquals(listOf("Done", "$ ls -l a/b.txt | wc"), speakable("⏺ Done \uE0B0\n-----\n\$ ls -l a/b.txt | wc"))
        assertEquals(listOf("See github.com/mkmik"), speakable("See https://github.com/mkmik"))
        assertEquals(emptyList<String>(), speakable("\n ❯ \n═════\n"))
        assertEquals(emptyList<String>(), speakable(""))
    }

    @Test
    fun aSentenceGoesOnInTheNextLine() = assertEquals(listOf("The tests pass now.\nShall I go on?"), speakable("  The tests\n  pass now.\n  Shall I go on?"))

    @Test
    fun partsAreNeitherShortNorLong() {
        val parts = { text: String -> speakable(text, least = 10, most = 20) }
        assertEquals(listOf("This is one.", "This is two."), parts("This is one. This is two."))
        // A short one goes with the one before it.
        assertEquals(listOf("Delete it all?\nNo"), parts("Delete it all?\nNo"))
        assertEquals(listOf("one two three four", "five six seven"), parts("one two three four five six seven"))
        assertEquals("x".repeat(45), parts("x".repeat(45)).onEach { assertTrue(it.length <= 20) }.joinToString("") { it.replace("\n", "") })
    }
}
