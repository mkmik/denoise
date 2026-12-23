package pub.mkm.denoise

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import kotlin.math.sqrt

/** What the phone's screen has room for. */
private data class Fit(val cols: Int, val rows: Int, val textSize: Float)

/** A den's terminal, kept up to date while [follow] runs. */
private class Screen(private val colors: TerminalColors?) : AutoCloseable {
    var vt by mutableStateOf<Vt?>(null)
        private set

    /** Goes up when the picture changes: it is drawn into the same bitmap. */
    var drawn by mutableIntStateOf(0)
        private set
    var attached by mutableStateOf(false)
        private set
    var atBottom by mutableStateOf(true)
        private set

    private val out = Channel<ByteArray>(Channel.UNLIMITED)
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private var fit: Fit? = null

    /** Whether den says what size the terminal has. A den started before it did that doesn't. */
    private var tellsSize = true

    /** Shows the den until it hangs up. With [fit] we can type, and it takes that size. */
    suspend fun follow(mac: Mac, session: Session, via: String?, fit: Fit?) = coroutineScope {
        this@Screen.fit = fit
        // Typed into an earlier connection: the user saw it go nowhere.
        while (out.tryReceive().isSuccess) { }
        mac.socket(session.socket, via).use { s ->
            s.write(Den.attach(fit?.cols ?: 80, fit?.rows ?: 24, typing = fit != null))
            val writing = launch { for (frame in out) s.write(frame) }
            // Conflated: at most one draw per screen frame, however fast the output comes.
            val drawing = launch {
                for (x in changed) {
                    withFrameNanos { }
                    vt?.draw()
                    atBottom = vt?.atBottom ?: true
                    drawn++
                }
            }
            try {
                // The snapshot only makes sense at the right size, which comes after it.
                val held = mutableListOf<Den.Frame>()
                var sized = false
                channelFlow {
                    val frames = Den.Reader { s.stdout.receiveCatching().getOrNull() }
                    while (true) send(frames.next() ?: break)
                }.flowOn(Dispatchers.Default).collect { f ->
                    when (f.type) {
                        Den.SNAPSHOT, Den.OUTPUT -> if (sized) show(f) else held += f
                        Den.EVENT -> {
                            val e = JSONObject(String(f.payload))
                            tellsSize = e.has("cols")
                            when {
                                tellsSize -> layout(e.getInt("cols"), e.getInt("rows"))
                                sized -> {}
                                fit != null -> layout(fit.cols, fit.rows)
                                else -> mac.size(session.pid, via).let { (cols, rows) -> layout(cols, rows) }
                            }
                            sized = true
                            held.forEach(::show)
                            held.clear()
                            attached = true
                        }
                    }
                    changed.trySend(Unit)
                }
            } finally {
                attached = false
                writing.cancel()
                drawing.cancel()
                // Gives the size back to the Mac at once.
                withContext(NonCancellable) {
                    withTimeoutOrNull(500) { runCatching { s.write(Den.frame(Den.DETACH)) } }
                }
            }
        }
    }

    private fun show(f: Den.Frame) {
        val vt = vt ?: return
        if (f.payload.size < Den.OFFSET_LEN) throw IOException("den sent a short frame")
        if (f.type == Den.SNAPSHOT) vt.reset()
        vt.write(f.payload, Den.OFFSET_LEN)
    }

    private fun layout(cols: Int, rows: Int) {
        if (cols !in 1..1000 || rows !in 1..1000) throw IOException("The terminal is $cols×$rows")
        // Android refuses to draw bitmaps over 100 MB, or wider than 16384 pixels.
        val most = minOf(sqrt(25e6f / (cols * rows)), 20_000f / cols).coerceAtLeast(2f)
        val textSize = minOf(fit?.textSize ?: READING_TEXT, most)
        vt?.layout(cols, rows, textSize) ?: run { vt = Vt(cols, rows, textSize, colors) }
    }

    /** The phone's own size changed while typing. */
    fun resize(fit: Fit) {
        if (!attached || fit == this.fit) return
        this.fit = fit
        out.trySend(Den.frame(Den.RESIZE, Den.size(fit.cols, fit.rows)))
        if (!tellsSize) {
            layout(fit.cols, fit.rows)
            changed.trySend(Unit)
        }
    }

    fun send(bytes: ByteArray) {
        if (!attached || bytes.isEmpty()) return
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

    override fun close() {
        vt?.close()
        vt = null
    }

    private companion object {
        /** Sharp enough to zoom into. */
        const val READING_TEXT = 26f
    }
}

/**
 * A terminal tab. It starts out reading: the terminal keeps the size it has on the Mac. Typing
 * makes it fit the phone. It is connected only while [active], which means on screen.
 */
@Composable
fun TerminalTab(model: Model, on: Model.Link.On?, world: World, tab: Tab, active: Boolean, openUrl: (String) -> Unit) {
    val session = world.session(tab)
    val via = world.ssh(tab.ns)
    // The settings are on another screen, so the theme can't change while this one is there.
    val screen = remember { Screen(model.theme.terminal) }
    DisposableEffect(screen) { onDispose { screen.close() } }
    var typing by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf("Opening…") }
    var room by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val textSize = with(density) { model.font.sp.toPx() }
    val fit = remember(room, textSize) {
        val (w, h) = Vt.cell(textSize)
        Fit((room.width / w).coerceIn(10, 500), (room.height / h).coerceIn(4, 300), textSize)
    }
    val latestFit by rememberUpdatedState(fit)

    LaunchedEffect(on, session?.socket, session?.running, typing, active, room == IntSize.Zero) {
        if (!active || on == null || room == IntSize.Zero) return@LaunchedEffect
        if (session?.running != true) {
            note = if (session == null) "This terminal is gone" else "This terminal is not running (${session.phase})"
            return@LaunchedEffect
        }
        note = "Opening…"
        // The keyboard slides in when typing starts. Wait for it, rather than resize twice.
        if (typing) delay(300)
        while (true) {
            try {
                screen.follow(on.mac, session, via, if (typing) latestFit else null)
                note = "The terminal hung up. Trying again…"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "terminal", e)
                note = e.message ?: e.toString()
            }
            delay(2_000)
        }
    }
    LaunchedEffect(fit, typing, screen.attached) {
        delay(150)
        if (typing) screen.resize(fit)
    }

    val keys = remember(screen) { Keys(screen::send) { screen.vt } }
    BackHandler(typing) { typing = false }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { room = it }) {
            if (typing) AndroidView({ KeyView(it, keys).also { v -> keys.view = v } }, Modifier.size(1.dp))
            Picture(model, screen, typing, textSize, openUrl) { if (typing) keys.view?.show() }
            if (!screen.attached) Text(note, Modifier.align(Alignment.Center).padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            if (!screen.atBottom) FilledTonalButton(screen::toBottom, Modifier.align(Alignment.BottomEnd).padding(8.dp)) { Text("↓ Newest") }
        }
        if (typing) TypingBar(keys, screen.attached) { typing = false }
        else if (session?.running == true) Button({ typing = true }, Modifier.align(Alignment.CenterHorizontally).padding(4.dp)) { Text("Type here") }
    }
}

@Composable
private fun Picture(model: Model, screen: Screen, typing: Boolean, textSize: Float, openUrl: (String) -> Unit, onTap: () -> Unit) {
    val vt = screen.vt ?: return
    var size by remember { mutableStateOf(Size.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    // Starts at the bottom, where the newest lines are; [place] keeps it inside.
    var pan by remember { mutableStateOf(Offset(0f, Float.NEGATIVE_INFINITY)) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var spoken by remember { mutableStateOf("") }
    var copying by remember { mutableStateOf<String?>(null) }
    val scale: () -> Float = {
        val whole = size.width / vt.bitmap.width
        if (typing) minOf(textSize / vt.textSize, whole) else whole * zoom
    }
    val place: (Offset) -> Offset = { p ->
        val s = scale()
        Offset(
            p.x.coerceIn(minOf(0f, size.width - vt.bitmap.width * s), 0f),
            p.y.coerceIn(minOf(0f, size.height - vt.bitmap.height * s), 0f),
        )
    }
    val corner: () -> Offset = { place(if (typing) Offset(0f, Float.NEGATIVE_INFINITY) else pan) }
    val cellAt: (Offset) -> Pair<Int, Int> = { at ->
        val p = (at - corner()) / scale()
        (p.x / vt.cellW).toInt() to (p.y / vt.cellH).toInt()
    }
    var rest by remember { mutableFloatStateOf(0f) }
    // Down the picture first and then into the scrollback; the other way round on the way back.
    val drag: (Float) -> Unit = { dy ->
        val old = corner()
        val new = if (typing || dy < 0 && !screen.atBottom) old else place(old + Offset(0f, dy))
        pan = new
        rest += dy - (new.y - old.y)
        val line = vt.cellH * scale()
        val lines = (rest / line).toInt()
        if (lines != 0) {
            rest -= lines * line
            val (x, y) = cellAt(finger)
            screen.scroll(-lines, x.coerceIn(0, vt.cols - 1), y.coerceIn(0, vt.rows - 1))
        }
    }
    val speak = LocalContext.current.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
    if (speak) LaunchedEffect(vt) {
        while (true) {
            spoken = vt.text()
            delay(2_000)
        }
    }
    copying?.let { CopyDialog(it) { copying = null } }
    Canvas(
        Modifier.fillMaxSize().clipToBounds()
            .onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }
            .semantics {
                contentDescription = "Terminal. $spoken"
                onLongClick("Select text") { copying = vt.copy(); true }
            }
            .pointerInput(vt, typing, textSize) {
                detectTapGestures(onLongPress = { copying = vt.copy() }, onPress = { finger = it }) { at ->
                    val (x, y) = cellAt(at)
                    vt.link(x, y)?.let(openUrl) ?: onTap()
                }
            }
            .scrollable(rememberScrollableState { drag(it); it }, Orientation.Vertical)
            .transformable(
                rememberTransformableState { center, z, move, _ ->
                    if (typing) model.zoomFont(z)
                    else {
                        val from = corner()
                        val old = zoom
                        zoom = (zoom * z).coerceIn(1f, 8f)
                        pan = place(center - (center - from) * (zoom / old) + Offset(move.x, 0f))
                        if (move.y != 0f) drag(move.y)
                    }
                },
                canPan = { !typing && zoom > 1f },
            ),
    ) {
        screen.drawn // The bitmap changes in place; reading this redraws it.
        val s = scale()
        val at = corner()
        withTransform({ translate(at.x, at.y); scale(s, s, Offset.Zero) }) {
            drawImage(vt.bitmap.asImageBitmap())
            if (vt.cursor >= 0) drawRect(
                Color(vt.cursorColor).copy(alpha = 0.5f),
                Offset((vt.cursor % vt.cols * vt.cellW).toFloat(), (vt.cursor / vt.cols * vt.cellH).toFloat()),
                Size(vt.cellW.toFloat(), vt.cellH.toFloat()),
            )
        }
    }
}

/** The terminal's text, held still, for Android's own way to select and copy. */
@Composable
private fun CopyDialog(text: String, onDone: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDone,
        confirmButton = {
            TextButton({
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("terminal", text))
                onDone()
            }, enabled = text.isNotEmpty()) { Text("Copy all") }
        },
        dismissButton = { TextButton(onDone) { Text("Close") } },
        text = {
            SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
                Text(text.ifEmpty { "Nothing on the screen" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}

private val TIGHT = PaddingValues(horizontal = 12.dp)

/** The keys a phone lacks, and a box to write a longer message in before sending it. */
@Composable
private fun TypingBar(keys: Keys, enabled: Boolean, onDone: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp)) {
        val key: @Composable (String, String, () -> Unit) -> Unit = { label, spoken, onClick ->
            FilledTonalButton(onClick, Modifier.semantics { contentDescription = spoken }, enabled, contentPadding = TIGHT) { Text(label) }
        }
        TextButton(onDone) { Text("Done") }
        key("Esc", "Escape") { keys.press(Vt.Key.ESCAPE) }
        key("Tab", "Tab") { keys.press(Vt.Key.TAB) }
        key("⇧Tab", "Shift Tab") { keys.press(Vt.Key.TAB, Vt.Key.SHIFT) }
        for ((label, mod) in listOf("Ctrl" to Vt.Key.CTRL, "Alt" to Vt.Key.ALT)) {
            // Holds for the next key.
            val held = keys.held and mod != 0
            val toggle = { keys.held = keys.held xor mod }
            if (held) Button(toggle, Modifier.semantics { selected = true }, enabled, contentPadding = TIGHT) { Text(label) }
            else FilledTonalButton(toggle, Modifier.semantics { selected = false }, enabled, contentPadding = TIGHT) { Text(label) }
        }
        key("↑", "Up") { keys.press(Vt.Key.UP) }
        key("↓", "Down") { keys.press(Vt.Key.DOWN) }
        key("←", "Left") { keys.press(Vt.Key.LEFT) }
        key("→", "Right") { keys.press(Vt.Key.RIGHT) }
        key("⏎", "Enter") { keys.press(Vt.Key.ENTER) }
        key("^C", "Control C") { keys.press(Vt.Key.of('c'), Vt.Key.CTRL, 'c'.code) }
        key("Paste", "Paste") {
            context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.let { keys.paste(it.toString()) }
        }
        key("PgUp", "Page up") { keys.press(Vt.Key.PAGE_UP) }
        key("PgDn", "Page down") { keys.press(Vt.Key.PAGE_DOWN) }
        key("Home", "Home") { keys.press(Vt.Key.HOME) }
        key("End", "End") { keys.press(Vt.Key.END) }
    }
    Row(Modifier.padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Write a message, or tap the terminal to type into it") }, maxLines = 6)
        Button({
            if (text.isNotEmpty()) keys.paste(text)
            keys.press(Vt.Key.ENTER)
            text = ""
        }, enabled = enabled) { Text("Send") }
    }
}

/** Turns keys and text into what the program expects. */
private class Keys(private val send: (ByteArray) -> Unit, private val vt: () -> Vt?) {
    var view: KeyView? = null

    /** Ctrl and Alt from the key row, for the next key. */
    var held by mutableIntStateOf(0)

    fun press(key: Int, mods: Int = 0, char: Int = 0) {
        val all = mods or held
        held = 0
        val bytes = vt()?.key(key, all, char) ?: return
        send(when {
            bytes.isNotEmpty() || char == 0 -> bytes
            all and Vt.Key.ALT != 0 -> byteArrayOf(27) + String(Character.toChars(char)).toByteArray()
            else -> String(Character.toChars(char)).toByteArray()
        })
    }

    fun type(text: String) {
        if (text == "\n") return press(Vt.Key.ENTER)
        if (held != 0 && text.length == 1) return press(Vt.Key.of(text[0].lowercaseChar()), char = text[0].lowercaseChar().code)
        send(text.replace('\n', '\r').toByteArray())
    }

    fun paste(text: String) {
        send(vt()?.paste(text) ?: return)
    }

    /** A key of a real keyboard, or one the on-screen keyboard sends as a key. */
    fun down(event: KeyEvent): Boolean {
        val mods = (if (event.isShiftPressed) Vt.Key.SHIFT else 0) or (if (event.isCtrlPressed) Vt.Key.CTRL else 0) or (if (event.isAltPressed) Vt.Key.ALT else 0)
        NAMED[event.keyCode]?.let {
            press(it, mods)
            return true
        }
        val char = event.getUnicodeChar(event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_MASK).inv())
        if (char == 0 || char and android.view.KeyCharacterMap.COMBINING_ACCENT != 0) return false
        if (mods and (Vt.Key.CTRL or Vt.Key.ALT) == 0) type(String(Character.toChars(char)))
        else press(Vt.Key.of(char.toChar().lowercaseChar()), mods, char.toChar().lowercaseChar().code)
        return true
    }

    private companion object {
        val NAMED = mapOf(
            KeyEvent.KEYCODE_ENTER to Vt.Key.ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER to Vt.Key.ENTER,
            KeyEvent.KEYCODE_DEL to Vt.Key.BACKSPACE, KeyEvent.KEYCODE_FORWARD_DEL to Vt.Key.DELETE,
            KeyEvent.KEYCODE_TAB to Vt.Key.TAB, KeyEvent.KEYCODE_ESCAPE to Vt.Key.ESCAPE,
            KeyEvent.KEYCODE_DPAD_UP to Vt.Key.UP, KeyEvent.KEYCODE_DPAD_DOWN to Vt.Key.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to Vt.Key.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to Vt.Key.RIGHT,
            KeyEvent.KEYCODE_PAGE_UP to Vt.Key.PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN to Vt.Key.PAGE_DOWN,
            KeyEvent.KEYCODE_MOVE_HOME to Vt.Key.HOME, KeyEvent.KEYCODE_MOVE_END to Vt.Key.END,
        )
    }
}

/** Takes what is typed straight into the terminal. It asks the keyboard not to correct anything. */
private class KeyView(context: Context, private val keys: Keys) : View(context) {
    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
    }

    override fun onCheckIsTextEditor() = true
    override fun onCreateInputConnection(info: EditorInfo) = object : BaseInputConnection(this, false) {
        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            keys.type(text.toString())
            return true
        }

        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            repeat(before) { keys.press(Vt.Key.BACKSPACE) }
            return true
        }

        override fun performEditorAction(action: Int): Boolean {
            keys.press(Vt.Key.ENTER)
            return true
        }
    }.also {
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent) = keys.down(event) || super.onKeyDown(keyCode, event)
}
