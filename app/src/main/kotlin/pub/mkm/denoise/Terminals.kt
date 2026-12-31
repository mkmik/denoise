package pub.mkm.denoise

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs
import kotlin.math.sqrt

/** Things by name, with the least recently used first. Has [max], or more when none [mayGo]. */
class Recent<T : Any>(private val max: Int, private val mayGo: (T) -> Boolean, private val drop: (T) -> Unit) {
    private val all = LinkedHashMap<String, T>(16, 0.75f, true)

    fun get(name: String, make: () -> T): T {
        all[name]?.let { return it }
        val new = make()
        all[name] = new
        for ((old, thing) in all.toList()) {
            if (all.size <= max) break
            if (thing === new || !mayGo(thing)) continue
            all.remove(old)
            drop(thing)
        }
        return new
    }

    fun list(which: (String) -> Boolean = { true }): List<T> = all.filterKeys(which).values.toList()

    fun clear(which: (String) -> Boolean = { true }) {
        val old = list(which)
        all.keys.removeIf(which)
        old.forEach(drop)
    }
}

/**
 * The terminals looked at last. They stay connected, so that going back to one is instant. One
 * that had to be disconnected keeps its picture, and shows it until it is connected again.
 */
class Terminals(private val scope: CoroutineScope, private val colors: () -> TerminalColors?, private val face: () -> Face) {
    private val screens = Recent<Screen>(MAX, { !it.shown }, { it.close() })

    /** The terminal of the tab with id [tab] on the [connection] with that id. */
    fun get(connection: String, tab: String): Screen = screens.get("$connection $tab") { Screen(colors(), face, scope) }

    /** The ids of the connection and the tab that the user interacted with last. */
    var last: Pair<String, String>? = null
        private set

    /** The user looks at this one now, and may be [interactive]. */
    fun use(connection: String, tab: String, interactive: Boolean) {
        get(connection, tab)
        if (interactive) last = connection to tab
    }

    /** Disconnects the one of [connection] that was looked at the longest ago. Returns false if there is none. */
    fun makeRoom(connection: String): Boolean =
        screens.list(of(connection)).firstOrNull { it.connected && !it.front }?.disconnect() != null

    /** All of them, or those of one [connection]. */
    fun disconnect(connection: String? = null) = screens.list(of(connection)).forEach { it.disconnect() }
    fun clear(connection: String? = null) = screens.clear(of(connection))

    /** The font is another one now. */
    fun refont() = screens.list().forEach { it.refont() }

    private fun of(connection: String?): (String) -> Boolean = { connection == null || it.startsWith("$connection ") }

    private companion object {
        /** On one Mac, with dennet and two [Panels], just within the 10 that sshd allows. What else needs one, now and then, makes room. */
        const val MAX = 7
    }
}

/** What the phone's screen has room for. */
data class Fit(val cols: Int, val rows: Int, val textSize: Float) {
    /** Whether only the height differs, by a few lines. */
    fun near(other: Fit) = copy(rows = other.rows) == other && abs(rows - other.rows) <= 5
}

/** A den's terminal. Everything runs on the main thread. */
class Screen(private val colors: TerminalColors?, private val face: () -> Face, private val scope: CoroutineScope) : AutoCloseable {
    /** What to connect to: a den's socket and process, on the Mac or [via] it. When [typing], the terminal gets our size. */
    data class Wish(val mac: Mac, val socket: String, val pid: Int, val via: String?, val typing: Boolean)

    var vt by mutableStateOf<Vt?>(null)
        private set

    /** Goes up when the picture changes: it is drawn into the same bitmap. */
    var drawn by mutableIntStateOf(0)
        private set
    var attached by mutableStateOf(false)
        private set
    var atBottom by mutableStateOf(true)
        private set

    /** Why it doesn't connect, or empty. */
    var problem by mutableStateOf("")
        private set

    /** Whether the user is looking at it. */
    val front get() = looking.value
    private val looking = MutableStateFlow(false)

    /** Whether someone else set the size while the user was typing here, such as by typing on the Mac. Then this one only watches, until the user wants the terminal back. */
    var taken by mutableStateOf(false)
        private set

    /** What the user typed to take it back. It goes out once the terminal has our size again. */
    private var waiting: MutableList<ByteArray>? = null

    /** The size that the terminal really has, as columns and rows, once we know. */
    private val size = MutableStateFlow<Pair<Int, Int>?>(null)

    /** Whether the user has just come back to it, and we don't know yet whether someone else set the size meanwhile. */
    private var back = false

    /** How many places have its picture on screen. Two are side by side during a swipe, but only one is in [front]. */
    private var showing = 0
    val shown get() = showing > 0

    private var wish: Wish? = null
    private var job: Job? = null
    val connected get() = job?.isActive == true

    private val out = Channel<ByteArray>(Channel.UNLIMITED)
    private val changed = Channel<Unit>(Channel.CONFLATED)

    /** The size we asked for while typing, or null. */
    private var fit: Fit? = null
    private val ours get() = fit?.run { cols to rows }

    /** The size we asked for last, also after the user stopped typing, or null. */
    var last: Fit? = null
        private set

    /** The sizes we asked for in this connection, as columns and rows. */
    private val asked = mutableSetOf<Pair<Int, Int>>()

    /** Whether den says what size the terminal has. A den started before it did that doesn't. */
    private var tellsSize = true

    /** Connects, and stays connected. [fit] is asked for the size when [Wish.typing]. */
    fun open(wish: Wish, fit: suspend () -> Fit) {
        if (!front) back = attached && wish == this.wish && wish.typing
        // Coming back is using it, so it gets our size again if someone else set another one.
        val lost = !front && back && tellsSize && size.value != ours
        looking.value = true
        connect(wish, fit, anew = lost)
    }

    /**
     * The user looks at something else. It keeps its size, and stays connected. When it gave the size
     * back, the program would draw everything anew, now and when the user comes back, and maybe
     * nobody is at the Mac.
     */
    fun leave() {
        looking.value = false
        taken = false
        waiting = null
    }

    fun disconnect() {
        job?.cancel()
        problem = ""
    }

    private fun connect(new: Wish, fit: suspend () -> Fit, anew: Boolean) {
        if (connected && new == wish && !anew) return
        val old = job
        wish = new
        problem = ""
        job = scope.launch {
            // One after the other: the old one still gives the size back.
            old?.cancelAndJoin()
            // The keyboard slides in when typing starts. Wait for it, rather than resize twice.
            if (new.typing) delay(300)
            while (true) {
                problem = try {
                    follow(new, if (new.typing) fit() else null)
                    "The terminal hung up. Trying again…"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Resized) {
                    problem = ""
                    continue
                } catch (e: Exception) {
                    Log.w(TAG, "terminal", e)
                    e.message ?: e.toString()
                }
                waiting = null
                if (!front) break
                delay(2_000)
            }
        }
    }

    /** Draws what changes, while it is on screen. */
    suspend fun paint() {
        // Conflated: at most one draw per screen frame, however fast the output comes.
        for (x in changed) {
            withFrameNanos { }
            vt?.draw()
            atBottom = vt?.atBottom ?: true
            drawn++
        }
    }

    /** Whether to have a picture. It takes many megabytes, so only while it can be on screen. */
    fun show(on: Boolean) {
        showing += if (on) 1 else -1
        vt?.rest(!shown)
        if (on) vt?.draw()
    }

    /** Shows the den until it hangs up. */
    private suspend fun follow(w: Wish, fit: Fit?) = coroutineScope {
        this@Screen.fit = fit
        if (fit != null) last = fit
        size.value = null
        back = false
        asked.clear()
        // Typed into an earlier connection: the user saw it go nowhere.
        while (out.tryReceive().isSuccess) { }
        w.mac.socket(w.socket, w.via).use { s ->
            if (fit != null) s.write(display(fit))
            s.write(Den.attach(fit?.cols ?: 80, fit?.rows ?: 24, typing = fit != null))
            val helpers = mutableListOf(launch { for (frame in out) s.write(frame) })
            try {
                // The snapshot only makes sense at the right size, which comes after it.
                val held = mutableListOf<Den.Frame>()
                var sized = false
                channelFlow {
                    val frames = Den.Reader { s.stdout.receiveCatching().getOrNull() }
                    while (true) send(frames.next() ?: break)
                }.flowOn(Dispatchers.Default).collect { f ->
                    when (f.type) {
                        Den.SNAPSHOT, Den.OUTPUT -> if (sized) take(f) else held += f
                        Den.EVENT -> {
                            // Only the first event has everything. After that, it is what changed.
                            val e = JSONObject(String(f.payload))
                            if (e.has("cols")) {
                                tellsSize = true
                                val now = e.getInt("cols") to e.getInt("rows")
                                layout(now.first, now.second)
                                size.value = now
                            } else if (!sized) {
                                tellsSize = false
                                helpers += launch { ask(w) }
                                val now = fit?.run { cols to rows }
                                    ?: withTimeoutOrNull(10_000) { size.filterNotNull().first() }
                                    ?: throw IOException("Can't find the terminal's size")
                                layout(now.first, now.second)
                            }
                            if (!sized) {
                                helpers += launch { mind() }
                                if (fit != null) {
                                    waiting?.forEach { out.trySend(Den.frame(Den.INPUT, it)) }
                                    waiting = null
                                }
                            }
                            sized = true
                            held.forEach(::take)
                            held.clear()
                            attached = true
                            problem = ""
                        }
                    }
                    changed.trySend(Unit)
                }
            } finally {
                attached = false
                helpers.forEach { it.cancel() }
                // Only a user who stops interacting is done with it. Otherwise it keeps its size, so
                // that nothing is drawn anew when they come back.
                val done = w.typing && wish?.typing == false
                withContext(NonCancellable) {
                    withTimeoutOrNull(500) { runCatching { s.write(Den.frame(Den.DETACH, if (done) ByteArray(0) else Den.KEEP_SIZE)) } }
                }
            }
        }
    }

    /** Asks for the size of a terminal whose den doesn't tell it: all the time while the user looks at it, and otherwise once. */
    private suspend fun ask(w: Wish): Nothing = looking.collectLatest { front ->
        do {
            try {
                val sizes = w.mac.sizes(w.pid, w.via)
                if (front) sizes.collect {
                    // What came meanwhile is drawn for another size. Connecting anew also takes the size.
                    if (back && it != ours && it !in asked) throw Resized()
                    back = false
                    size.value = it
                } else if (size.value == null) size.value = sizes.firstOrNull()
            } catch (e: IOException) {
                Log.w(TAG, "terminal's size", e)
            }
            delay(5_000)
        } while (front)
    }

    /** Notices when someone else sets the size. While the user is away, that is fine. */
    private suspend fun mind(): Nothing = size.collectLatest { now ->
        if (now == null) return@collectLatest
        if (fit == null) {
            // What came since is drawn for the new size. den has a good picture of it.
            if (now != vt?.run { cols to rows }) throw Resized()
            return@collectLatest
        }
        // It can also be on its way to the size that we asked for last.
        if (now != ours && now in asked) delay(2_000)
        if (now != ours && front) taken = true
    }

    /** The user wants the terminal back, in the phone's size. */
    fun takeBack() {
        taken = false
    }

    private fun take(f: Den.Frame) {
        val vt = vt ?: return
        if (f.payload.size < Den.OFFSET_LEN) throw IOException("den sent a short frame")
        if (f.type == Den.SNAPSHOT) vt.reset()
        vt.write(f.payload, Den.OFFSET_LEN)
    }

    private fun layout(cols: Int, rows: Int) {
        if (cols !in 1..1000 || rows !in 1..1000) throw IOException("The terminal is $cols×$rows")
        val face = face()
        // Android refuses to draw bitmaps over 100 MB, with 4 bytes a pixel, or wider than 16384 pixels.
        val (w, h) = Vt.cell(100f, face)
        val most = 100 * minOf(sqrt(18e6f / (cols * rows) / (w * h)), 12_000f / (cols * w)).coerceAtLeast(0.02f)
        val textSize = minOf(fit?.textSize ?: READING_TEXT, most)
        vt?.layout(cols, rows, textSize, face) ?: run { vt = Vt(cols, rows, textSize, face, colors).also { it.rest(!shown) } }
    }

    /** What a cell looks like here. libghostty's own colors are white on black. */
    private fun display(fit: Fit) = Den.display(colors?.text ?: 0xffffff, colors?.background ?: 0, Vt.cell(fit.textSize, face()))

    fun refont() {
        vt?.run { layout(cols, rows) }
        if (attached) fit?.let { out.trySend(display(it)) }
        changed.trySend(Unit)
    }

    /** What the program wants to know of the mouse, as [Vt.wantsMouse] says it. Nothing while it can't be told. */
    val wantsMouse get() = vt?.takeIf { attached && fit != null && it.atBottom }?.wantsMouse ?: 0

    /** Tells the program that a [button] does [action] on cell x, y, if it wants to know. */
    fun mouse(action: Int, button: Int, x: Int, y: Int) {
        if (wantsMouse > 0) vt?.let { send(it.mouse(action, button, x, y)) }
    }

    /** The phone's own size changed while typing. When [loose], a few lines more or less are not worth making the program draw everything again. */
    fun resize(fit: Fit, loose: Boolean) {
        val old = this.fit
        if (!attached || old == null || fit == old || loose && fit.near(old)) return
        this.fit = fit
        last = fit
        asked += old.cols to old.rows
        asked += fit.cols to fit.rows
        out.trySend(display(fit))
        out.trySend(Den.frame(Den.RESIZE, Den.size(fit.cols, fit.rows)))
        // den only answers when the number of cells changes. When it doesn't, only the letters do.
        if (!tellsSize || vt?.cols == fit.cols && vt?.rows == fit.rows) {
            layout(fit.cols, fit.rows)
            changed.trySend(Unit)
        }
    }

    fun send(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (taken) {
            if (attached) waiting = mutableListOf()
            takeBack()
        }
        waiting?.let {
            it += bytes
            return
        }
        // Without a size of ours, the user only watches.
        if (!attached || fit == null) return
        out.trySend(Den.frame(Den.INPUT, bytes))
        toBottom()
    }

    fun toBottom() {
        vt?.toBottom()
        changed.trySend(Unit)
    }

    /** Scrolls by [lines], up when negative, with the finger on cell x, y. */
    fun scroll(lines: Int, x: Int, y: Int) {
        val vt = vt ?: return
        val bytes = vt.scroll(lines, x, y, typing = attached && fit != null)
        if (bytes == null) changed.trySend(Unit) else if (bytes.isNotEmpty()) out.trySend(Den.frame(Den.INPUT, bytes))
    }

    /** Whether an image or another file is on its way to the terminal. */
    var sending by mutableStateOf(false)
        private set

    /** Why the last one didn't arrive, or empty. */
    var sendProblem by mutableStateOf("")

    /**
     * Puts the file that [read] gets next to the program, and types its path. Agents
     * then take an image itself. Goes on when the user looks at something else.
     */
    fun send(read: () -> Attachment) {
        if (sending) return
        sending = true
        sendProblem = ""
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { read() }
                // Whoever took long to choose one comes back to a terminal that is still connecting.
                val w = ready()
                val path = w.mac.upload(file, w.via) ?: throw IOException("Can't write it there")
                ready()
                // As when a file is dropped on a terminal. The space keeps it apart from what comes next.
                vt?.let { send(it.paste("$path ")) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "file", e)
                sendProblem = "The file was not sent. ${e.message ?: e}"
            } finally {
                sending = false
            }
        }
    }

    /** Waits until the user can type into it, and says what it is connected to. */
    private suspend fun ready(): Wish =
        withTimeoutOrNull(30_000) { snapshotFlow { attached }.first { it && fit != null } }?.let { wish } ?: throw IOException("The terminal is not connected")

    override fun close() {
        disconnect()
        vt?.close()
        vt = null
    }

    /** The terminal has another size than the one that we draw it with. */
    private class Resized : Exception()

    private companion object {
        /** Sharp enough to zoom into. */
        const val READING_TEXT = 26f
    }
}
