package pub.mkm.denoise

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.content.edit
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * Writes down what the user says, on the phone itself. It needs a speech model, which it downloads
 * when the user switches dictation on. Having the [chosen] model is what "on" means, so only the
 * choice is saved. Models that were chosen before stay, so going back to one is quick.
 */
class Dictation(context: Context, private val scope: CoroutineScope, private val prefs: SharedPreferences) {
    sealed interface Voice {
        /** With a [part] of the model, in bytes, when the download stopped. */
        data class Off(val part: Long) : Voice
        data class Loading(val done: Long) : Voice
        data object Unpacking : Voice
        data object Ready : Voice
    }

    private val home = context.filesDir
    private val http by lazy { OkHttpClient() }

    private val Speech.dir get() = File(home, folder)
    private val Speech.part get() = File(home, "$folder.part")

    private val voices = mutableStateMapOf<Speech, Voice>().also { all ->
        for (speech in Speech.entries) all[speech] = if (speech.dir.exists()) Voice.Ready else Voice.Off(speech.part.length())
    }

    fun voice(speech: Speech): Voice = voices.getValue(speech)

    /** The model that writes. */
    var chosen by mutableStateOf(Speech.of(prefs.getString(SPEECH, null)))
        private set
    val voice get() = voice(chosen)

    /** Why there is no model, or empty. */
    var trouble by mutableStateOf("")
        private set
    private var download: Job? = null

    /** Downloads the [chosen] model, or deletes it. */
    fun switch(on: Boolean) {
        val speech = chosen
        instead {
            if (on) install(speech) else {
                // It may still be reading the model.
                dictating?.join()
                withContext(Dispatchers.IO) {
                    speech.dir.deleteRecursively()
                    speech.part.delete()
                }
                voices[speech] = Voice.Off(0)
            }
        }
    }

    /** Writes with [speech] from the next dictation on. Downloads it if dictation is on. */
    fun choose(speech: Speech) {
        if (speech == chosen) return
        val on = voice !is Voice.Off
        chosen = speech
        prefs.edit { putString(SPEECH, speech.name) }
        instead { if (on) install(speech) }
    }

    /** Does [work] once the download before it has stopped. */
    private fun instead(work: suspend () -> Unit) {
        val before = download
        trouble = ""
        download = scope.launch {
            // Also when this one is stopped, too. Otherwise the next one could write to the same file.
            withContext(NonCancellable) { before?.cancelAndJoin() }
            work()
        }
    }

    private suspend fun install(speech: Speech) {
        if (voice(speech) == Voice.Ready) return
        val part = speech.part
        trouble = ""
        voices[speech] = Voice.Loading(part.length())
        try {
            withContext(Dispatchers.IO) {
                if (home.usableSpace + part.length() < ROOM) throw IOException("The phone needs ${ROOM / 100_000_000 / 10.0} GB of free space")
                fetch(http, speech.url, speech.size, part) { voices[speech] = Voice.Loading(it) }
                voices[speech] = Voice.Unpacking
                if (sha256(part) != speech.sha256) {
                    part.delete()
                    throw IOException("The file is damaged")
                }
                unpack(part, speech.dir, speech.files)
                part.delete()
            }
            voices[speech] = Voice.Ready
        } catch (e: CancellationException) {
            voices[speech] = if (speech.dir.exists()) Voice.Ready else Voice.Off(part.length())
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "voice", e)
            trouble = "That didn't work. (${e.message})"
            voices[speech] = Voice.Off(part.length())
        }
    }

    /** The message that gets the text, while there is one. */
    var into by mutableStateOf<MutableState<TextFieldValue>?>(null)
        private set

    /** Whether the microphone is on. When it isn't and there is still an [into], the text is on its way. */
    var listening by mutableStateOf(false)
        private set

    /** How loud the last [LEVELS] moments were, from 0 to 1. */
    var levels by mutableStateOf(emptyList<Float>())
        private set

    /** What the current phrase sounds like so far. It can still change. Null until the model is loaded. */
    var guess by mutableStateOf<String?>(null)
        private set

    /** Where the next phrase goes in the message. */
    private var place = TextRange.Zero

    /** Why there is no text, or empty. */
    var problem by mutableStateOf("")
    private var dictating: Job? = null

    /** Listens until [stop], and adds each phrase to [message] when it is over. Needs the permission for the microphone. */
    fun listen(message: MutableState<TextFieldValue>) {
        if (into != null || voice != Voice.Ready) return
        into = message
        place = message.value.selection
        listening = true
        levels = emptyList()
        guess = null
        problem = ""
        dictating = scope.launch {
            var empty = true
            try {
                hear { phrase ->
                    empty = false
                    val (new, next) = message.value.insert(phrase, place)
                    message.value = new
                    place = next
                }
                if (empty) problem = "Heard nothing."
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

    /** The user changed [message] to [new], maybe while speaking. The next phrase still goes where it belongs. */
    fun edit(message: MutableState<TextFieldValue>, new: TextFieldValue) {
        if (into === message) place = place.after(message.value.text, new.text)
        message.value = new
        problem = ""
    }

    /** Switches the microphone off, if it is on for [message]. */
    fun stop(message: MutableState<TextFieldValue>) {
        if (into === message) listening = false
    }

    /**
     * Gives each phrase to [settle]. The model can't listen along: it only writes down sound that is
     * complete. But it is fast, so it writes the current phrase again and again, as a [guess].
     */
    private suspend fun hear(settle: (String) -> Unit) = supervisorScope {
        // Takes a while, so it starts while the user speaks. It isn't kept, because it can take almost 2 GB of memory.
        val dir = chosen.dir
        val loading = async(Dispatchers.Default) { recognizer(dir) }
        try {
            val sound = FloatArray(LONGEST)
            val heard = AtomicInteger()
            val ear = async(Dispatchers.IO) { record(sound, heard) }
            val engine = loading.await()
            guess = ""
            var from = 0
            var seen = 0
            while (true) {
                // Asked first, so that nothing comes after what is heard by then.
                val last = ear.isCompleted
                val to = heard.get()
                if (!last && to - seen < RATE / 2) {
                    delay(50)
                    continue
                }
                seen = to
                val end = phraseEnd(sound, from, to) ?: if (last) to else null
                val text = if (from == to) "" else withContext(Dispatchers.Default) { write(engine, sound.copyOfRange(from, end ?: to)) }
                if (end == null) guess = text else {
                    if (text.isNotEmpty()) settle(text)
                    guess = ""
                    from = end
                    if (last && end == to) break
                }
            }
            // Fails if the microphone did. What it heard before that is written down.
            ear.await()
        } finally {
            withContext(NonCancellable) { runCatching { loading.await() }.getOrNull()?.release() }
        }
    }

    private fun recognizer(dir: File): OfflineRecognizer {
        fun file(name: String) = File(dir, name).path
        val provider = if (File(dir, CONFIG).exists()) "cpu:${file(CONFIG)}" else "cpu"
        return OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(file(ENCODER), file(DECODER), file(JOINER)),
                    tokens = file(TOKENS), modelType = "nemo_transducer", numThreads = 4, provider = provider,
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

    /** Fills [sound] with what the microphone hears, until [listening] is off. [heard] says how much is there. */
    @SuppressLint("MissingPermission")
    private suspend fun record(sound: FloatArray, heard: AtomicInteger) {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        // The buffer takes a second, in bytes, so nothing is lost when the phone is busy.
        val mic = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(least, RATE * 4),
        )
        try {
            if (mic.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone doesn't work")
            mic.startRecording()
            var size = 0
            do {
                currentCoroutineContext().ensureActive()
                val n = mic.read(sound, size, minOf(RATE / 20, sound.size - size), AudioRecord.READ_BLOCKING)
                if (n < 0) throw IOException("The microphone stopped: $n")
                levels = (levels + level(sound, size, size + n)).takeLast(LEVELS)
                size += n
                heard.set(size)
            } while (listening && size < sound.size)
        } finally {
            listening = false
            mic.release()
        }
    }

    companion object {
        private const val SPEECH = "speech"

        /** What the download and the unpacked model take together. */
        private const val ROOM = 1_200_000_000L

        /** Samples per second. */
        internal const val RATE = 16_000

        /** Three seconds, with 20 in each. */
        const val LEVELS = 60

        /** The microphone goes off by itself after 5 minutes. */
        private const val LONGEST = 5 * 60 * RATE
    }
}

/**
 * The speech models to choose from, as sherpa-onnx archives with [files] in them. They aren't
 * part of the app, because they are big, and Ribbon is under the AGPL. [size] is in bytes.
 */
enum class Speech(
    val label: String, val about: String, val folder: String, val url: String, val size: Long, val sha256: String, val files: Set<String> = VOICE_FILES,
) {
    /** NVIDIA's Parakeet TDT 0.6B v3, trained further on spoken code, commands and technical names. */
    RIBBON(
        "Ribbon 1", "By OpenWhispr. Made from Parakeet v3, and knows more technical words.", "voice",
        "https://huggingface.co/OpenWhispr/ribbon-1/resolve/54e728bc1eaa755c71c825240fd751088f534d08/onnx/sherpa-onnx-ribbon-1-int8.tar.bz2",
        508_471_871, "fddc7856f0d0bba14ce162963c0cb56001d0f1358c6fb56eb475161bf5e1c39c",
    ),

    /**
     * The encoders of these two have the weights in a file of their own, and come with settings for
     * less memory. The addresses have no version. If they put another file there, the checksum here
     * has to change, too.
     */
    PARAKEET_2(
        "Parakeet TDT 0.6B v2", "By NVIDIA. Only knows English, but better than v3.", "voice-parakeet-2",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2",
        482_423_982, "32138e576b4f074155bb3c51f3a7c242c741948b5fce2c6e670cfbf43ccd4775",
        VOICE_FILES + WEIGHTS + CONFIG,
    ),
    PARAKEET_3(
        "Parakeet TDT 0.6B v3", "By NVIDIA. Knows 25 European languages.", "voice-parakeet-3",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
        488_140_948, "45894326b0394a80b928be7f80dad937e94275acd0ebbd8de356c95f4d539f9d",
        VOICE_FILES + WEIGHTS + CONFIG,
    );

    companion object {
        fun of(name: String?) = entries.find { it.name == name } ?: RIBBON
    }
}

private const val ENCODER = "encoder.int8.onnx"
private const val DECODER = "decoder.int8.onnx"
private const val JOINER = "joiner.int8.onnx"
private const val TOKENS = "tokens.txt"
private const val WEIGHTS = "encoder.int8.weights"
private const val CONFIG = "ort.config"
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

/** How loud [sound] is between [from] and [to]: 0 at -60 dB or less, 1 at -10 dB or more. */
internal fun level(sound: FloatArray, from: Int, to: Int): Float {
    if (from == to) return 0f
    val power = (from until to).sumOf { sound[it].toDouble() * sound[it] } / (to - from)
    return ((20 * log10(sqrt(power)) + 60) / 50).coerceIn(0.0, 1.0).toFloat()
}

/**
 * Where the phrase that starts at [from] ends, or null if it goes on. It is over when it was quiet
 * for a [pause], compared to its loudest moment. One of more than [most] samples ends at the
 * quietest [moment] among the last [near] of these, to not cut a word in two: the model needs more
 * time and memory the longer a phrase is.
 */
internal fun phraseEnd(
    sound: FloatArray, from: Int, to: Int,
    most: Int = 15 * Dictation.RATE, near: Int = 5 * Dictation.RATE, pause: Int = Dictation.RATE * 3 / 2, moment: Int = Dictation.RATE / 10,
): Int? {
    fun loud(at: Int) = (at until at + moment).sumOf { abs(sound[it]).toDouble() }
    if (to - from > most) {
        val end = from + most
        return (end - near..end - moment step moment).minBy(::loud) + moment / 2
    }
    if (to - from <= pause) return null
    val quiet = (to - pause..to - moment step moment).maxOf(::loud)
    val loudest = (from..to - moment step moment).maxOf(::loud)
    // A tenth is 20 dB less. Where it is too noisy for that, phrases end at [most].
    return if (quiet < loudest / 10) to - pause / 2 else null
}

/** Puts [new] in [place], with spaces around it. Also says where the next text goes. The cursor stays where it is, or moves along if it is in [place]. */
internal fun TextFieldValue.insert(new: String, place: TextRange): Pair<TextFieldValue, TextRange> {
    val before = text.take(place.min)
    val after = text.drop(place.max)
    val start = if (before.isEmpty() || before.last().isWhitespace()) "$before$new" else "$before $new"
    val all = if (after.firstOrNull()?.isLetterOrDigit() == true) "$start $after" else start + after
    val next = TextRange(start.length)
    fun moved(at: Int) = if (at <= place.min) at else maxOf(start.length, at + all.length - text.length)
    return TextFieldValue(all, if (selection == place) next else TextRange(moved(selection.start), moved(selection.end))) to next
}

/** Where this place is after an edit made [new] out of [old]. */
internal fun TextRange.after(old: String, new: String): TextRange {
    val same = old.commonPrefixWith(new).length
    val rest = old.commonSuffixWith(new).length
    fun moved(at: Int) = when {
        old.length - at <= rest -> new.length - (old.length - at)
        at <= same -> at
        // The text around it changed.
        else -> new.length - rest
    }
    return TextRange(moved(start), moved(end))
}
