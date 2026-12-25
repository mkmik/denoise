package pub.mkm.denoise

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
    unlock: () -> Unit, details: () -> Unit, back: () -> Unit, open: (Space, Tab?) -> Unit, openTab: (String) -> Unit, openUrl: (String) -> Unit,
) {
    val tabs = world.tabs(space)
    val on = link as? Link.On
    var asking by remember { mutableStateOf<New?>(null) }
    var renaming by remember { mutableStateOf<Obj?>(null) }
    val pager = rememberPagerState { tabs.size }
    BackHandler(onBack = back)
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
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(back, Modifier.semantics { contentDescription = "Back" }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
            Text(space.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Dot(world.dot(space))
            val tab = tabs.getOrNull(pager.currentPage)
            Menu(*buildList {
                for (kind in New.entries) add("${kind.title}…" to { asking = kind })
                add("Rename Space…" to { renaming = space })
                if (tab != null) add("Rename Tab…" to { renaming = tab })
            }.toTypedArray())
        }
        Banner(connection, link, unlock, details)
        if (tabs.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                Text("This Space has no tabs.")
                Button({ asking = New.TERMINAL }, enabled = on != null) { Text("New terminal…") }
            }
            return
        }
        val scope = rememberCoroutineScope()
        // Again when the tabs change: a new tab arrives a moment after it is made.
        LaunchedEffect(wanted, tabs.map { it.id }) {
            val i = tabs.indexOfFirst { it.id == wanted }
            if (i >= 0) {
                pager.scrollToPage(i)
                shown()
            }
        }
        val current = pager.currentPage.coerceIn(tabs.indices)
        PrimaryScrollableTabRow(current, edgePadding = 8.dp) {
            tabs.forEachIndexed { i, tab ->
                androidx.compose.material3.Tab(i == current, { scope.launch { pager.animateScrollToPage(i) } }, text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Dot(world.dot(tab))
                        Text(world.title(tab).take(30), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                })
            }
        }
        HorizontalPager(pager, Modifier.weight(1f), key = { tabs.getOrNull(it)?.id ?: it }) { i ->
            val tab = tabs.getOrNull(i) ?: return@HorizontalPager
            val active = visible && pager.settledPage == i
            when {
                tab.web != null -> WebTab(on, world, tab)
                tab.extension.isNotEmpty() -> PanelTab(on, world, tab, active, openTab, openUrl)
                else -> TerminalTab(model, connection, on, world, tab, active, sizing, openUrl)
            }
        }
    }
}
