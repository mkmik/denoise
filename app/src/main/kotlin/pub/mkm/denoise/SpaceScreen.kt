package pub.mkm.denoise

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private enum class New(val title: String, val label: String) {
    TERMINAL("New terminal", "Command, or empty for a shell"),
    WEB("New web tab", "Address"),
    SPACE("New Space inside this one", "Title"),
}

/** One Space: its tabs, side by side. [wanted] is the id of the tab to show, until it is shown. */
@Composable
fun SpaceScreen(
    model: Model, connection: Connection, world: World, link: Link, space: Space, wanted: String?, shown: () -> Unit, visible: Boolean, sizing: Boolean,
    unlock: () -> Unit, details: () -> Unit, settings: () -> Unit, back: () -> Unit, open: (Space, Tab?) -> Unit, openTab: (String) -> Unit, openUrl: (String) -> Unit,
) {
    val tabs = world.tabs(space)
    val on = link as? Link.On
    var asking by remember { mutableStateOf<New?>(null) }
    var renaming by remember { mutableStateOf<Obj?>(null) }
    var closing by remember { mutableStateOf<Tab?>(null) }
    val close: (Tab, Boolean) -> Unit = { tab, keepDen -> connection.act { it.dennet.close(connection.world.value, tab, keepDen) } }
    val pager = rememberPagerState { tabs.size }
    BackHandler(onBack = back)
    LaunchedEffect(visible) { if (visible) model.visit("${connection.id} ${space.id}") }
    val window = LocalView.current
    DisposableEffect(window) { onDispose { window.closeKeyboard() } }
    asking?.let { kind ->
        Ask(kind.title, kind.label, optional = kind == New.TERMINAL, onClose = { asking = null }) { text ->
            connection.act { on ->
                val now = connection.world.value
                when (kind) {
                    New.TERMINAL -> {
                        val id = on.dennet.newTerminal(now, space, text, on.home)
                        // It is for the phone, so there is no other size to keep.
                        model.interact(connection.id, id, true)
                        openTab(id)
                    }
                    New.WEB -> openTab(on.dennet.newWeb(now, space, if ("://" in text) text else "https://$text"))
                    New.SPACE -> open(on.dennet.newSpace(now, space, text), null)
                }
            }
        }
    }
    renaming?.let { obj ->
        val close = { renaming = null }
        val rename: (String) -> Unit = { title -> connection.act { it.dennet.rename(obj, title) } }
        if (obj is Tab) Ask("Rename Tab", "Title, or empty for the program's own", true, obj.title, "Rename", close, rename)
        else Ask("Rename Space", "Title", false, (obj as Space).title, "Rename", close, rename)
    }
    closing?.let { tab ->
        CloseTab({ closing = null }) { keepDen -> close(tab, keepDen) }
    }
    // Whether the panel with the whole names is open.
    var named by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Again when the tabs change: a new tab arrives a moment after it is made.
    // And when another tab is in front, or the one in front was closed, here or in dense.
    val ids = tabs.map { it.id }
    val front by remember { derivedStateOf { pager.layoutInfo.visiblePagesInfo.find { it.index == pager.settledPage }?.key } }
    // The tabs that were in front, the last one at the end, and all tabs before the last change.
    val recent = remember { mutableListOf<String>() }
    val before = remember { mutableListOf<String>() }
    LaunchedEffect(wanted, ids, front) {
        fun looked(id: String) {
            recent -= id
            recent += id
        }
        val last = recent.lastOrNull()
        when {
            wanted in ids -> {
                pager.scrollToPage(ids.indexOf(wanted))
                looked(ids[ids.indexOf(wanted)])
                shown()
            }
            last != null && last !in ids -> tabAfter(last, before, ids, recent)?.let { next ->
                recent.retainAll(ids)
                looked(next)
                pager.scrollToPage(ids.indexOf(next))
            }
            else -> ids.find { it == front }?.let(::looked)
        }
        before.clear()
        before += ids
    }
    val current = pager.currentPage.coerceIn(0, maxOf(0, tabs.lastIndex))
    val turn: (Int) -> Unit = { i ->
        named = false
        scope.launch { pager.animateScrollToPage(i) }
    }
    Column(Modifier.fillMaxSize()) {
        SpaceHeader(world, space, tabs, current, named, back, { named = !named }, turn) { size ->
            val tab = tabs.getOrNull(current)
            Menu(*buildList {
                for (kind in New.entries) add("${kind.title}…" to { asking = kind })
                add("Rename Space…" to { renaming = space })
                if (tab != null) {
                    add("Rename Tab…" to { renaming = tab })
                    // Only a terminal has something to lose. The others close at once, as in dense.
                    if (tab.den.isNotEmpty()) add("Close Tab…" to { closing = tab }) else add("Close Tab" to { close(tab, true) })
                }
                add("Settings" to settings)
            }.toTypedArray(), modifier = size)
        }
        // The TextPanel reaches below the header. It must not hide the letters that it changes.
        Box(Modifier.weight(1f).padding(top = if (sizing) 56.dp else 0.dp)) {
            Column(Modifier.fillMaxSize()) {
                Banner(connection, link, unlock, details)
                if (tabs.isEmpty()) Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                    Text("This Space has no tabs.")
                    Button({ asking = New.TERMINAL }, enabled = on != null) { Text("New terminal…") }
                } else HorizontalPager(pager, Modifier.weight(1f), key = { tabs.getOrNull(it)?.id ?: it }) { i ->
                    val tab = tabs.getOrNull(i) ?: return@HorizontalPager
                    val active = visible && pager.settledPage == i
                    when {
                        tab.web != null -> WebTab(on, world, tab)
                        tab.extension.isNotEmpty() -> PanelTab(model, connection, on, world, tab, active, open, openTab, openUrl)
                        else -> TerminalTab(model, connection, on, world, tab, active, sizing, openUrl)
                    }
                }
            }
            if (named) SpacePanel(world, space, tabs, current, turn, { renaming = space }) { named = false }
        }
    }
}

/** dense's question before it closes a terminal. [onClose] hears whether to keep the den. */
@Composable
private fun CloseTab(onDone: () -> Unit, onClose: (Boolean) -> Unit) {
    val answer = { keepDen: Boolean ->
        onDone()
        onClose(keepDen)
    }
    AlertDialog(
        onDone,
        { TextButton({ answer(false) }) { Text("Close") } },
        dismissButton = {
            Row {
                TextButton(onDone) { Text("Cancel") }
                TextButton({ answer(true) }) { Text("Detach") }
            }
        },
        title = { Text("Close Tab?") },
        text = {
            Text(
                "Close ends the den and the program running in it, in a minute: Undo (⌘Z) in dense before then brings the tab back. " +
                    "Detach removes the tab but leaves the den running, for den attach to reach later.",
            )
        },
    )
}
