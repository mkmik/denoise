package pub.mkm.denoise

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import kotlinx.coroutines.delay

/**
 * A terminal tab. It starts out reading: the terminal keeps the size it has on the Mac. Typing
 * makes it fit the phone. [active] means that the user is looking at it; see [Terminals] for what
 * happens to the others.
 */
@Composable
fun TerminalTab(model: Model, connection: Connection, on: Link.On?, world: World, tab: Tab, active: Boolean, openUrl: (String) -> Unit) {
    val session = world.session(tab)
    val via = world.ssh(tab.ns)
    val screen = remember(tab.id) { model.terminals.get(connection.id, tab.id) }
    DisposableEffect(screen) {
        screen.show(true)
        onDispose {
            screen.leave()
            screen.show(false)
        }
    }
    LaunchedEffect(screen) { screen.paint() }
    var typing by rememberSaveable { mutableStateOf(false) }
    var room by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val textSize = with(density) { model.font.sp.toPx() }
    val fit = remember(room, textSize) {
        val (w, h) = Vt.cell(textSize)
        Fit((room.width / w).coerceIn(10, 500), (room.height / h).coerceIn(4, 300), textSize)
    }
    val latestFit by rememberUpdatedState(fit)

    LaunchedEffect(on, session?.socket, session?.running, typing, active, room == IntSize.Zero) {
        if (!active) return@LaunchedEffect screen.leave()
        // Now it is the last one used.
        model.terminals.get(connection.id, tab.id)
        if (on != null && room != IntSize.Zero && session?.running == true) {
            screen.open(Screen.Wish(on.mac, session.socket, session.pid, via, typing)) { latestFit }
        }
    }
    LaunchedEffect(fit, typing, screen.attached) {
        delay(150)
        if (typing) screen.resize(fit)
    }

    val keys = remember(screen) { Keys(screen::send) { screen.vt } }
    BackHandler(typing) { typing = false }
    Column(Modifier.fillMaxSize()) {
        // The padding comes before the size is taken, so that [fit] counts only the cells inside it.
        Box(Modifier.weight(1f).fillMaxWidth().padding(2.dp).onSizeChanged { room = it }) {
            if (typing) AndroidView({ KeyView(it, keys).also { v -> keys.view = v } }, Modifier.size(1.dp))
            Picture(model, screen, typing, textSize, openUrl) { if (typing) keys.view?.show() }
            // Over an old picture, says only what is wrong: the new one is on its way.
            val note = when {
                session == null -> "This terminal is gone"
                !session.running -> "This terminal is not running (${session.phase})"
                screen.attached -> ""
                else -> screen.problem.ifEmpty { if (screen.vt == null) "Opening…" else "" }
            }
            if (note.isNotEmpty()) Text(
                note, Modifier.align(if (screen.vt == null) Alignment.Center else Alignment.TopCenter).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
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
