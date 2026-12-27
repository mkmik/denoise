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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        unpack(archive(VOICE_FILES.map { "model/$it" } + "../../evil" + "model/bpe.vocab"), dir)
        assertEquals(VOICE_FILES, dir.list()!!.toSet())
        for (name in VOICE_FILES) assertEquals("model/$name", File(dir, name).readText())
    }

    @Test
    fun keepsNoHalfModel() {
        val dir = File(temp.root, "voice")
        assertThrows(IOException::class.java) { runBlocking { unpack(archive(VOICE_FILES.drop(1)), dir) } }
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
    fun cutsWhereItIsQuiet() {
        val sound = FloatArray(250) { if (it in 80 until 90 || it in 165 until 175) 0f else if (it % 2 == 0) 1f else -1f }
        val parts = cut(sound, most = 100, near = 40, moment = 10)
        assertEquals(listOf(85, 85, 80), parts.map { it.size })
        assertArrayEquals(sound, parts.reduce(FloatArray::plus), 0f)
        assertEquals(listOf(100), cut(FloatArray(100), most = 100, near = 40, moment = 10).map { it.size })
        assertEquals(listOf(0), cut(FloatArray(0)).map { it.size })
    }

    @Test
    fun putsTextAtTheCursor() {
        fun at(text: String, from: Int, to: Int = from) = TextFieldValue(text, TextRange(from, to)).insert("new").let { it.text to it.selection.start }
        assertEquals("new" to 3, at("", 0))
        assertEquals("old new" to 7, at("old", 3))
        assertEquals("old new" to 7, at("old ", 4))
        assertEquals("a new b" to 5, at("a b", 2))
        assertEquals("a new." to 5, at("a.", 1))
        assertEquals("a new b" to 5, at("a xx b", 2, 4))
    }
}
