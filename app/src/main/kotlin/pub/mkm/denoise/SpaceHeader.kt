package pub.mkm.denoise

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val BUTTON = 40.dp

/** What the name of the Space keeps, however many tabs there are. */
private val NAME = 96.dp

/**
 * The one line above a Space's tabs: a way back, the Space's name as far as it fits, the tabs by
 * number, and the [menu]. [onName] opens and closes the [SpacePanel], which has the whole names.
 */
@Composable
fun SpaceHeader(
    world: World, space: Space, tabs: List<Tab>, current: Int, open: Boolean,
    onBack: () -> Unit, onName: () -> Unit, onTab: (Int) -> Unit, menu: @Composable (Modifier) -> Unit,
) = Column {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp)) {
        val room = maxWidth - BUTTON * 2 - NAME
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.width(BUTTON)) { Icon(painterResource(R.drawable.back), "Back", Modifier.size(20.dp), colors.primary) }
            Row(
                Modifier.weight(1f).fillMaxHeight().clickable(onClickLabel = if (open) "Close" else "Show the whole name", onClick = onName).padding(start = 2.dp, end = 6.dp),
                Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
            ) {
                // What the Space itself says, unless a tab says it already.
                space.state.takeIf { state -> state.isNotEmpty() && tabs.none { world.dot(it) == state } }?.let { Dot(it) }
                Text(space.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.down), null, Modifier.size(14.dp).rotate(if (open) 180f else 0f), colors.onSurfaceVariant)
            }
            val row = rememberLazyListState()
            // The one before it stays in sight, too. When all of them fit, nothing moves.
            LaunchedEffect(current, tabs.size) { row.animateScrollToItem((current - 1).coerceAtLeast(0)) }
            LazyRow(Modifier.widthIn(max = room.coerceAtLeast(BUTTON)), row) {
                itemsIndexed(tabs, { _, tab -> tab.id }) { i, tab -> TabNumber(world, tab, i + 1, i == current) { onTab(i) } }
            }
            menu(Modifier.width(BUTTON))
        }
    }
    HorizontalDivider()
}

/** A tab: what kind it is, its number, and in the corner a dot with what its program says. */
@Composable
private fun TabNumber(world: World, tab: Tab, number: Int, front: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val state = world.dot(tab)
    val spoken = listOfNotNull("Tab $number", world.title(tab), state?.let { NEED_WORDS[it] ?: it }).joinToString(", ")
    Box(
        Modifier.fillMaxHeight().widthIn(min = 44.dp).clip(shape).selectable(front, role = Role.Tab, onClick = onClick).semantics { contentDescription = spoken }.padding(horizontal = 2.dp),
        Alignment.Center,
    ) {
        Box(Modifier.clearAndSetSemantics { }.height(34.dp).widthIn(min = 40.dp).background(if (front) colors.secondaryContainer else Color.Transparent, shape)) {
            val ink = if (front) colors.onSecondaryContainer else colors.onSurfaceVariant
            Row(Modifier.align(Alignment.Center).padding(horizontal = 5.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Icon(painterResource(icon(world.kind(tab))), null, Modifier.size(13.dp), ink)
                Text("$number", color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            // The ring keeps it apart from the number.
            if (state != null) Box(Modifier.align(Alignment.TopEnd).size(10.dp).background(tone(state), CircleShape).border(1.5.dp, colors.surface, CircleShape))
        }
    }
}

private fun icon(kind: Kind) = when (kind) {
    Kind.TERMINAL -> R.drawable.terminal
    Kind.AGENT -> R.drawable.agent
    Kind.BROWSER -> R.drawable.browser
    Kind.PAGE -> R.drawable.page
    Kind.PANEL -> R.drawable.panel
}

/**
 * What the header has no room for: the Space's whole name and the titles of its tabs. It lies over the tabs,
 * and is part of the same window, so the keyboard stays and the terminal keeps its size.
 */
@Composable
fun SpacePanel(world: World, space: Space, tabs: List<Tab>, current: Int, onTab: (Int) -> Unit, onRename: () -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.2f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = close))
        Surface(Modifier.fillMaxWidth(), color = colors.surfaceContainer, shadowElevation = 6.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(space.label, Modifier.weight(1f).padding(vertical = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    IconButton(onRename) { Icon(painterResource(R.drawable.rename), "Rename Space", Modifier.size(20.dp), colors.primary) }
                }
                tabs.forEachIndexed { i, tab ->
                    val front = i == current
                    val ink = if (front) colors.onSecondaryContainer else colors.onSurface
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (front) colors.secondaryContainer else Color.Transparent)
                            .selectable(front, role = Role.Tab) { onTab(i) }.padding(horizontal = 16.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", Modifier.widthIn(min = 20.dp), ink, style = MaterialTheme.typography.labelLarge)
                        Text(world.title(tab), Modifier.weight(1f), ink, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        world.dot(tab)?.let { Text(NEED_WORDS[it] ?: it, color = tone(it), style = MaterialTheme.typography.labelMedium, maxLines = 1) }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
