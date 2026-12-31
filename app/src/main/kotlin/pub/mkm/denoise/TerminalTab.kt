package pub.mkm.denoise

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.transformable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.IOException
import java.lang.ref.Reference
import kotlin.math.ceil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A terminal tab, in one of two modes. The user watches: the terminal keeps the size it has on the
 * Mac, and gets nothing from the phone. Or the user interacts, and it fits the phone, until someone
 * uses it on the Mac again; see [Screen.taken].
 * [active] means that the user is looking at it; see [Terminals] for what happens to the others.
 * [sizing] means that the user is choosing the size of the letters, or their font.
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
    val ours = interactive && !screen.taken
    var composing by rememberSaveable { mutableStateOf(false) }
    val message = rememberTextFieldState()
    var room by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val textSize = with(density) { model.font.sp.toPx() }
    val fit = remember(room, textSize, model.face) {
        val (w, h) = Vt.cell(textSize, model.face)
        Fit((room.width / w).coerceIn(10, 500), (room.height / h).coerceIn(4, 300), textSize)
    }
    val latestFit by rememberUpdatedState(fit)

    /**
     * Someone who comes back finds the keyboard as it was, but it takes a moment to open again.
     * Until then, the terminal has more room than it had. Waits for that to pass, so that the
     * program doesn't draw everything twice.
     */
    suspend fun settle() {
        val last = screen.last ?: return
        withTimeoutOrNull(1_500) { snapshotFlow { latestFit }.first { it == last } }
    }

    LaunchedEffect(on, session?.socket, session?.running, interactive, ours, active, room == IntSize.Zero) {
        if (!active) return@LaunchedEffect screen.leave()
        model.terminals.use(connection.id, tab.id, interactive)
        if (on != null && room != IntSize.Zero && session?.running == true) {
            screen.open(Screen.Wish(on.mac, session.socket, session.pid, via, ours)) {
                settle()
                latestFit
            }
        }
    }
    // The keyboard closes as soon as the user leaves, so what fits then doesn't count.
    val here = active && LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(ours, here, composing, sizing, screen.attached) {
        if (!ours || !here) return@LaunchedEffect
        if (!sizing) settle()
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

    val reader = model.reader
    val keys = remember(screen) { Keys(screen::send, screen::send, reader) { screen.vt } }
    DisposableEffect(keys) { onDispose { reader.stop(keys) } }
    // Not after the user leaves, and not into the microphone.
    LaunchedEffect(keys, here, keys.reading, model.dictation.listening) { if (!here || model.dictation.listening) reader.stop(keys) }
    LaunchedEffect(reader.problem) {
        delay(6_000)
        reader.problem = ""
    }
    val resolver = LocalContext.current.contentResolver
    val send = { uri: Uri? -> if (uri != null) keys.send { Attachment.read(uri, resolver) } }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), send)
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), send)
    keys.pickFile = { pickFile.launch(arrayOf("*/*")) }
    keys.pickImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    LaunchedEffect(screen.sendProblem) {
        delay(6_000)
        screen.sendProblem = ""
    }
    val messageFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalView.current
    val ime = WindowInsets.ime
    val keyboardOpen by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    val focus = LocalFocusManager.current
    // Android opens the keyboard again when the user comes back, also when they had closed it, as
    // long as something has the focus that it types into. So that has it only while they are here.
    var typing by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(here) {
        if (here) {
            if (focused) {
                delay(300)
                // For a real keyboard.
                keys.view?.requestFocus()
                focused = false
            }
            snapshotFlow { keyboardOpen }.collectLatest {
                // It also closes while the user leaves.
                delay(500)
                typing = it
            }
        } else if (active && !typing) {
            focused = keys.view?.isFocused == true
            keys.view?.clearFocus()
            focus.clearFocus()
        }
    }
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
    // The keys in the bar, as many as fit, and the panel with the others. While the user chooses
    // keys for the bar, [place] is the one that the next key goes to.
    val barWidth = with(density) { room.width.toDp() + 4.dp }
    // Grows with the letters that Android is set to.
    val keyWidth = with(density) { 14.sp.toDp() * 3.5f }
    val bar = model.keys.take(places(barWidth, keyWidth))
    var more by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<Int?>(null) }
    val closePanel = {
        more = false
        place = null
    }
    var overlayHeight by remember { mutableIntStateOf(0) }
    BackHandler(interactive && (composing || more)) {
        when {
            place != null -> place = null
            more -> more = false
            else -> composing = false
        }
    }
    // Goes up when the user taps a terminal that is only being watched.
    var tapped by remember { mutableIntStateOf(0) }
    LaunchedEffect(tapped) {
        delay(3_000)
        tapped = 0
    }
    Column(Modifier.fillMaxSize()) {
        // The padding comes before the size is taken, so that [fit] counts only the cells inside it.
        Box(Modifier.weight(1f).fillMaxWidth().padding(2.dp).onSizeChanged { room = it }.then(if (keys.reading) Modifier.keepScreenOn() else Modifier)) {
            // Always there: Compose crashes when it is taken away while it has the keyboard.
            AndroidView({ KeyView(it, keys, model.numberRow).also { v -> keys.view = v } }, Modifier.size(1.dp))
            Picture(model, screen, ours, sizing, { if (interactive) overlayHeight else 0 }, textSize, openUrl) { if (interactive) screen.takeBack() else tapped++ }
            // Over an old picture, says only what is wrong: the new one is on its way.
            val note = when {
                session == null -> "This terminal is gone"
                !session.running -> "This terminal is not running (${session.phase})"
                interactive && screen.taken -> "This terminal is in use on another screen. Tap it to get it back."
                screen.sending -> "Sending the file…"
                screen.sendProblem.isNotEmpty() -> screen.sendProblem
                reader.problem.isNotEmpty() -> reader.problem
                screen.attached -> if (tapped > 0 && !interactive) "You are only watching. Tap the eye below to interact." else ""
                else -> screen.problem.ifEmpty { if (screen.vt == null) "Opening…" else "" }
            }
            if (note.isNotEmpty()) Text(
                note, Modifier.align(if (screen.vt == null) Alignment.Center else Alignment.TopCenter).background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            // Over the terminal, not under it: the terminal keeps its size when these come and go.
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.End) {
                if (!screen.atBottom) FilledTonalButton(screen::toBottom, Modifier.padding(8.dp)) { Text("↓ Newest") }
                Column(Modifier.onSizeChanged { overlayHeight = it.height }) {
                    if (interactive && more) KeyPanel(
                        keys, bar, columns(barWidth, keyWidth), screen.attached, place, Modifier.padding(bottom = 2.dp),
                        onChoosing = { place = if (it) 0 else null },
                        onKey = { key ->
                            // On to the next place, so that you can fill the bar in one go.
                            place?.let {
                                model.placeKey(key, it)
                                place = (it + 1) % bar.size
                            }
                        },
                    )
                    if (interactive && composing) MessageBox(message, keys, model.dictation, here, messageFocus, screen.attached && !screen.sending) {
                        if (message.text.isNotEmpty()) keys.paste(message.text.toString())
                        keys.press(Vt.Key.ENTER)
                        message.clearText()
                    }
                }
            }
        }
        if (session?.running == true) InputBar(
            keys, bar, interactive, screen.attached, more, place, composing, keyboardOpen,
            onMode = {
                if (!it) {
                    window.closeKeyboard()
                    keys.view?.clearFocus()
                    screen.takeBack()
                    composing = false
                    closePanel()
                }
                model.interact(connection.id, tab.id, it)
            },
            onPlace = { place = it },
            onMore = { if (more) closePanel() else more = true },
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
    // The cursor's blinking. It stays on while the program draws, and where nobody types.
    var lit by remember { mutableStateOf(true) }
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(vt, interactive) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { screen.drawn }.collectLatest {
                lit = true
                while (interactive && vt.cursor >= 0 && vt.cursorBlinks) {
                    delay(600)
                    lit = !lit
                }
            }
        }
    }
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
            if (vt.cursor >= 0 && lit) drawCursor(vt, interactive, ceil(0.5.dp.toPx()) / s)
        }
    }
}

/** Draws the cursor as Ghostty does, with lines of [thin]: in the program's shape, or as an empty box when what you type doesn't go there. */
private fun DrawScope.drawCursor(vt: Vt, typing: Boolean, thin: Float) {
    val color = Color(vt.cursorColor)
    val at = Offset((vt.cursor % vt.cols * vt.cellW).toFloat(), (vt.cursor / vt.cols * vt.cellH).toFloat())
    val size = Size((vt.cursorCells * vt.cellW).toFloat(), vt.cellH.toFloat())
    val block = vt.block
    when {
        typing && vt.cursorShape == Vt.Cursor.BLOCK && block != null -> drawImage(block.asImageBitmap(), at)
        // Between two characters.
        typing && vt.cursorShape == Vt.Cursor.BAR -> drawRect(color, at - Offset(thin / 2, 0f), Size(thin, size.height))
        typing && vt.cursorShape == Vt.Cursor.UNDERLINE -> drawRect(color, at + Offset(0f, vt.cursorLine.toFloat()), Size(size.width, thin))
        else -> drawRect(color, at + Offset(thin / 2, thin / 2), Size(size.width - thin, size.height - thin), style = Stroke(thin))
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
 * Where you write or dictate a longer message, with the keyboard's corrections, before it goes to
 * the terminal. Images and files don't wait for the message: they go to the terminal at once.
 * The microphone goes off when the user is no longer [here], or closes the box.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBox(message: TextFieldState, keys: Keys, dictation: Dictation, here: Boolean, focus: FocusRequester, enabled: Boolean, onSend: () -> Unit) {
    val busy = dictation.into === message
    val listening = busy && dictation.listening
    // The user tapped send while dictating, so the message goes as soon as all the text is there.
    var sending by remember(message) { mutableStateOf(false) }
    LaunchedEffect(busy, sending) {
        if (busy || !sending) return@LaunchedEffect
        sending = false
        // Otherwise it stays in the box: words may be missing, or the terminal is gone.
        if (enabled && dictation.problem.isEmpty()) onSend()
    }
    // Not on coming back: Android's question about the microphone may have been in front.
    DisposableEffect(here) { onDispose { if (here) dictation.stop(message) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) dictation.listen(message) else dictation.problem = "Android doesn't let denoise use the microphone. You can change that in Android's settings."
    }
    val context = LocalContext.current
    var attaching by rememberSaveable { mutableStateOf(false) }
    // From the field's own "Paste", or from the keyboard. What is left is text, which the field takes itself.
    val images = remember(keys, context) {
        ReceiveContentListener { content ->
            content.consume { item ->
                Attachment.isImage(item, context.contentResolver).also {
                    if (it) keys.send {
                        // Android lets us read an image from the keyboard as long as [content] is around.
                        try { Attachment.read(item.uri, context.contentResolver) } finally { Reference.reachabilityFence(content) }
                    }
                }
            }
        }
    }
    val silent by remember(dictation) { derivedStateOf { dictation.levels.size == Dictation.LEVELS && dictation.levels.all { it == 0f } } }
    val status = when {
        listening && dictation.guess == null -> "Listening… The text comes in a moment."
        listening && silent -> "Listening… but it is silent."
        listening -> "Listening…"
        busy && sending -> "Writing it down, then sending…"
        busy -> "Writing it down…"
        else -> dictation.problem
    }
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), colors.surfaceContainerHighest, border = BorderStroke(1.dp, colors.outline)) {
        Column(if (listening) Modifier.keepScreenOn() else Modifier) {
            if (status.isNotEmpty()) Text(
                status, Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            )
            if (listening) Canvas(Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 12.dp, vertical = 4.dp)) {
                // The newest is at the right. Silence is a row of dots.
                val step = size.width / Dictation.LEVELS
                val wide = step * 0.6f
                val levels = dictation.levels
                levels.forEachIndexed { i, level ->
                    val x = size.width - (levels.size - i - 0.5f) * step
                    val half = (size.height - wide) * level / 2
                    drawLine(colors.primary, Offset(x, size.height / 2 - half), Offset(x, size.height / 2 + half + 0.1f), wide, StrokeCap.Round)
                }
            }
            // Not a menu: that would take the focus, and close the keyboard.
            if (attaching) Row(Modifier.padding(horizontal = 4.dp)) {
                val choices = listOf("Paste image" to { keys.pasteImage(context) }, "Image" to { keys.pickImage() }, "File" to { keys.pickFile() })
                for ((name, action) in choices) TextButton({
                    attaching = false
                    action()
                }, enabled = enabled) { Text(name, maxLines = 1) }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                IconButton({ attaching = !attaching }, Modifier.semantics { selected = attaching }) {
                    Icon(painterResource(R.drawable.attach), "Attach", tint = if (attaching) colors.primary else colors.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    BasicTextField(
                        state = message,
                        modifier = Modifier.fillMaxWidth().contentReceiver(images).padding(top = 12.dp, end = 12.dp, bottom = 12.dp).focusRequester(focus),
                        inputTransformation = { dictation.edited(message, originalText.toString(), asCharSequence().toString()) },
                        textStyle = style.copy(color = colors.onSurface),
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
                        cursorBrush = SolidColor(colors.primary),
                        decorator = { field ->
                            Box {
                                if (message.text.isEmpty()) Text("Message", color = colors.onSurfaceVariant, maxLines = 1, style = style)
                                field()
                            }
                        },
                    )
                    val guess = dictation.guess
                    if (busy && !guess.isNullOrEmpty()) Text(
                        guess, Modifier.padding(end = 12.dp, bottom = 12.dp),
                        colors.onSurfaceVariant, fontStyle = FontStyle.Italic, style = style,
                    )
                }
                if (dictation.pack.state == Pack.State.Ready) IconButton({
                    when {
                        listening -> dictation.stop(message)
                        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> dictation.listen(message)
                        else -> ask.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }, enabled = listening || dictation.into == null) {
                    if (busy && !listening) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(painterResource(if (listening) R.drawable.stop else R.drawable.mic), if (listening) "Stop dictating" else "Dictate")
                }
                IconButton({
                    if (busy) {
                        sending = true
                        dictation.stop(message)
                    } else onSend()
                }, enabled = enabled && !sending) { Icon(painterResource(R.drawable.send), "Send") }
            }
        }
    }
}

/** Turns keys and text into what the program expects. */
class Keys(private val send: (ByteArray) -> Unit, private val sendFile: (() -> Attachment) -> Unit, private val reader: Reader, private val vt: () -> Vt?) {
    var view: KeyView? = null

    /** Lets the user choose an image to send, or any file. */
    var pickImage: () -> Unit = {}
    var pickFile: () -> Unit = {}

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

    /** Whether denoise reads this terminal aloud. */
    val reading get() = reader.source === this

    /** Reads aloud what is on the screen, or stops that. */
    fun readAloud() {
        if (reading) reader.stop(this) else vt()?.let { reader.read(this, it.copy()) }
    }

    /** Sends the file that [read] gets. It is called on another thread. */
    fun send(read: () -> Attachment) = sendFile(read)

    /** Sends the image on the clipboard, or says that there is none. */
    fun pasteImage(context: Context) {
        val uri = Attachment.copied(context)
        send { Attachment.read(uri ?: throw IOException("There is no image on the clipboard."), context.contentResolver) }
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

/**
 * What to do to turn [old], which is in the terminal already, into [new]: how many characters to take
 * away at the end, and what to type then.
 */
fun retype(old: String, new: String): Pair<Int, String> {
    var same = old.commonPrefixWith(new).length
    // Not in the middle of a character that takes two chars, such as an emoji.
    if (same > 0 && old[same - 1].isHighSurrogate()) same--
    return old.codePointCount(same, old.length) to new.substring(same)
}

/**
 * Takes what is typed straight into the terminal. It asks the keyboard not to correct anything.
 * [numberRow] says that the field is a visible password, for which keyboards such as Gboard add a row of numbers.
 */
class KeyView(context: Context, private val keys: Keys, private val numberRow: Boolean) : View(context) {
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
        /** The word that the keyboard is still working on. The terminal has it already. */
        private var word = ""

        private fun change(text: String) {
            val (back, rest) = retype(word, text)
            repeat(back) { keys.press(Vt.Key.BACKSPACE) }
            if (rest.isNotEmpty()) keys.type(rest)
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            change(text.toString())
            word = text.toString()
            return true
        }

        override fun finishComposingText(): Boolean {
            word = ""
            return true
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            change(text.toString())
            word = ""
            return true
        }

        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            repeat(before) { keys.press(Vt.Key.BACKSPACE) }
            return true
        }

        override fun deleteSurroundingTextInCodePoints(before: Int, after: Int) = deleteSurroundingText(before, after)

        /** An image from the keyboard, such as a screenshot in Gboard's clipboard. */
        override fun commitContent(content: InputContentInfo, flags: Int, opts: Bundle?): Boolean {
            if (flags and InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0) content.requestPermission()
            keys.send {
                try {
                    Attachment.read(content.contentUri, context.contentResolver)
                } finally {
                    content.releasePermission()
                }
            }
            return true
        }

        override fun performEditorAction(action: Int): Boolean {
            keys.press(Vt.Key.ENTER)
            return true
        }
    }.also {
        // Not TYPE_NULL without the row: Gboard takes that for a visible password too, and shows the row.
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            if (numberRow) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_NORMAL
        info.contentMimeTypes = arrayOf("image/*")
        // Keyboards learn words from plain text, and people type passwords in terminals.
        info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent) = keys.down(event) || super.onKeyDown(keyCode, event)
}
