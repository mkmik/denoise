package pub.mkm.denoise

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * Writes down what the user says, on the phone itself. It needs a speech model, which it downloads
 * when the user switches dictation on. Having the model is what "on" means, so nothing else is saved.
 */
class Dictation(context: Context, private val scope: CoroutineScope) {
    sealed interface Voice {
        /** With a [part] of the model, in bytes, when the download stopped. */
        data class Off(val part: Long) : Voice
        data class Loading(val done: Long) : Voice
        data object Unpacking : Voice
        data object Ready : Voice
    }

    private val dir = File(context.filesDir, "voice")
    private val part = File(context.filesDir, "voice.part")
    private val http by lazy { OkHttpClient() }

    var voice by mutableStateOf(if (dir.exists()) Voice.Ready else Voice.Off(part.length()))
        private set

    /** Why there is no model, or empty. */
    var trouble by mutableStateOf("")
        private set
    private var download: Job? = null

    fun switch(on: Boolean) {
        val before = download
        download = scope.launch {
            before?.cancelAndJoin()
            if (on) install() else {
                // It may still be reading the model.
                dictating?.join()
                withContext(Dispatchers.IO) {
                    dir.deleteRecursively()
                    part.delete()
                }
                trouble = ""
                voice = Voice.Off(0)
            }
        }
    }

    private suspend fun install() {
        if (voice == Voice.Ready) return
        trouble = ""
        voice = Voice.Loading(part.length())
        try {
            withContext(Dispatchers.IO) {
                if (dir.parentFile!!.usableSpace + part.length() < ROOM) throw IOException("The phone needs ${ROOM / 100_000_000 / 10.0} GB of free space")
                fetch(http, URL, SIZE, part) { voice = Voice.Loading(it) }
                voice = Voice.Unpacking
                if (sha256(part) != SHA256) {
                    part.delete()
                    throw IOException("The file is damaged")
                }
                unpack(part, dir)
                part.delete()
            }
            voice = Voice.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "voice", e)
            trouble = "That didn't work. (${e.message})"
            voice = Voice.Off(part.length())
        }
    }

    /** The message that gets the text, while there is one. */
    var into by mutableStateOf<MutableState<TextFieldValue>?>(null)
        private set

    /** Whether the microphone is on. When it isn't and there is still an [into], the text is on its way. */
    var listening by mutableStateOf(false)
        private set

    /** Why there is no text, or empty. */
    var problem by mutableStateOf("")
    private var dictating: Job? = null

    /** Listens until [stop], and then adds the text to [message]. Needs the permission for the microphone. */
    fun listen(message: MutableState<TextFieldValue>) {
        if (into != null || voice != Voice.Ready) return
        into = message
        listening = true
        problem = ""
        dictating = scope.launch {
            try {
                val text = hear()
                if (text.isEmpty()) problem = "Heard nothing." else message.value = message.value.insert(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "dictation", e)
                problem = "Dictation didn't work. (${e.message})"
            } finally {
                listening = false
                into = null
            }
        }
    }

    /** Switches the microphone off, if it is on for [message]. */
    fun stop(message: MutableState<TextFieldValue>) {
        if (into === message) listening = false
    }

    private suspend fun hear(): String = coroutineScope {
        // Takes a while, so it starts while the user speaks. It isn't kept, because it takes almost 2 GB of memory.
        val engine = async(Dispatchers.Default) { recognizer() }
        try {
            val sound = withContext(Dispatchers.IO) { record() }
            listening = false
            withContext(Dispatchers.Default) { cut(sound).map { write(engine.await(), it) }.filter { it.isNotEmpty() }.joinToString(" ") }
        } finally {
            withContext(NonCancellable) { runCatching { engine.await() }.getOrNull()?.release() }
        }
    }

    private fun recognizer(): OfflineRecognizer {
        fun file(name: String) = File(dir, name).path
        return OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(file(ENCODER), file(DECODER), file(JOINER)),
                    tokens = file(TOKENS), modelType = "nemo_transducer", numThreads = 4,
                ),
            ),
        )
    }

    private fun write(engine: OfflineRecognizer, sound: FloatArray): String {
        val stream = engine.createStream()
        try {
            stream.acceptWaveform(sound, RATE)
            engine.decode(stream)
            return engine.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    /** What the microphone hears, until [listening] is off. */
    @SuppressLint("MissingPermission")
    private suspend fun record(): FloatArray {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        // The buffer takes a second, in bytes, so nothing is lost when the phone is busy.
        val mic = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(least, RATE * 4),
        )
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone doesn't work")
            mic.startRecording()
            val sound = FloatArray(LONGEST)
            var size = 0
            do {
                currentCoroutineContext().ensureActive()
                val n = mic.read(sound, size, minOf(RATE / 10, LONGEST - size), AudioRecord.READ_BLOCKING)
                if (n < 0) throw IOException("The microphone stopped: $n")
                size += n
            } while (listening && size < LONGEST)
            return sound.copyOf(size)
        } finally {
            mic.release()
        }
    }

    companion object {
        /**
         * Ribbon 1 by OpenWhispr: NVIDIA's Parakeet TDT 0.6B v3, trained further on spoken code,
         * commands and technical names. It is under the AGPL, so it isn't part of the app.
         */
        private const val URL = "https://huggingface.co/OpenWhispr/ribbon-1/resolve/54e728bc1eaa755c71c825240fd751088f534d08/onnx/sherpa-onnx-ribbon-1-int8.tar.bz2"
        private const val SHA256 = "fddc7856f0d0bba14ce162963c0cb56001d0f1358c6fb56eb475161bf5e1c39c"
        const val SIZE = 508_471_871L

        /** What the download and the unpacked model take together. */
        private const val ROOM = 1_200_000_000L

        /** Samples per second. */
        internal const val RATE = 16_000

        /** The microphone goes off by itself after 5 minutes. */
        private const val LONGEST = 5 * 60 * RATE
    }
}

private const val ENCODER = "encoder.int8.onnx"
private const val DECODER = "decoder.int8.onnx"
private const val JOINER = "joiner.int8.onnx"
private const val TOKENS = "tokens.txt"
internal val VOICE_FILES = setOf(ENCODER, DECODER, JOINER, TOKENS)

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

/** Unpacks the model's files from [archive] into [dir], which is there only once it is complete. */
internal suspend fun unpack(archive: File, dir: File) {
    val new = File(dir.path + ".new")
    new.deleteRecursively()
    try {
        new.mkdirs()
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(1 shl 16))).use { tar ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val name = (tar.nextEntry ?: break).name.substringAfterLast('/')
                if (name in VOICE_FILES) File(new, name).outputStream().use { out ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = tar.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
        }
        if (new.list().orEmpty().toSet() != VOICE_FILES) throw IOException("Files are missing")
        if (!new.renameTo(dir)) throw IOException("Can't keep the files")
    } finally {
        new.deleteRecursively()
    }
}

/**
 * Cuts [sound] into parts of at most [most] samples, because the model needs more memory the longer
 * a part is. It cuts at the quietest tenth of a second among the last [near] samples of each, to not
 * cut a word in two.
 */
internal fun cut(sound: FloatArray, most: Int = 30 * Dictation.RATE, near: Int = 8 * Dictation.RATE, moment: Int = Dictation.RATE / 10): List<FloatArray> {
    val parts = mutableListOf<FloatArray>()
    var from = 0
    while (sound.size - from > most) {
        val end = from + most
        val quiet = (end - near..end - moment step moment).minBy { at -> (at until at + moment).sumOf { abs(sound[it]).toDouble() } }
        parts += sound.copyOfRange(from, quiet + moment / 2)
        from = quiet + moment / 2
    }
    return parts + sound.copyOfRange(from, sound.size)
}

/** Puts [new] where the cursor is, or in place of what is selected, and the cursor after it. */
internal fun TextFieldValue.insert(new: String): TextFieldValue {
    val before = text.take(selection.min)
    val after = text.drop(selection.max)
    val start = if (before.isEmpty() || before.last().isWhitespace()) "$before$new" else "$before $new"
    return TextFieldValue(if (after.firstOrNull()?.isLetterOrDigit() == true) "$start $after" else start + after, TextRange(start.length))
}
