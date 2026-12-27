package pub.mkm.denoise

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DictationTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun archive(names: Collection<String>): File = temp.newFile().also { file ->
        TarArchiveOutputStream(BZip2CompressorOutputStream(file.outputStream())).use { tar ->
            for (name in names) {
                tar.putArchiveEntry(TarArchiveEntry(name).also { it.size = name.length.toLong() })
                tar.write(name.toByteArray())
                tar.closeArchiveEntry()
            }
        }
    }

    @Test
    fun unpacksOnlyTheModel() = runBlocking {
        val dir = File(temp.root, "voice")
        unpack(archive(VOICE_FILES.map { "model/$it" } + "../../evil" + "model/bpe.vocab"), dir, VOICE_FILES)
        assertEquals(VOICE_FILES, dir.list()!!.toSet())
        for (name in VOICE_FILES) assertEquals("model/$name", File(dir, name).readText())
    }

    @Test
    fun keepsNoHalfModel() {
        val dir = File(temp.root, "voice")
        assertThrows(IOException::class.java) { runBlocking { unpack(archive(VOICE_FILES.drop(1)), dir, VOICE_FILES) } }
        assertFalse(dir.exists())
        assertFalse(File(temp.root, "voice.new").exists())
    }

    /** Has "0123456789", and sends at most [most] bytes of it at a time. */
    private fun server(ranges: Boolean, most: Int = 10) = OkHttpClient.Builder().addInterceptor { chain ->
        val from = if (ranges) chain.request().header("Range")!!.removePrefix("bytes=").removeSuffix("-").toInt() else 0
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (ranges) 206 else 200).message("")
            .body("0123456789".drop(from).take(most).toResponseBody()).build()
    }.build()

    @Test
    fun aDownloadGoesOnWhereItStopped() = runBlocking {
        val part = temp.newFile()
        assertThrows(IOException::class.java) { runBlocking { fetch(server(true, 4), "http://x/", 10, part) {} } }
        assertEquals("0123", part.readText())
        val seen = mutableListOf<Long>()
        fetch(server(true), "http://x/", 10, part, seen::add)
        assertEquals("0123456789", part.readText())
        assertEquals(listOf(10L), seen)
        // Nothing left to ask for.
        fetch(server(false, 0), "http://x/", 10, part) {}
        assertEquals("84d89877f0d4041efb6bf91a16f0248f2fd573e6af05c19f96bedb9f882f7882", sha256(part))
    }

    @Test
    fun aDownloadStartsAgainWithoutRanges() = runBlocking {
        val part = temp.newFile().also { it.writeText("01") }
        fetch(server(false), "http://x/", 10, part) {}
        assertEquals("0123456789", part.readText())
    }

    @Test
    fun modelsDontMix() {
        // The app had only Ribbon before, in this folder.
        assertEquals("voice", Speech.RIBBON.folder)
        assertEquals(Speech.entries.size, Speech.entries.map { it.folder }.toSet().size)
        assertEquals(Speech.PARAKEET_2, Speech.of("PARAKEET_2"))
        assertEquals(Speech.RIBBON, Speech.of(null))
        assertEquals(Speech.RIBBON, Speech.of("gone"))
    }

    /** Loud, but [quiet] in some places. */
    private fun sound(size: Int, vararg quiet: IntRange) = FloatArray(size) { i -> if (quiet.any { i in it }) 0.01f else if (i % 2 == 0) 1f else -1f }

    private fun end(sound: FloatArray, from: Int = 0, to: Int = sound.size) = phraseEnd(sound, from, to, most = 100, near = 40, pause = 30, moment = 10)

    @Test
    fun aPhraseEndsWithAPause() {
        assertNull(end(sound(80)))
        assertNull(end(sound(80, 60 until 80)))
        assertEquals(65, end(sound(80, 50 until 80)))
        // Only silence so far.
        assertNull(end(sound(80, 0 until 80)))
        assertNull(end(FloatArray(80)))
        assertNull(end(FloatArray(0)))
    }

    @Test
    fun aLongPhraseEndsWhereItIsQuiet() {
        val sound = sound(250, 80 until 90, 165 until 175)
        assertEquals(85, end(sound))
        assertEquals(170, end(sound, 85))
        assertNull(end(sound, 170))
        assertNull(end(sound, 0, 100))
    }

    @Test
    fun showsHowLoudItIs() {
        assertEquals(0f, level(FloatArray(10), 0, 10), 0f)
        assertEquals(0f, level(FloatArray(0), 0, 0), 0f)
        assertEquals(1f, level(FloatArray(10) { 1f }, 0, 10), 0f)
        // -40 dB
        assertEquals(0.4f, level(FloatArray(10) { 0.01f }, 5, 10), 0.001f)
    }

    @Test
    fun putsTextAtTheCursor() {
        fun at(text: String, from: Int, to: Int = from) =
            TextRange(from, to).let { TextFieldValue(text, it).insert("new", it) }.let { (value, next) ->
                assertEquals(next, value.selection)
                value.text to next.start
            }
        assertEquals("new" to 3, at("", 0))
        assertEquals("old new" to 7, at("old", 3))
        assertEquals("old new" to 7, at("old ", 4))
        assertEquals("a new b" to 5, at("a b", 2))
        assertEquals("a new." to 5, at("a.", 1))
        assertEquals("a new b" to 5, at("a xx b", 2, 4))
    }

    @Test
    fun leavesTheCursorWhereTheUserCorrects() {
        fun cursor(from: Int, to: Int) = TextFieldValue("one two", TextRange(from, to)).insert("new", TextRange(3)).first.let { it.text to it.selection }
        assertEquals("one new two" to TextRange(1), cursor(1, 1))
        assertEquals("one new two" to TextRange(0, 3), cursor(0, 3))
        assertEquals("one new two" to TextRange(8, 11), cursor(4, 7))
    }

    @Test
    fun theNextPhraseGoesAfterTheLastOne() {
        fun at(at: Int, old: String, new: String) = TextRange(at).after(old, new).start
        assertEquals(7, at(7, "one two", "one two"))
        // Corrected before it, at it, and after it.
        assertEquals(9, at(7, "won two", "three two"))
        assertEquals(8, at(7, "one two", "one two,"))
        assertEquals(3, at(3, "one two", "one three"))
        // The word it is in is replaced, and everything is deleted.
        assertEquals(5, at(5, "one two six", "one x six"))
        assertEquals(0, at(7, "one two", ""))
    }
}
