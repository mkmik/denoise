package pub.mkm.denoise

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab as TabButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The panels looked at last. They stay connected, so that going back to one is instant. */
class Panels(private val scope: CoroutineScope) {
    private val panels = Recent<PanelState>(MAX, { true }, { it.disconnect() })

    /** The panel of the tab with id [tab] on the [connection] with that id: the one from before, or a new one for [surface]. */
    fun find(connection: String, tab: String, surface: String): PanelState =
        panels.list { it == "$connection $tab" }.firstOrNull() ?: PanelState(surface, scope)

    /** The user looks at it now. Only this counts, so that a swipe past a panel drops no other. */
    fun use(connection: String, tab: String, panel: PanelState) {
        panels.get("$connection $tab") { panel }
    }

    /** Disconnects one of [connection] that nobody looks at. */
    fun makeRoom(connection: String) {
        panels.list(of(connection)).firstOrNull { it.active && !it.front }?.disconnect()
    }

    /** All of them, or those of one [connection]. They keep what they show. */
    fun disconnect(connection: String? = null) = panels.list(of(connection)).forEach { it.disconnect() }
    fun clear(connection: String) = panels.clear(of(connection))

    private fun of(connection: String?): (String) -> Boolean = { connection == null || it.startsWith("$connection ") }

    private companion object {
        /** Each takes one of the sessions that sshd allows; see [Terminals]. */
        const val MAX = 2
    }
}

/** An Extension's panel. Everything runs on the main thread. */
class PanelState(private val surface: String, private val scope: CoroutineScope) {
    var panel = Panel(surface)
        private set

    /** How far the user scrolled. */
    val scroll = ScrollState(0)

    /** Why it isn't connected. */
    var note by mutableStateOf("Opening…")

    /** Whether the user is looking at it. */
    var front = false
        private set
    private var to: Triple<Mac, String, String?>? = null
    private var job: Job? = null
    val active get() = job?.isActive == true

    /** Goes up when the panel changes. */
    var version by mutableIntStateOf(0)
    var connected by mutableStateOf(false)
        private set
    private val out = Channel<JSONObject>(Channel.UNLIMITED)

    fun send(message: JSONObject) {
        if (connected) out.trySend(message)
    }

    /** The user looks at it. Connects to the Extension's socket, on the [mac] or [via] it, and stays connected. */
    fun open(mac: Mac, endpoint: String, via: String?) {
        front = true
        val new = Triple(mac, endpoint, via)
        if (active && new == to) return
        to = new
        val old = job
        job = scope.launch {
            old?.cancelAndJoin()
            while (true) {
                note = try {
                    follow(mac, endpoint, via)
                    "The Extension hung up. Trying again…"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "panel", e)
                    e.message ?: e.toString()
                }
                if (!front) break
                delay(2_000)
            }
        }
    }

    /** The user looks at something else. It stays connected. */
    fun leave() {
        front = false
    }

    fun disconnect() {
        job?.cancel()
        note = "Opening…"
    }

    private suspend fun follow(mac: Mac, endpoint: String, via: String?) = coroutineScope {
        while (out.tryReceive().isSuccess) { }
        mac.socket(endpoint, via).use { s ->
            // The old one stays on screen until the new one is described.
            val new = Panel(surface)
            s.write("${new.hello()}\n".toByteArray())
            val writing = launch { for (m in out) s.write("$m\n".toByteArray()) }
            try {
                val line = ByteArrayOutputStream()
                for (chunk in s.stdout) for (b in chunk) {
                    if (b != '\n'.code.toByte()) {
                        line.write(b.toInt())
                        if (line.size() > MAX_LINE) throw IOException("The Extension sent too long a message")
                        continue
                    }
                    val text = line.toString("UTF-8")
                    line.reset()
                    if (text.isBlank() || !new.handle(text)) continue
                    panel = new
                    connected = true
                    version++
                }
            } finally {
                connected = false
                writing.cancel()
            }
        }
    }

    private companion object {
        const val MAX_LINE = 16 shl 20
    }
}

/** A tab that an Extension draws. */
@Composable
fun PanelTab(model: Model, connection: Connection, on: Link.On?, world: World, tab: Tab, active: Boolean, open: (Space, Tab?) -> Unit, openTab: (String) -> Unit, openUrl: (String) -> Unit) {
    val context = LocalContext.current
    val endpoint = world.extensions["${tab.ns}/${tab.extension}"]?.endpoint
    val via = world.ssh(tab.ns)
    val state = remember(tab.id) { model.panels.find(connection.id, tab.id, tab.name) }
    // When the user last clicked something that the Extension does.
    var clicked by remember(tab.name) { mutableStateOf<Long?>(null) }
    val act: (Panel.Click) -> Unit = { click ->
        if (click.event != null) {
            clicked = SystemClock.elapsedRealtime()
            state.send(click.event)
        } else when (click.function) {
            "openUrl" -> openUrl(click.args.optString("url"))
            "copyText" -> context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("panel", click.args.optString("text")))
            "focusSurface" -> openTab("${tab.ns}/${click.args.optString("ref").removePrefix("surface/")}")
            else -> state.note = "denoise can't do ${click.function}"
        }
    }
    // An Extension may ask to show something once a click's work is done, such as the Space of a new
    // worktree. As in dense, only who clicked in the last minute goes there: others may look at the panel, too.
    var handled by remember(tab.name) { mutableStateOf(tab.show) }
    LaunchedEffect(world) {
        if (tab.show == handled) return@LaunchedEffect
        if (clicked?.let { SystemClock.elapsedRealtime() - it < 60_000 } == true) {
            // It may arrive after the request. Then this runs again.
            val (space, at) = world.asked(tab) ?: return@LaunchedEffect
            open(space, at)
        }
        handled = tab.show
    }
    DisposableEffect(state) { onDispose { state.leave() } }
    LaunchedEffect(on, endpoint, via, active) {
        if (!active) return@LaunchedEffect state.leave()
        model.panels.use(connection.id, tab.id, state)
        if (endpoint == null) {
            state.disconnect()
            state.note = "The Extension ${tab.extension} is not there"
        } else if (on != null) state.open(on.mac, endpoint, via)
    }
    Column(Modifier.fillMaxSize().verticalScroll(state.scroll).padding(12.dp), Arrangement.spacedBy(8.dp)) {
        if (!state.connected) Text(state.note, style = MaterialTheme.typography.bodySmall)
        state.version // Reading this draws the panel again when it changes.
        if (state.panel.ready) Column(Modifier.alpha(if (state.connected) 1f else 0.5f)) { Component(state, act, state.version, Panel.ROOT, world, tab.ns) }
    }
}

/** What an SF Symbol, which only Apple has, looks like in text. */
private val SYMBOLS = mapOf(
    "arrow.clockwise" to "↻", "checkmark" to "✓", "plus" to "+", "minus" to "−", "xmark" to "✕", "trash" to "⌫", "ellipsis" to "…",
    "arrow.up" to "↑", "arrow.down" to "↓", "arrow.left" to "←", "arrow.right" to "→", "play" to "▶", "play.fill" to "▶", "stop" to "■", "stop.fill" to "■",
)

/** A2UI's icons as characters, which every phone has. The others show their name. */
private val ICONS = mapOf(
    "accountCircle" to "👤", "add" to "+", "arrowBack" to "←", "arrowForward" to "→", "attachFile" to "📎", "calendarToday" to "📅", "call" to "📞",
    "camera" to "📷", "check" to "✓", "close" to "✕", "delete" to "🗑", "download" to "⤓", "edit" to "✎", "error" to "❗", "event" to "📅",
    "fastForward" to "⏩", "favorite" to "♥", "favoriteOff" to "♡", "folder" to "📁", "help" to "?", "home" to "🏠", "info" to "ℹ", "locationOn" to "📍",
    "lock" to "🔒", "lockOpen" to "🔓", "mail" to "✉", "menu" to "☰", "moreHoriz" to "…", "moreVert" to "⋮", "notifications" to "🔔", "notificationsOff" to "🔕",
    "pause" to "⏸", "payment" to "💳", "person" to "👤", "phone" to "📞", "photo" to "🖼", "play" to "▶", "print" to "🖨", "refresh" to "↻", "rewind" to "⏪",
    "search" to "🔍", "settings" to "⚙", "shoppingCart" to "🛒", "skipNext" to "⏭", "skipPrevious" to "⏮", "star" to "★", "starOff" to "☆", "stop" to "■",
    "upload" to "⤒", "visibility" to "👁", "volumeDown" to "🔉", "volumeMute" to "🔇", "volumeOff" to "🔇", "volumeUp" to "🔊", "warning" to "⚠",
)

@Composable
private fun Label(text: String) {
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.labelLarge)
}

/**
 * Draws one component and what is in it. [version] is only there so that Compose sees that
 * something changed. [onClick], from a Modal around it, replaces its own action.
 *
 * ponytail: pictures, sound and video are a button that opens them, because a player is a lot
 * of code that no panel needs yet. What A2UI adds later says so on screen.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Component(ui: PanelState, act: (Panel.Click) -> Unit, version: Int, part: Panel.Part, world: World, ns: String, depth: Int = 0, onClick: (() -> Unit)? = null) {
    // A component may, by mistake, contain itself.
    if (depth > 40) return
    val panel = ui.panel
    val draw: @Composable (Panel.Part) -> Unit = { key(it) { Component(ui, act, version, it, world, ns, depth + 1) } }
    val click = onClick ?: panel.click(part)?.let { { act(panel.click(part)!!) } }
    val enabled = ui.connected
    when (val kind = panel.kind(part)) {
        "Text" -> Text(
            panel.text(part, "text"),
            style = if (panel.text(part, "variant") == "caption") MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        )
        "Column", "List" -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { panel.children(part).forEach { draw(it) } }
        "Row" -> FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = if (panel.text(part, "justify") == "spaceBetween") Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) { panel.children(part).forEach { draw(it) } }
        "Card" -> Card { Column(Modifier.padding(12.dp)) { panel.child(part, "child")?.let { draw(it) } } }
        "Divider" -> HorizontalDivider()
        "Button" -> {
            val content: @Composable (Any) -> Unit = { panel.child(part, "child")?.let { draw(it) } }
            when (panel.text(part, "variant")) {
                "primary" -> Button(click ?: {}, enabled = enabled && click != null) { content(this) }
                "borderless" -> TextButton(click ?: {}, enabled = enabled && click != null) { content(this) }
                else -> OutlinedButton(click ?: {}, enabled = enabled && click != null) { content(this) }
            }
        }
        "ToolbarButton" -> {
            val help = panel.text(part, "help")
            TextButton(click ?: {}, Modifier.semantics { contentDescription = help }, enabled = enabled && click != null) {
                // Without a symbol, the first words of the help say what it does.
                Text(SYMBOLS[panel.text(part, "icon")] ?: help.substringBefore(':').take(24), color = tone(panel.text(part, "kind")), style = MaterialTheme.typography.titleMedium)
            }
        }
        "TextField" -> OutlinedTextField(
            panel.text(part, "value"), { if (panel.enter(part, "value", it)) ui.version++ },
            Modifier.fillMaxWidth(), enabled,
            label = panel.text(part, "label").ifEmpty { null }?.let { { Text(it) } },
            placeholder = { Text(panel.text(part, "placeholder")) },
            singleLine = panel.text(part, "variant") != "longText",
            visualTransformation = if (panel.text(part, "variant") == "obscured") PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = when (panel.text(part, "variant")) {
                "obscured" -> KeyboardOptions(keyboardType = KeyboardType.Password)
                "number" -> KeyboardOptions(keyboardType = KeyboardType.Decimal)
                else -> KeyboardOptions.Default
            },
        )
        "CheckBox" -> Row(
            Modifier.toggleable(panel.flag(part, "value"), enabled, Role.Checkbox) { if (panel.enter(part, "value", it)) ui.version++ }.padding(vertical = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Checkbox(panel.flag(part, "value"), null, enabled = enabled)
            Text(panel.text(part, "label"))
        }
        "ChoicePicker" -> Column {
            Label(panel.text(part, "label"))
            val picked = panel.picked(part)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, value) in panel.items(part, "options", "label", "value"))
                    FilterChip(value in picked, { if (panel.pick(part, value)) ui.version++ }, { Text(label) }, enabled = enabled)
            }
        }
        "Slider" -> Column {
            fun number(name: String) = (panel.value(part, name) as? Number)?.toFloat() ?: 0f
            val label = panel.text(part, "label")
            Label("$label ${panel.text(part, "value")}".trim())
            val min = number("min")
            // Compose counts the stops between the ends, and draws each of them.
            Slider(
                number("value"), { if (panel.enter(part, "value", it.toDouble())) ui.version++ },
                Modifier.semantics { contentDescription = label }, enabled,
                valueRange = min..maxOf(min, number("max")), steps = (number("steps").toInt() - 1).takeIf { it in 1..200 } ?: 0,
            )
        }
        "DateTimeInput" -> {
            val context = LocalContext.current
            val zone = ZoneId.systemDefault()
            val time = panel.flag(part, "enableTime")
            val date = panel.flag(part, "enableDate") || !time
            val value = panel.text(part, "value")
            val at = Panel.time(value, zone)
            val enter = { new: LocalDateTime -> if (panel.enter(part, "value", Panel.time(new, zone, date, time))) ui.version++ }
            val askTime = { day: LocalDateTime ->
                TimePickerDialog(context, { _, h, m -> enter(day.withHour(h).withMinute(m).withSecond(0).withNano(0)) }, day.hour, day.minute, DateFormat.is24HourFormat(context)).show()
            }
            Column {
                Label(panel.text(part, "label"))
                OutlinedButton({
                    val from = at ?: LocalDateTime.now(zone)
                    if (date) DatePickerDialog(context, { _, y, m, d ->
                        val day = LocalDate.of(y, m + 1, d).atTime(from.toLocalTime())
                        if (time) askTime(day) else enter(day)
                    }, from.year, from.monthValue - 1, from.dayOfMonth).show()
                    else askTime(from)
                }, enabled = enabled) {
                    Text(when {
                        at == null -> value.ifEmpty { "Choose…" }
                        date && time -> at.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
                        date -> at.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                        else -> at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
                    })
                }
            }
        }
        "Tabs" -> {
            val tabs = panel.items(part, "tabs", "title", "child")
            var chosen by remember { mutableIntStateOf(0) }
            val now = chosen.coerceIn(0, maxOf(0, tabs.size - 1))
            if (tabs.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryScrollableTabRow(now, edgePadding = 0.dp) {
                    tabs.forEachIndexed { i, (title, _) -> TabButton(i == now, { chosen = i }, text = { Text(title) }) }
                }
                draw(Panel.Part(tabs[now].second, part.scope))
            }
        }
        "Icon" -> panel.text(part, "name").let { name -> Text(ICONS[name] ?: name, Modifier.semantics { contentDescription = name }) }
        "Image", "Video", "AudioPlayer" -> TextButton({ act(Panel.Click(null, "openUrl", JSONObject().put("url", panel.text(part, "url")))) }) {
            Text((if (kind == "Image") "🖼 " else "▶ ") + panel.text(part, "description").ifEmpty { if (kind == "Image") "Picture" else if (kind == "Video") "Video" else "Sound" })
        }
        "Modal" -> {
            var open by remember { mutableStateOf(false) }
            panel.child(part, "trigger")?.let { key(it) { Component(ui, act, version, it, world, ns, depth + 1) { open = true } } }
            if (open) AlertDialog(
                { open = false }, { TextButton({ open = false }) { Text("Close") } },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) { panel.child(part, "content")?.let { draw(it) } } },
            )
        }
        "Section" -> {
            var folded by remember { mutableStateOf<Boolean?>(null) }
            val now = folded ?: panel.flag(part, "collapsed")
            Column {
                Text(
                    (if (now) "▸ " else "▾ ") + panel.text(part, "title"),
                    Modifier.fillMaxWidth().clickable(onClickLabel = if (now) "Unfold" else "Fold") {
                        if (panel.enter(part, "collapsed", !now)) ui.version++ else folded = !now
                    }.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (!now) panel.child(part, "child")?.let { draw(it) }
            }
        }
        "StatusBadge" -> Pill(panel.text(part, "text"), tone(panel.text(part, "kind")))
        "KeyValue" -> Column {
            val rows = when (val r = panel.value(part, "rows")) {
                is JSONArray -> r.objects().map { it.optString("key") to Panel.string(it.opt("value")) }
                is JSONObject -> r.keys().asSequence().map { it to Panel.string(r.opt(it)) }.toList()
                else -> emptyList()
            }
            for ((k, v) in rows) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(k, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text(v, style = MaterialTheme.typography.bodySmall)
            }
        }
        "SurfaceLink" -> {
            val ref = panel.text(part, "surface").removePrefix("surface/")
            val tab = world.tabs["$ns/$ref"]
            TextButton({ act(Panel.Click(null, "focusSurface", JSONObject().put("ref", ref))) }, enabled = tab != null) {
                if (panel.flag(part, "showState")) Dot(tab?.let(world::dot))
                Text(panel.text(part, "label").ifEmpty { tab?.let(world::title) ?: ref })
            }
        }
        "" -> {}
        else -> Text("denoise can't show $kind yet", style = MaterialTheme.typography.bodySmall)
    }
}
