package pub.mkm.denoise

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.util.zip.GZIPOutputStream

class ProtocolTest {
    /** The frame den's own "frame round trip" test builds: output, offset 7, "hi". */
    private val hi = byteArrayOf(11, 0, 0, 0, 3, 7, 0, 0, 0, 0, 0, 0, 0) + "hi".toByteArray()

    private fun reader(bytes: ByteArray, chunk: Int): Den.Reader {
        val chunks = bytes.toList().chunked(chunk).map { it.toByteArray() }.iterator()
        return Den.Reader { if (chunks.hasNext()) chunks.next() else null }
    }

    @Test
    fun framesSurviveAnyChunking() = runBlocking {
        val empty = byteArrayOf(1, 0, 0, 0, 8)
        for (chunk in 1..40) {
            val r = reader(hi + empty + hi, chunk)
            for (want in listOf("hi", null, "hi")) {
                val f = r.next()!!
                if (want == null) assertEquals(0, f.payload.size)
                else assertEquals(want, String(f.payload, Den.OFFSET_LEN, f.payload.size - Den.OFFSET_LEN))
            }
            assertNull(r.next())
        }
    }

    @Test
    fun badFramesFail() {
        assertThrows(EOFException::class.java) { runBlocking { reader(hi.copyOf(9), 4).next() } }
        for (len in listOf(byteArrayOf(0, 0, 0, 0), byteArrayOf(-1, -1, -1, -1), byteArrayOf(0, 0, 0, 0x7f)))
            assertThrows(IOException::class.java) { runBlocking { reader(len + 3, 5).next() } }
    }

    @Test
    fun watchDoesNotAskToType() {
        assertArrayEquals(byteArrayOf(6, 0, 0, 0, 1, 0xbb.toByte(), 0, 81, 0, 0), Den.watch(187, 81))
    }

    @Test
    fun answersAreUnzippedAndDeletedObjectsDropped() {
        val json = """{"items":[{"metadata":{"name":"a"}},{"metadata":{"name":"b","deletionTimestamp":"2026-12-23T00:00:00Z"}}]}"""
        val zipped = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(json.toByteArray()) } }.toByteArray()
        for (answer in listOf(
            "HTTP/1.0 200 OK\r\nContent-Encoding: gzip\r\n\r\n".toByteArray() + zipped,
            "HTTP/1.0 200 OK\r\n\r\n$json".toByteArray(),
        )) assertEquals(listOf("a"), Dennet.items(answer).map { it.getJSONObject("metadata").getString("name") })
        assertThrows(IOException::class.java) { Dennet.items("HTTP/1.0 404 Not Found\r\n\r\n{}".toByteArray()) }
        assertThrows(IOException::class.java) { Dennet.items(ByteArray(0)) }
    }

    @Test
    fun rowsFollowTheTree() {
        fun obj(name: String, spec: String, status: String = "{}") =
            JSONObject("""{"metadata":{"name":"$name","namespace":"default"},"spec":$spec,"status":$status}""")
        val rows = Dennet.rows(
            spaces = listOf(
                obj("child", """{"parent":"top","title":"Child"}"""),
                obj("last", """{"order":2}"""),
                obj("top", """{"order":1,"title":"Top"}"""),
                obj("orphan", """{"parent":"gone"}"""),
                obj("old", """{"archived":true}"""),
            ),
            surfaces = listOf(
                obj("s1", """{"space":"top","terminal":{"den":"d1"}}"""),
                obj("s2", """{"space":"child","terminal":{"den":"d2"}}"""),
                obj("s3", """{"space":"top","web":{"url":"https://example.com"}}"""),
            ),
            dens = listOf(
                obj("d1", "{}", """{"phase":"Running","socket":"/d1","pid":42,"title":"claude","programStatus":[{"state":"blocked"}]}"""),
                obj("d2", "{}", """{"phase":"Exited","socket":"/d2"}"""),
            ),
        )
        assertEquals(
            listOf(
                Line(0, "orphan"),
                Line(0, "Top"),
                Line(1, "claude", "blocked", "/d1", 42),
                Line(1, "Child"),
                Line(0, "last"),
            ),
            rows,
        )
    }
}
