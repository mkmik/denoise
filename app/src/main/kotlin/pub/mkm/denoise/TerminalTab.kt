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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * A terminal tab, in one of two modes. The user watches: the terminal keeps the size it has on the
 * Mac, and gets nothing from the phone. Or the user interacts, and it fits the phone. [active] means that the user is looking at it; see [Terminals] for what
 * happens to the others. [sizing] means that the user is choosing the size
 * of the letters, or their font.
 */
@Composable
fun TerminalTab(model: Model, connection: Connection, on: Link.On?, world: World, tab: Tab, active: Boolean, sizing: Boolean, openUrl: (String) -> Unit) {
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
    val interactive = model.interacts(connection.id, tab.id)
    var composing by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var room by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val textSize = with(density) { model.font.sp.toPx() }
    val fit = remember(room, textSize, model.face) {
        val (w, h) = Vt.cell(textSize, model.face)
        Fit((room.width / w).coerceIn(10, 500), (room.height / h).coerceIn(4, 300), textSize)
    }
    val latestFit by rememberUpdatedState(fit)

    LaunchedEffect(on, session?.socket, session?.running, interactive, active, room == IntSize.Zero) {
        if (!active) return@LaunchedEffect screen.leave()
        model.terminals.use(connection.id, tab.id, interactive)
        if (on != null && room != IntSize.Zero && session?.running == true) {
            screen.open(Screen.Wish(on.mac, session.socket, session.pid, via, interactive)) { latestFit }
        }
    }
    LaunchedEffect(interactive, composing, sizing, screen.attached) {
        if (!interactive) return@LaunchedEffect
        val fits = snapshotFlow { latestFit }
        // The lines wrap anew while the slider moves, but not for each step: the program has to keep up.
        if (sizing) fits.collect {
            screen.resize(it, loose = false)
            delay(80)
        }
        // Waits until the keyboard has stopped moving. The one for messages can be a bit taller or lower than the one for the terminal.
        else fits.collectLatest {
            delay(150)
            screen.resize(it, loose = composing)
        }
    }

    val keys = remember(screen) { Keys(screen::send) { screen.vt } }
    val messageFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalView.current
    val ime = WindowInsets.ime
    val keyboardOpen by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    /** What to open the keyboard for, as soon as that is on screen. */
    var wake by remember { mutableStateOf<Into?>(null) }
    LaunchedEffect(wake) {
        val into = wake ?: return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        if (into == Into.TERMINAL) keys.view?.show()
        else {
            messageFocus.requestFocus()
            keyboard?.show()
        }
        wake = null
    }
    // An open keyboard comes along from another tab, but not to a terminal that is only being watched.
    LaunchedEffect(active) {
        if (active && keyboardOpen) {
            if (interactive) wake = if (composing) Into.MESSAGE else Into.TERMINAL else window.closeKeyboard()
        }
    }
    var messageHeight by remember { mutableIntStateOf(0) }
    BackHandler(interactive && composing) { composing = false }
    // Goes up when the user taps a terminal that is only being watched.
    var tapped by remember { mutableIntStateOf(0) }
    LaunchedEffect(tapped) {
        delay(3_000)
        tapped = 0
    }
    Column(Modifier.fillMaxSize()) {
        // The padding comes before the size is taken, so that [fit] counts only the cells inside it.
        Box(Modifier.weight(1f).fillMaxWidth().padding(2.dp).onSizeChanged { room = it }) {
            // Always there: Compose crashes when it is taken away while it has the keyboard.
            AndroidView({ KeyView(it, keys).also { v -> keys.view = v } }, Modifier.size(1.dp))
            Picture(model, screen, interactive, sizing, { if (composing) messageHeight else 0 }, textSize, openUrl) { tapped++ }
            // Over an old picture, says only what is wrong: the new one is on its way.
            val note = when {
                session == null -> "This terminal is gone"
                !session.running -> "This terminal is not running (${session.phase})"
                screen.attached -> if (tapped > 0 && !interactive) "You are only watching. The arrow below lets you interact." else ""
                else -> screen.problem.ifEmpty { if (screen.vt == null) "Opening…" else "" }
            }
            if (note.isNotEmpty()) Text(
                note, Modifier.align(if (screen.vt == null) Alignment.Center else Alignment.TopCenter).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            // Over the terminal, not under it: the terminal keeps its size when the message grows.
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.End) {
                if (!screen.atBottom) FilledTonalButton(screen::toBottom, Modifier.padding(8.dp)) { Text("↓ Newest") }
                if (interactive && composing) MessageBox(message, { message = it }, messageFocus, screen.attached, Modifier.onSizeChanged { messageHeight = it.height }) {
                    if (message.isNotEmpty()) keys.paste(message)
                    keys.press(Vt.Key.ENTER)
                    message = ""
                }
            }
        }
        if (session?.running == true) InputBar(
            keys, interactive, screen.attached, composing, keyboardOpen,
            onMode = {
                if (!it) {
                    window.closeKeyboard()
                    keys.view?.clearFocus()
                    composing = false
                }
                model.interact(connection.id, tab.id, it)
            },
            onMessage = {
                if (composing) {
                    // First the keyboard goes over to the terminal. Otherwise it closes and opens again.
                    if (keyboardOpen) keys.view?.show()
                    composing = false
                } else {
                    composing = true
                    wake = Into.MESSAGE
                }
            },
            onKeyboard = { if (keyboardOpen) window.closeKeyboard() else wake = if (composing) Into.MESSAGE else Into.TERMINAL },
        )
    }
}

/** Closes the keyboard, whatever it types into. Compose's own way only does it for Compose's text fields. */
fun View.closeKeyboard() {
    windowInsetsController?.hide(android.view.WindowInsets.Type.ime())
}

/** What the keyboard types into. */
private enum class Into { TERMINAL, MESSAGE }

/**
 * Where to draw the top of a picture that is [height] high, in [room]. When it doesn't fit, it
 * moves up only as far as it takes to show everything down to [needed].
 */
internal fun top(room: Float, height: Float, needed: Float): Float = minOf(0f, room - minOf(height, needed))

/** How many lines stay in view under the cursor. Many programs have a status line there. */
private const val UNDER_CURSOR = 3

/** [covered] is how much of the bottom is behind something else. [watched] is called for a tap that goes nowhere, because the user only watches. */
@Composable
private fun Picture(
    model: Model, screen: Screen, interactive: Boolean, sizing: Boolean, covered: () -> Int, textSize: Float, openUrl: (String) -> Unit, watched: () -> Unit,
) {
    val vt = screen.vt ?: return
    var size by remember { mutableStateOf(Size.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    // Starts at the bottom, where the newest lines are; [place] keeps it inside.
    var pan by remember { mutableStateOf(Offset(0f, Float.NEGATIVE_INFINITY)) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var spoken by remember { mutableStateOf("") }
    var copying by remember { mutableStateOf<String?>(null) }
    val haptics = LocalHapticFeedback.current
    val scale: () -> Float = {
        val whole = size.width / vt.bitmap.width
        when {
            // At once. The right end may be cut off until the lines are wrapped anew.
            interactive && sizing -> textSize / vt.textSize
            interactive -> minOf(textSize / vt.textSize, whole)
            else -> whole * zoom
        }
    }
    val place: (Offset) -> Offset = { p ->
        val s = scale()
        Offset(
            p.x.coerceIn(minOf(0f, size.width - vt.bitmap.width * s), 0f),
            p.y.coerceIn(minOf(0f, size.height - vt.bitmap.height * s), 0f),
        )
    }
    val corner: () -> Offset = {
        if (interactive) {
            val line = vt.cellH * scale()
            val needed = if (vt.cursor < 0) vt.rows else vt.cursor / vt.cols + 1 + UNDER_CURSOR
            Offset(0f, top(size.height - covered(), vt.rows * line, needed * line))
        } else place(pan)
    }
    val cellAt: (Offset) -> Pair<Int, Int> = { at ->
        val p = (at - corner()) / scale()
        (p.x / vt.cellW).toInt() to (p.y / vt.cellH).toInt()
    }
    var rest by remember { mutableFloatStateOf(0f) }
    // Down the picture first and then into the scrollback; the other way round on the way back.
    val drag: (Float) -> Unit = { dy ->
        val old = corner()
        val new = if (interactive || dy < 0 && !screen.atBottom) old else place(old + Offset(0f, dy))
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
            .pointerInput(vt, interactive, sizing, textSize) {
                touches(object : Touches {
                    private var cell = 0 to 0
                    override fun down(at: Offset) {
                        finger = at
                    }

                    override fun tap(at: Offset, fingers: Int) {
                        val (x, y) = cellAt(at)
                        val url = if (fingers == 1) vt.link(x, y) else null
                        if (url != null) return openUrl(url)
                        if (!interactive) return watched()
                        if (x >= vt.cols || y >= vt.rows) return
                        val button = if (fingers == 1) Vt.Mouse.LEFT else Vt.Mouse.RIGHT
                        screen.mouse(Vt.Mouse.PRESS, button, x, y)
                        screen.mouse(Vt.Mouse.RELEASE, button, x, y)
                    }

                    override fun mayDrag() = (screen.wantsMouse == 2).also { if (it) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
                    override fun drag(action: Int, at: Offset) {
                        val now = cellAt(at).let { (x, y) -> x.coerceIn(0, vt.cols - 1) to y.coerceIn(0, vt.rows - 1) }
                        if (action == Vt.Mouse.MOVE && now == cell) return
                        cell = now
                        screen.mouse(action, Vt.Mouse.LEFT, now.first, now.second)
                    }

                    override fun hold() {
                        copying = vt.copy()
                    }
                })
            }
            .scrollable(rememberScrollableState { drag(it); it }, Orientation.Vertical)
            .transformable(
                rememberTransformableState { center, z, move, _ ->
                    if (interactive) model.chooseFont(model.font * z)
                    else {
                        val from = corner()
                        val old = zoom
                        zoom = (zoom * z).coerceIn(1f, 8f)
                        pan = place(center - (center - from) * (zoom / old) + Offset(move.x, 0f))
                        if (move.y != 0f) drag(move.y)
                    }
                },
                canPan = { !interactive && zoom > 1f },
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

/** What [touches] finds. */
private interface Touches {
    fun down(at: Offset)
    fun tap(at: Offset, fingers: Int)

    /** Asked after a while with one finger that stays in place: whether that may become a drag. */
    fun mayDrag(): Boolean

    /** The finger moves after all: a press where it was, moves, and at last a release. [action] is from [Vt.Mouse]. */
    fun drag(action: Int, at: Offset)

    /** One finger stayed in place. */
    fun hold()
}

/** Finds taps, holds, and drags after a hold. A finger that moves sooner is for scrolling, zooming or the next tab. */
private suspend fun PointerInputScope.touches(on: Touches) = awaitEachGesture {
    val down = awaitFirstDown()
    down.consume()
    on.down(down.position)
    val starts = mutableMapOf(down.id to down.position)
    val slop = viewConfiguration.touchSlop
    var moved = false
    val lifted = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val changes = awaitPointerEvent().changes
            moved = changes.any { it.isConsumed || (it.position - starts.getOrPut(it.id) { it.position }).getDistance() > slop }
            if (moved || changes.none { it.pressed }) {
                if (!moved) changes.forEach { it.consume() }
                break
            }
        }
    }
    if (!moved && lifted != null && starts.size <= 2) on.tap(down.position, starts.size)
    if (moved || lifted != null || starts.size > 1) return@awaitEachGesture
    val mayDrag = on.mayDrag()
    if (!mayDrag) on.hold()
    var last = down.position
    var dragging = false
    try {
        while (true) {
            // The first pass: scrolling and the tabs then see that it is taken.
            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
            changes.forEach { it.consume() }
            val finger = changes.find { it.id == down.id } ?: break
            if (!finger.pressed) break
            last = finger.position
            if (mayDrag && !dragging && (last - down.position).getDistance() > slop) {
                dragging = true
                on.drag(Vt.Mouse.PRESS, down.position)
            }
            if (dragging) on.drag(Vt.Mouse.MOVE, last)
        }
        if (mayDrag && !dragging) on.hold()
    } finally {
        // Also when this is cut short: the program must not think that the button is still down.
        if (dragging) on.drag(Vt.Mouse.RELEASE, last)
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

/**
 * The bar under a terminal. It is always one line and equally high, so the terminal doesn't
 * change size because of it. The keys that a phone lacks scroll; the rest stays in place.
 */
@Composable
private fun InputBar(
    keys: Keys, interactive: Boolean, enabled: Boolean, composing: Boolean, keyboardOpen: Boolean,
    onMode: (Boolean) -> Unit, onMessage: () -> Unit, onKeyboard: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        ModeSwitch(interactive, onMode)
        if (interactive) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) { KeyRow(keys, enabled) }
            BarButton(R.drawable.message, "Write a message", composing, onMessage)
            BarButton(R.drawable.keyboard, "Keyboard", keyboardOpen, onKeyboard)
        } else Text(
            "Watching, at its own size", Modifier.weight(1f).padding(horizontal = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Whether the user only watches the terminal or interacts with it. Shows both, and fills the one that counts. */
@Composable
private fun ModeSwitch(interactive: Boolean, choose: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Row(Modifier.clip(shape).border(1.dp, colors.outline, shape).selectableGroup()) {
        for ((mode, icon, spoken) in listOf(Triple(false, R.drawable.watch, "Watch"), Triple(true, R.drawable.interact, "Interact"))) {
            val chosen = mode == interactive
            Box(
                Modifier.size(44.dp, 36.dp).background(if (chosen) colors.primary else Color.Transparent).selectable(chosen, role = Role.RadioButton) { choose(mode) },
                Alignment.Center,
            ) { Icon(painterResource(icon), spoken, Modifier.size(20.dp), if (chosen) colors.onPrimary else colors.onSurfaceVariant) }
        }
    }
}

@Composable
private fun BarButton(icon: Int, spoken: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    IconButton(onClick, Modifier.semantics { selected = on }) {
        Icon(painterResource(icon), spoken, tint = if (on) colors.primary else colors.onSurfaceVariant)
    }
}

@Composable
private fun KeyRow(keys: Keys, enabled: Boolean) {
    val context = LocalContext.current
    val key: @Composable (String, String, () -> Unit) -> Unit = { label, spoken, onClick -> KeyCap(label, spoken, enabled, null, onClick) }
    // Holds for the next key.
    val modifier: @Composable (String, Int) -> Unit = { label, mod ->
        KeyCap(label, label, enabled, keys.held and mod != 0) { keys.held = keys.held xor mod }
    }
    modifier("Ctrl", Vt.Key.CTRL)
    key("Esc", "Escape") { keys.press(Vt.Key.ESCAPE) }
    key("Tab", "Tab") { keys.press(Vt.Key.TAB) }
    key("↑", "Up") { keys.press(Vt.Key.UP) }
    key("↓", "Down") { keys.press(Vt.Key.DOWN) }
    key("←", "Left") { keys.press(Vt.Key.LEFT) }
    key("→", "Right") { keys.press(Vt.Key.RIGHT) }
    key("⏎", "Enter") { keys.press(Vt.Key.ENTER) }
    key("⇧Tab", "Shift Tab") { keys.press(Vt.Key.TAB, Vt.Key.SHIFT) }
    key("^C", "Control C") { keys.press(Vt.Key.of('c'), Vt.Key.CTRL, 'c'.code) }
    modifier("Alt", Vt.Key.ALT)
    key("Paste", "Paste") {
        context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.let { keys.paste(it.toString()) }
    }
    for ((label, spoken) in listOf("/" to "Slash", "|" to "Pipe", "~" to "Tilde", "-" to "Dash")) key(label, spoken) { keys.type(label) }
    key("PgUp", "Page up") { keys.press(Vt.Key.PAGE_UP) }
    key("PgDn", "Page down") { keys.press(Vt.Key.PAGE_DOWN) }
    key("Home", "Home") { keys.press(Vt.Key.HOME) }
    key("End", "End") { keys.press(Vt.Key.END) }
}

/** One key. [held] is for keys that stay down until the next one, and null for the others. */
@Composable
private fun KeyCap(label: String, spoken: String, enabled: Boolean, held: Boolean?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = Modifier.semantics {
            contentDescription = spoken
            if (held != null) selected = held
        },
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = if (held == true) colors.primary else colors.secondaryContainer,
        contentColor = if (held == true) colors.onPrimary else colors.onSecondaryContainer,
    ) {
        Box(Modifier.height(36.dp).widthIn(min = 40.dp).padding(horizontal = 8.dp).alpha(if (enabled) 1f else 0.4f), Alignment.Center) {
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Where you write or dictate a longer message, with the keyboard's corrections, before it goes to the terminal. */
@Composable
private fun MessageBox(text: String, onText: (String) -> Unit, focus: FocusRequester, enabled: Boolean, modifier: Modifier, onSend: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(12.dp), colors.surfaceContainerHighest, border = BorderStroke(1.dp, colors.outline)) {
        Row(verticalAlignment = Alignment.Bottom) {
            BasicTextField(
                value = text,
                onValueChange = onText,
                modifier = Modifier.weight(1f).padding(12.dp).focusRequester(focus),
                textStyle = style.copy(color = colors.onSurface),
                maxLines = 6,
                cursorBrush = SolidColor(colors.primary),
                decorationBox = { field ->
                    Box {
                        if (text.isEmpty()) Text("Message", color = colors.onSurfaceVariant, maxLines = 1, style = style)
                        field()
                    }
                },
            )
            IconButton(onSend, enabled = enabled) { Icon(painterResource(R.drawable.send), "Send") }
        }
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
