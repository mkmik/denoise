package pub.mkm.denoise

import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** den's control socket protocol; see den's src/proto.zig. */
object Den {
    const val ATTACH = 1
    const val SNAPSHOT = 2
    const val OUTPUT = 3
    const val INPUT = 4
    const val RESIZE = 5
    const val DETACH = 8

    /** The payload of [DETACH] that ends only the connection. Without it, den gives the size to someone else. */
    val KEEP_SIZE = byteArrayOf(1)
    const val EVENT = 9
    const val DISPLAY = 13

    /** Snapshot and output payloads start with a u64 offset; the terminal's bytes follow. */
    const val OFFSET_LEN = 8

    /** den allows 1 GiB. A phone doesn't have that to spare. */
    private const val MAX_FRAME = 64 shl 20

    class Frame(val type: Int, val payload: ByteArray)

    fun frame(type: Int, payload: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(4 + 1 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(1 + payload.size).put(type.toByte()).put(payload).array()

    /** The payload of [RESIZE]. */
    fun size(cols: Int, rows: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        .putShort(cols.toShort()).putShort(rows.toShort()).array()

    /**
     * What programs hear when they ask for the terminal's colors and the size of a [cell] in pixels.
     * den only keeps it until we attach, resize or type. A den from before that ignores it.
     */
    fun display(text: Int, background: Int, cell: Pair<Int, Int>): ByteArray =
        frame(DISPLAY, ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (color in listOf(text, background)) for (shift in listOf(16, 8, 0)) put((color shr shift).toByte())
            putShort(cell.first.toShort()).putShort(cell.second.toShort())
        }.array())

    /**
     * Unless [typing], we can't type, and our size doesn't count, so the terminal on the Mac
     * stays as it is.
     */
    fun attach(cols: Int, rows: Int, typing: Boolean) = frame(ATTACH, size(cols, rows) + (if (typing) 1 else 0).toByte())

    /** Cuts a byte stream, which arrives in chunks of any size, into frames. */
    class Reader(private val nextChunk: suspend () -> ByteArray?) {
        private var chunk = ByteArray(0)
        private var pos = 0

        /** The next frame, or null if the stream ended after a whole one. */
        suspend fun next(): Frame? {
            while (pos == chunk.size) {
                chunk = nextChunk() ?: return null
                pos = 0
            }
            val len = ByteBuffer.wrap(read(4)).order(ByteOrder.LITTLE_ENDIAN).int
            if (len !in 1..MAX_FRAME) throw IOException("den sent a frame of $len bytes")
            return Frame(read(1)[0].toInt(), read(len - 1))
        }

        private suspend fun read(n: Int): ByteArray {
            val out = ByteArray(n)
            var have = 0
            while (have < n) {
                if (pos == chunk.size) {
                    chunk = nextChunk() ?: throw EOFException("den closed the connection inside a frame")
                    pos = 0
                    continue
                }
                val take = minOf(n - have, chunk.size - pos)
                chunk.copyInto(out, have, pos, pos + take)
                have += take
                pos += take
            }
            return out
        }
    }
}
