package pub.mkm.denoise

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * A model that the phone downloads: the [files] in the archive at [url], which has [size] bytes. They
 * go into [folder]. That takes [room] bytes for a moment, for the archive and the files together.
 */
class Pack(
    private val home: File, private val folder: String, private val url: String, val size: Long, private val sha256: String,
    private val files: Set<String>, private val room: Long,
) {
    sealed interface State {
        /** With a [part] of the model, in bytes, when the download stopped. */
        data class Off(val part: Long) : State
        data class Loading(val done: Long) : State
        data object Unpacking : State
        data object Ready : State
    }

    val dir = File(home, folder)
    private val part = File(home, "$folder.part")

    var state by mutableStateOf(if (dir.exists()) State.Ready else State.Off(part.length()))
        private set

    /** Why it isn't there, or empty. */
    var trouble by mutableStateOf("")
        private set

    suspend fun install() {
        if (state == State.Ready) return
        trouble = ""
        state = State.Loading(part.length())
        try {
            withContext(Dispatchers.IO) {
                if (home.usableSpace + part.length() < room) throw IOException("The phone needs ${room / 100_000_000 / 10.0} GB of free space")
                fetch(http, url, size, part) { state = State.Loading(it) }
                state = State.Unpacking
                if (sha256(part) != sha256) {
                    part.delete()
                    throw IOException("The file is damaged")
                }
                unpack(part, dir, files)
                part.delete()
            }
            state = State.Ready
        } catch (e: CancellationException) {
            state = if (dir.exists()) State.Ready else State.Off(part.length())
            throw e
        } catch (e: Exception) {
            Log.w(TAG, folder, e)
            trouble = "That didn't work. (${e.message})"
            state = State.Off(part.length())
        }
    }

    /** Nothing may be using it. */
    suspend fun delete() {
        trouble = ""
        withContext(Dispatchers.IO) {
            dir.deleteRecursively()
            part.delete()
        }
        state = State.Off(0)
    }

    private companion object {
        val http by lazy { OkHttpClient() }
    }
}

/** Downloads [url], which has [size] bytes, to [part]. Goes on where it stopped the last time. */
internal suspend fun fetch(http: OkHttpClient, url: String, size: Long, part: File, progress: (Long) -> Unit) {
    var done = part.length()
    if (done < size) http.newCall(Request.Builder().url(url).header("Range", "bytes=$done-").build()).execute().use { response ->
        if (!response.isSuccessful) throw IOException("The server says ${response.code}")
        // A server that doesn't know ranges sends everything again.
        val more = response.code == 206
        if (!more) done = 0
        FileOutputStream(part, more).use { out ->
            val from = response.body.byteStream()
            val buffer = ByteArray(1 shl 16)
            while (done < size) {
                currentCoroutineContext().ensureActive()
                val n = from.read(buffer)
                if (n < 0) throw IOException("The download stopped")
                out.write(buffer, 0, n)
                done += n
                progress(done)
            }
        }
    }
}

internal fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use {
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Unpacks the model's [files] from [archive] into [dir], which is there only once it is complete. */
internal suspend fun unpack(archive: File, dir: File, files: Set<String>) {
    val new = File(dir.path + ".new")
    new.deleteRecursively()
    try {
        new.mkdirs()
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(1 shl 16))).use { tar ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val name = (tar.nextEntry ?: break).name.substringAfterLast('/')
                if (name in files) File(new, name).outputStream().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = tar.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
        }
        if (new.list().orEmpty().toSet() != files) throw IOException("Files are missing")
        if (!new.renameTo(dir)) throw IOException("Can't keep the files")
    } finally {
        new.deleteRecursively()
    }
}
