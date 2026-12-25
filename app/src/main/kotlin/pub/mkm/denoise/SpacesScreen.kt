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

/** A line with something to know, and a button to do something about it. */
@Composable
fun Banner(text: String, button: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
    if (button != null) TextButton(onClick) { Text(button) }
}

/** What there is to know about a [connection] that is down, or where something went wrong. [details] shows its settings. */
@Composable
fun Banner(connection: Connection, link: Link, unlock: () -> Unit, details: () -> Unit) {
    val problem = connection.problem
    when (link) {
        is Link.On -> if (problem.isNotEmpty()) Banner(problem, "OK") { connection.problem = "" }
        Link.Locked -> Banner("Not connected. Unlock the phone's key to connect.", "Unlock", unlock)
        Link.Connecting -> Banner("Connecting… What you see may be old. $problem", null) {}
        Link.Off -> if (problem.isEmpty()) Banner("Not connected.", "Connect", connection::connect) else Banner("Not connected. $problem", "Details", details)
    }
}

/** A "⋮" button with a menu: names and what they do. */
@Composable
fun Menu(vararg entries: Pair<String, () -> Unit>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }, modifier.semantics { contentDescription = "Menu" }) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
        DropdownMenu(open, { open = false }) {
            for ((name, action) in entries) DropdownMenuItem({ Text(name) }, {
                open = false
                action()
            })
        }
    }
}

/** Asks for one line of text, starting with [old]. [optional] allows an empty one. */
@Composable
fun Ask(title: String, label: String, optional: Boolean = false, old: String = "", button: String = "Create", onClose: () -> Unit, onText: (String) -> Unit) {
    var text by remember { mutableStateOf(old) }
    AlertDialog(
        onClose,
        {
            TextButton({
                onClose()
                onText(text.trim())
            }, enabled = optional || text.isNotBlank()) { Text(button) }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true) },
    )
}

/** A connection as it is now. */
class Seen(val connection: Connection, val world: World, val link: Link) {
    /** Names [space] among those of all connections. */
    fun place(space: Space) = "${connection.id} ${space.id}"
}

/** One line of the Spaces screen. */
private sealed interface Line {
    val key: String

    data class Title(override val key: String, val text: String) : Line
    data class Note(override val key: String, val text: String) : Line
    class Machine(val on: Seen, val open: Boolean) : Line {
        override val key get() = Folds.machine(on.connection.id)
    }

    /** A Host that the dennet of [on] reaches. */
    class Host(val on: Seen, val name: String, val open: Boolean) : Line {
        override val key get() = Folds.host(on.connection.id, name)
    }

    class State(val on: Seen) : Line {
        override val key get() = "state ${on.connection.id}"
    }

    class Needy(val on: Seen, val need: World.Need) : Line {
        override val key get() = "need ${on.place(need.space)} ${need.tab?.id}"
    }

    class Branch(val on: Seen, val row: World.Row) : Line {
        override val key get() = "${on.connection.id} ${row.key}"
    }
}

/** With [several] connections, each has its own part. That can be folded, and the part of a Host, too. */
private fun lines(all: List<Seen>, several: Boolean, folds: Folds): List<Line> = buildList {
    val needs = all.flatMap { on -> on.world.needsYou().map { Line.Needy(on, it) } }.sortedByDescending { it.need.urgency }
    if (needs.isNotEmpty()) {
        add(Line.Title("needs", "Needs you"))
        addAll(needs)
        if (!several) add(Line.Title("spaces", "All Spaces"))
    }
    for (on in all) {
        val id = on.connection.id
        if (several) {
            val open = folds.open(Folds.machine(id), true)
            add(Line.Machine(on, open))
            // One unlock is for all, so that is said once, at the top.
            if (on.link != Link.Locked && (on.link !is Link.On || on.connection.problem.isNotEmpty())) add(Line.State(on))
            if (!open) continue
        }
        val world = on.world
        if (!world.loaded) {
            if (on.link is Link.On) add(Line.Note("loading $id", "Loading…"))
            continue
        }
        fun rows(host: String?) = world.rows(host) { folds.open(on.place(it), !it.collapsed) }.mapTo(this) { Line.Branch(on, it) }
        rows(null)
        for (host in world.hosts.keys) {
            val open = folds.open(Folds.host(id, host), true)
            add(Line.Host(on, host, open))
            if (!open) continue
            if (world.hasSpaces(host)) rows(host) else add(Line.Note("wait $id $host", "Not reached yet"))
        }
    }
}

/**
 * The Space trees of all connections, below what needs the user. [place] is how far it is
 * scrolled. Folding something only changes the phone: a Mac's tree stays as it is. [last] is the
 * [Seen.place] of the Space to mark, the one the user comes back from. [seek] says, once,
 * whether to scroll to it.
 */
@Composable
fun SpacesScreen(
    model: Model, all: List<Seen>, place: LazyListState, last: String?, seek: () -> Boolean,
    unlock: () -> Unit, setAlerts: (Boolean) -> Unit, settings: () -> Unit, details: (Connection) -> Unit, open: (Connection, Space, Tab?) -> Unit,
) {
    val shown = all.filter { it.connection.saved.on }
    val several = shown.size > 1
    val only = shown.singleOrNull()
    var asking by remember { mutableStateOf<Connection?>(null) }
    asking?.let { on ->
        Ask(if (several) "New Space on ${on.label}" else "New Space", "Title", onClose = { asking = null }) { title ->
            on.act { link -> open(on, link.dennet.newSpace(on.world.value, null, title), null) }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Spaces", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Menu(
                *listOfNotNull<Pair<String, () -> Unit>>(
                    only?.let { "New Space…" to { asking = it.connection } },
                    (if (model.alerts) "Stop alerts" else "Alert me when a Space needs me") to { setAlerts(!model.alerts) },
                    "Settings" to settings,
                    if (shown.any { it.link != Link.Off }) "Disconnect" to model::pause else "Connect" to model::connect,
                ).toTypedArray(),
            )
        }
        if (model.problem.isNotEmpty()) Banner(model.problem, "OK") { model.problem = "" }
        val locked = shown.filter { it.link == Link.Locked }
        when {
            shown.isEmpty() -> Banner("All connections are switched off.", "Settings", settings)
            only != null -> Banner(only.connection, only.link, unlock) { details(only.connection) }
            locked.isNotEmpty() -> Banner("Unlock the phone's key to connect to ${locked.joinToString { it.connection.label }}.", "Unlock", unlock)
        }
        val lines = lines(shown, several, model.folds)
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
                    is Line.Machine -> Machine(line.on, line.open, { model.fold(line.key, !line.open, true) }, { asking = line.on.connection }) { details(line.on.connection) }
                    is Line.Host -> HostRow(if (several) "${line.on.connection.label} › ${line.name}" else line.name, line.open) { model.fold(line.key, !line.open, true) }
                    is Line.State -> Banner(line.on.connection, line.on.link, unlock) { details(line.on.connection) }
                    is Line.Needy -> NeedCard(line.on.world, line.need, line.on.connection.label.takeIf { several }, line.leadsTo(last)) {
                        open(line.on.connection, line.need.space, line.need.tab)
                    }
                    is Line.Branch -> Branch(line.on.world, line.row, line.leadsTo(last), { model.fold(line.on.place(line.row.space), !line.row.open, !line.row.space.collapsed) }) {
                        open(line.on.connection, line.row.space, null)
                    }
                }
            }
        }
    }
}

private fun Line.leadsTo(place: String?) = when (this) {
    is Line.Needy -> on.place(need.space) == place
    is Line.Branch -> on.place(row.space) == place
    else -> false
}

/** The top of one connection's part of the list. */
@Composable
private fun Machine(on: Seen, open: Boolean, fold: () -> Unit, newSpace: () -> Unit, details: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 12.dp).clickable(onClickLabel = if (open) "Fold" else "Unfold", onClick = fold).padding(start = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        "${if (open) "▾" else "▸"} ${on.connection.label}", Modifier.weight(1f).semantics { heading() },
        MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    val connection = on.connection
    Menu(
        "New Space…" to newSpace,
        "Connection…" to details,
        if (on.link == Link.Off) "Connect" to connection::connect else "Disconnect" to connection::pause,
    )
}

/** The top of one Host's part of the list. */
@Composable
private fun HostRow(text: String, open: Boolean, fold: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Fold" else "Unfold", onClick = fold).heightIn(min = 48.dp).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(
        "${if (open) "▾" else "▸"} $text", Modifier.semantics { heading() },
        MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Header(text: String) = Text(
    text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
)

@Composable
private fun NeedCard(world: World, need: World.Need, machine: String?, marked: Boolean, onClick: () -> Unit) = Card(
    onClick, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).semantics { selected = marked },
    colors = if (marked) CardDefaults.cardColors(MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
) {
    Row(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Dot(need.dot)
        Column(Modifier.weight(1f)) {
            Text(need.space.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(need.message.ifEmpty { NEED_WORDS[need.dot].orEmpty() }, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val where = listOfNotNull(machine, need.tab?.let(world::title)).joinToString(" · ")
            if (where.isNotEmpty()) Text(where, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
