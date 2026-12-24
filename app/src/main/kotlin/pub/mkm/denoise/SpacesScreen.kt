package pub.mkm.denoise

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

/** The color of a dot or a badge, by dense's names and its panels' names for them. */
@Composable
fun tone(name: String): Color = when (name) {
    "busy", "info" -> LocalTheme.current.tones.busy
    "waiting", "warning", "warn" -> LocalTheme.current.tones.waiting
    "error" -> LocalTheme.current.tones.error
    "done", "ok", "success" -> LocalTheme.current.tones.done
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun Dot(state: String?) {
    if (state == null) return
    Box(Modifier.padding(horizontal = 4.dp).size(9.dp).background(tone(state), CircleShape).semantics { contentDescription = NEED_WORDS[state] ?: state })
}

@Composable
fun Pill(text: String, color: Color) = Text(
    text, Modifier.background(color.copy(alpha = 0.18f), CircleShape).padding(horizontal = 7.dp, vertical = 1.dp),
    color, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
)

/** A line at the top while the connection is down, or when something went wrong. */
@Composable
fun Banner(model: Model, link: Model.Link, unlock: () -> Unit) {
    val text = when (link) {
        is Model.Link.On -> model.problem
        Model.Link.Locked -> "Not connected. Unlock the phone's key to connect."
        Model.Link.Connecting -> "Connecting… What you see may be old. ${model.problem}"
        Model.Link.Off -> "Not connected. ${model.problem}"
    }
    if (text.isEmpty()) return
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        when (link) {
            Model.Link.Locked -> TextButton(unlock) { Text("Unlock") }
            Model.Link.Off -> TextButton({ model.connect(model.address) }) { Text("Connect") }
            is Model.Link.On -> TextButton({ model.problem = "" }) { Text("OK") }
            else -> {}
        }
    }
}

/** A "⋮" button with a menu: names and what they do. */
@Composable
fun Menu(vararg entries: Pair<String, () -> Unit>) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, Modifier.semantics { contentDescription = "Menu" }) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
        DropdownMenu(open, { open = false }) {
            for ((name, action) in entries) DropdownMenuItem({ Text(name) }, {
                open = false
                action()
            })
        }
    }
}

/** Asks for one line of text. [optional] allows an empty one. */
@Composable
fun Ask(title: String, label: String, optional: Boolean = false, onClose: () -> Unit, onText: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onClose,
        {
            TextButton({
                onClose()
                onText(text.trim())
            }, enabled = optional || text.isNotBlank()) { Text("Create") }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true) },
    )
}

/** One line of the Spaces screen. */
private sealed interface Line {
    val key: String

    data class Title(override val key: String, val text: String) : Line
    data class Note(override val key: String, val text: String) : Line
    data class Needy(val need: World.Need) : Line {
        override val key get() = "need ${need.space.id} ${need.tab?.id}"
    }

    data class Branch(val row: World.Row) : Line {
        override val key get() = row.key
    }
}

private fun lines(world: World, isOpen: (Space) -> Boolean): List<Line> = buildList {
    val needs = world.needsYou()
    if (needs.isNotEmpty()) {
        add(Line.Title("needs", "Needs you"))
        needs.mapTo(this) { Line.Needy(it) }
        add(Line.Title("spaces", "All Spaces"))
    }
    world.rows(null, isOpen).mapTo(this) { Line.Branch(it) }
    for (host in world.hosts.keys) {
        add(Line.Title("host $host", host))
        if (world.hasSpaces(host)) world.rows(host, isOpen).mapTo(this) { Line.Branch(it) }
        else add(Line.Note("wait $host", "Not reached yet"))
    }
}

/**
 * The Space tree, below what needs the user. [place] is how far it is scrolled, and [folds] what
 * is folded only here: the Mac's tree stays as it is. [last] is the id of the Space to mark, the
 * one the user comes back from. [seek] says, once, whether to scroll to it.
 */
@Composable
fun SpacesScreen(
    model: Model, world: World, link: Model.Link, place: LazyListState, folds: MutableMap<String, Boolean>, last: String?, seek: () -> Boolean,
    unlock: () -> Unit, setAlerts: (Boolean) -> Unit, settings: () -> Unit, open: (Space, Tab?) -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    if (asking) Ask("New Space", "Title", onClose = { asking = false }) { title -> model.act { on -> open(on.dennet.newSpace(model.world.value, null, title), null) } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Spaces", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Menu(
                "New Space…" to { asking = true },
                (if (model.alerts) "Stop alerts" else "Alert me when a Space needs me") to { setAlerts(!model.alerts) },
                "Settings" to settings,
                "Disconnect" to model::disconnect,
            )
        }
        Banner(model, link, unlock)
        if (!world.loaded) {
            if (link is Model.Link.On) Text("Loading…", Modifier.padding(16.dp))
            return
        }
        val lines = lines(world) { folds[it.id] ?: !it.collapsed }
        LaunchedEffect(Unit) {
            if (!seek()) return@LaunchedEffect
            val seen = snapshotFlow { place.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
            if (seen.any { line -> lines.getOrNull(line.index)?.let { it.leadsTo(last) } == true }) return@LaunchedEffect
            val at = lines.indexOfFirst { it is Line.Branch && it.leadsTo(last) }
            if (at >= 0) place.scrollToItem((at - 3).coerceAtLeast(0))
        }
        LazyColumn(Modifier.fillMaxSize(), place) {
            items(lines, { it.key }, { it::class }) { line ->
                when (line) {
                    is Line.Title -> Header(line.text)
                    is Line.Note -> Text(line.text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                    is Line.Needy -> NeedCard(world, line.need, line.leadsTo(last)) { open(line.need.space, line.need.tab) }
                    is Line.Branch -> Branch(world, line.row, line.leadsTo(last), { folds[line.row.space.id] = !line.row.open }) { open(line.row.space, null) }
                }
            }
        }
    }
}

private fun Line.leadsTo(space: String?) = when (this) {
    is Line.Needy -> need.space.id == space
    is Line.Branch -> row.space.id == space
    else -> false
}

@Composable
fun Header(text: String) = Text(
    text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
)

@Composable
private fun NeedCard(world: World, need: World.Need, marked: Boolean, onClick: () -> Unit) = Card(
    onClick, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).semantics { selected = marked },
    colors = if (marked) CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
) {
    Row(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Dot(need.dot)
        Column(Modifier.weight(1f)) {
            Text(need.space.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(need.message.ifEmpty { NEED_WORDS[need.dot].orEmpty() }, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (need.tab != null) Text(world.title(need.tab), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Branch(world: World, row: World.Row, marked: Boolean, fold: () -> Unit, onClick: () -> Unit) {
    val space = row.space
    Row(
        Modifier.fillMaxWidth().background(if (marked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .semantics { selected = marked }.clickable(onClick = onClick).heightIn(min = 48.dp).padding(start = (row.depth * 16).dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.parents) TextButton(fold, Modifier.semantics { contentDescription = "${if (row.open) "Fold" else "Unfold"} ${row.title}" }) { Text(if (row.open) "▾" else "▸", style = MaterialTheme.typography.titleLarge) }
        else Box(Modifier.size(58.dp, 1.dp))
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (row.gathered) "↪ ${row.title}" else row.title, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                for (b in space.badges) Pill(b.text, tone(b.tone))
            }
            if (space.subtitle.isNotEmpty()) Text(space.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (world.background(space)) Text("⋯", Modifier.semantics { contentDescription = "Background work" }, tone("busy"))
        Dot(world.dot(space))
    }
}
