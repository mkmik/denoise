package pub.mkm.denoise

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads text aloud, on the phone itself. Like [Dictation], it needs a model, which it downloads when
 * the user switches it on.
 *
 * The model is Supertonic 3. Kokoro sounds good too, but in sherpa-onnx it silently leaves out
 * numbers and all words that it doesn't know, such as "GitHub". That is dangerous for "Delete 69 files?".
 */
class Reader(context: Context, private val scope: CoroutineScope, private val prefs: SharedPreferences) {
    val pack = Pack(
        context.filesDir, "reader-supertonic-3",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2",
        128_774_318, "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427",
        setOf(DURATION, TEXT, VECTOR, VOCODER, SETTINGS, INDEX, VOICES), room = 400_000_000,
    )
    private var download: Job? = null

    /** Downloads the model, or deletes it. */
    fun switch(on: Boolean) {
        stop()
        val before = download
        download = scope.launch {
            // Also when this one is stopped, too. Otherwise the next one could write to the same file.
            withContext(NonCancellable) { before?.cancelAndJoin() }
            if (on) pack.install() else {
                job?.join()
                pack.delete()
            }
        }
    }

    var voice by mutableStateOf(Voice.of(prefs.getString(VOICE, null)))
        private set

    /** Reads with [voice] from now on, and lets the user hear it. */
    fun choose(voice: Voice) {
        this.voice = voice
        prefs.edit { putString(VOICE, voice.name) }
        if (pack.state == Pack.State.Ready) read(voice, "This is how I sound. The tests passed, and 3 files have changed.")
    }

    /** Whose text it reads now, or null. */
    var source by mutableStateOf<Any?>(null)
        private set

    /** Why it doesn't read, or empty. */
    var problem by mutableStateOf("")

    private var job: Job? = null

    private val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Makes music quieter meanwhile, and lets a call or a video end the reading. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(sound)
        .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stop() }
        .build()

    /** Reads the [text] of [from], instead of what it was reading. */
    fun read(from: Any, text: String) {
        stop()
        val parts = speakable(text)
        problem = when {
            pack.state is Pack.State.Off -> "To hear this, turn on \"Read terminals aloud\" in Settings."
            pack.state != Pack.State.Ready -> "The voice is still being downloaded."
            parts.isEmpty() -> "There is nothing to read."
            audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> "Another app is using the sound."
            else -> ""
        }
        if (problem.isNotEmpty()) return
        source = from
        val before = job
        job = scope.launch {
            // One model in memory is enough.
            withContext(NonCancellable) { before?.join() }
            try {
                speak(parts)
                stop()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "reading aloud", e)
                stop()
                problem = "Reading aloud didn't work. (${e.message})"
            }
        }
    }

    /** Stops, if it reads something of [from], or whatever it reads. */
    fun stop(from: Any? = source) {
        if (source == null || from !== source) return
        source = null
        job?.cancel()
        audio.abandonAudioFocusRequest(focus)
    }

    /** Makes the sound of the next parts while one is playing. */
    private suspend fun speak(parts: List<String>) = coroutineScope {
        val sounds = Channel<FloatArray>(2)
        val ready = Channel<Int>(1)
        val voice = voice
        launch(Dispatchers.Default) {
            // Not kept, because it takes some 400 MB of memory. Loading takes less than a second.
            val engine = engine(pack.dir)
            try {
                ready.send(engine.sampleRate())
                for (part in parts) {
                    ensureActive()
                    sounds.send(engine.generateWithConfig(part, GenerationConfig(sid = voice.id, speed = SPEED, numSteps = STEPS, extra = mapOf("lang" to "en"))).samples)
                }
                sounds.close()
            } finally {
                engine.release()
            }
        }
        withContext(Dispatchers.IO) { play(ready.receive(), sounds) }
    }

    private suspend fun play(rate: Int, sounds: Channel<FloatArray>) {
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val least = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        // Half a second, in bytes.
        val track = AudioTrack.Builder().setAudioAttributes(sound).setAudioFormat(format).setBufferSizeInBytes(maxOf(least, rate * 2)).build()
        try {
            track.play()
            var written = 0
            for (sound in sounds) {
                var at = 0
                // In small pieces, so that it can stop at once.
                while (at < sound.size) {
                    currentCoroutineContext().ensureActive()
                    val n = track.write(sound, at, minOf(rate / 10, sound.size - at), AudioTrack.WRITE_BLOCKING)
                    if (n < 0) throw IOException("The loudspeaker stopped: $n")
                    at += n
                    written += n
                }
            }
            // Plays what is still in the buffer. Android doesn't tell when that is done, so this adds a moment.
            val left = written - track.playbackHeadPosition
            track.stop()
            delay(left * 1000L / rate + 150)
        } finally {
            track.release()
        }
    }

    private fun engine(dir: File): OfflineTts {
        fun file(name: String) = File(dir, name).path
        return OfflineTts(
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = file(DURATION), textEncoder = file(TEXT), vectorEstimator = file(VECTOR), vocoder = file(VOCODER),
                        ttsJson = file(SETTINGS), unicodeIndexer = file(INDEX), voiceStyle = file(VOICES),
                    ),
                    numThreads = 4,
                ),
            ),
        )
    }

    private companion object {
        const val DURATION = "duration_predictor.int8.onnx"
        const val TEXT = "text_encoder.int8.onnx"
        const val VECTOR = "vector_estimator.int8.onnx"
        const val VOCODER = "vocoder.int8.onnx"
        const val SETTINGS = "tts.json"
        const val INDEX = "unicode_indexer.bin"
        const val VOICES = "voice.bin"

        const val VOICE = "voice"

        /** What Supertone uses. */
        const val SPEED = 1.05f

        /** More sound better, and take longer. With 5, some numbers were hard to understand. */
        const val STEPS = 8
    }
}

/**
 * A voice of the model, which knows it as [id]. The [name] is what gets saved.
 *
 * Supertone doesn't say which accents its 10 voices have: 0 to 4 are women, 5 to 9 are men. A model that
 * recognizes accents heard a British one in 4 and 9, and an American one in all others. None is Australian.
 */
enum class Voice(val label: String, val id: Int) {
    AMERICAN_WOMAN("American, female", 1),
    AMERICAN_MAN("American, male", 5),
    BRITISH_WOMAN("British, female", 4),
    BRITISH_MAN("British, male", 9);

    companion object {
        /** The voice saved as [name]. A name we don't know, or none, is the default. */
        fun of(name: String?) = entries.find { it.name == name } ?: AMERICAN_MAN
    }
}

/** Frames, bullets, spinners and icons, rows of the same sign, such as "-----", and what all web addresses start with. */
private val NOISE = Regex("[\\p{So}\\p{Co}\\p{Cc}\\u2500-\\u27bf]|([^\\p{L}\\p{N}\\s])\\1{2,}|https?://")
private val SPACES = Regex("\\s+")

/** Where a sentence ends. Not after the number in "1. Yes". */
private val ENDS = Regex("\\n|(?<=\\p{L}[.!?])\\s+(?=\\p{Lu})")

/**
 * What to say for the [text] of a terminal, without what only makes sense to the eye. It is in parts of
 * [least] to [most] characters: the first sound comes sooner when they are short, but the model
 * mumbles when it gets a single word. A paragraph can be shorter.
 */
internal fun speakable(text: String, least: Int = 40, most: Int = 200): List<String> {
    val parts = mutableListOf<String>()
    val paragraph = StringBuilder()
    for (raw in text.lines() + "") {
        val line = raw.replace(NOISE, " ").replace(SPACES, " ").trim()
        if (line.none(Char::isLetterOrDigit)) {
            if (paragraph.isNotEmpty()) parts += paragraph.split(ENDS).flatMap { it.cut(most) }.join(least, most)
            paragraph.clear()
            continue
        }
        // Programs wrap lines themselves, and then a sentence goes on in the next one.
        if (paragraph.isNotEmpty()) paragraph.append(if (raw.trimStart().first().isLowerCase()) ' ' else '\n')
        paragraph.append(line)
    }
    return parts
}

/** Pieces of at most [most] characters, cut at a space if there is one. */
private fun String.cut(most: Int): List<String> {
    if (length <= most) return listOf(this)
    val at = lastIndexOf(' ', most).takeIf { it > 0 } ?: most
    return listOf(take(at)) + drop(at).trimStart().cut(most)
}

/** Puts short ones together until they have [least] characters, but not more than [most]. */
private fun List<String>.join(least: Int, most: Int): List<String> = fold(emptyList<String>()) { done, next ->
    val last = done.lastOrNull()
    if (last != null && minOf(last.length, next.length) < least && last.length + 1 + next.length <= most) done.dropLast(1) + "$last\n$next" else done + next
}
