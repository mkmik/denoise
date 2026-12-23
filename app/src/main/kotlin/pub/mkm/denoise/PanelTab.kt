package pub.mkm.denoise

import android.content.ClipData
import android.content.ClipboardManager
import android.util.Log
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException

/** An Extension's panel on screen, kept up to date while [follow] runs. */
private class PanelState(private val surface: String, val act: (Panel.Click) -> Unit) {
    var panel = Panel(surface)
        private set

    /** Goes up when the panel changes. */
    var version by mutableIntStateOf(0)
    var connected by mutableStateOf(false)
        private set
    private val out = Channel<JSONObject>(Channel.UNLIMITED)

    fun send(message: JSONObject) {
        if (connected) out.trySend(message)
    }

    suspend fun follow(mac: Mac, endpoint: String, via: String?) = coroutineScope {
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
fun PanelTab(on: Model.Link.On?, world: World, tab: Tab, active: Boolean, openTab: (String) -> Unit, openUrl: (String) -> Unit) {
    val context = LocalContext.current
    val endpoint = world.extensions["${tab.ns}/${tab.extension}"]?.endpoint
    val via = world.ssh(tab.ns)
    var note by remember { mutableStateOf("Opening…") }
    lateinit var state: PanelState
    state = remember(tab.name) {
        PanelState(tab.name) { click ->
            if (click.event != null) return@PanelState state.send(click.event)
            when (click.function) {
                "openUrl" -> openUrl(click.args.optString("url"))
                "copyText" -> context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("panel", click.args.optString("text")))
                "focusSurface" -> openTab("${tab.ns}/${click.args.optString("ref").removePrefix("surface/")}")
                else -> note = "denoise can't do ${click.function}"
            }
        }
    }
    LaunchedEffect(on, endpoint, active) {
        if (!active || on == null) return@LaunchedEffect
        if (endpoint == null) {
            note = "The Extension ${tab.extension} is not there"
            return@LaunchedEffect
        }
        while (true) {
            try {
                state.follow(on.mac, endpoint, via)
                note = "The Extension hung up. Trying again…"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "panel", e)
                note = e.message ?: e.toString()
            }
            delay(2_000)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), Arrangement.spacedBy(8.dp)) {
        if (!state.connected) Text(note, style = MaterialTheme.typography.bodySmall)
        state.version // Reading this draws the panel again when it changes.
        if (state.panel.ready) Column(Modifier.alpha(if (state.connected) 1f else 0.5f)) { Component(state, state.version, Panel.ROOT, world, tab.ns) }
    }
}

/** What an SF Symbol, which only Apple has, looks like in text. */
private val SYMBOLS = mapOf(
    "arrow.clockwise" to "↻", "checkmark" to "✓", "plus" to "+", "minus" to "−", "xmark" to "✕", "trash" to "⌫", "ellipsis" to "…",
    "arrow.up" to "↑", "arrow.down" to "↓", "arrow.left" to "←", "arrow.right" to "→", "play" to "▶", "play.fill" to "▶", "stop" to "■", "stop.fill" to "■",
)

/**
 * Draws one component and what is in it. [version] is only there so that Compose sees that
 * something changed. [onClick], from a Modal around it, replaces its own action.
 *
 * ponytail: only the components that panels use so far. The rest say so on screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Component(ui: PanelState, version: Int, part: Panel.Part, world: World, ns: String, depth: Int = 0, onClick: (() -> Unit)? = null) {
    // A component may, by mistake, contain itself.
    if (depth > 40) return
    val panel = ui.panel
    val draw: @Composable (Panel.Part) -> Unit = { key(it) { Component(ui, version, it, world, ns, depth + 1) } }
    val click = onClick ?: panel.click(part)?.let { { ui.act(panel.click(part)!!) } }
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
        "TextField" -> if (panel.text(part, "variant") == "obscured") Text("denoise can't show password fields yet") else OutlinedTextField(
            panel.text(part, "value"), { if (panel.enter(part, "value", it)) ui.version++ },
            Modifier.fillMaxWidth(), enabled,
            label = panel.text(part, "label").ifEmpty { null }?.let { { Text(it) } },
            placeholder = { Text(panel.text(part, "placeholder")) },
            singleLine = panel.text(part, "variant") != "longText",
        )
        "CheckBox" -> Row(
            Modifier.toggleable(panel.flag(part, "value"), enabled, Role.Checkbox) { if (panel.enter(part, "value", it)) ui.version++ }.padding(vertical = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Checkbox(panel.flag(part, "value"), null, enabled = enabled)
            Text(panel.text(part, "label"))
        }
        "Modal" -> {
            var open by remember { mutableStateOf(false) }
            panel.child(part, "trigger")?.let { key(it) { Component(ui, version, it, world, ns, depth + 1) { open = true } } }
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
            TextButton({ ui.act(Panel.Click(null, "focusSurface", JSONObject().put("ref", ref))) }, enabled = tab != null) {
                if (panel.flag(part, "showState")) Dot(tab?.let(world::dot))
                Text(panel.text(part, "label").ifEmpty { tab?.let(world::title) ?: ref })
            }
        }
        "" -> {}
        else -> Text("denoise can't show $kind yet", style = MaterialTheme.typography.bodySmall)
    }
}
