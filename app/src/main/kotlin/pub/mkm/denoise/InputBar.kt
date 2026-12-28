package pub.mkm.denoise

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The keys that a phone lacks, in the order in which the panel shows them. Their names get saved. */
enum class SpecialKey(val label: String, val spoken: String, private val key: Int = 0, private val mods: Int = 0) {
    CTRL("Ctrl", "Ctrl", mods = Vt.Key.CTRL),
    ESCAPE("Esc", "Escape", Vt.Key.ESCAPE),
    TAB("Tab", "Tab", Vt.Key.TAB),
    UP("↑", "Up", Vt.Key.UP),
    DOWN("↓", "Down", Vt.Key.DOWN),
    LEFT("←", "Left", Vt.Key.LEFT),
    RIGHT("→", "Right", Vt.Key.RIGHT),
    ENTER("Enter", "Enter", Vt.Key.ENTER),
    SHIFT_TAB("⇧Tab", "Shift Tab", Vt.Key.TAB, Vt.Key.SHIFT),
    CTRL_C("^C", "Control C"),
    ALT("Alt", "Alt", mods = Vt.Key.ALT),
    PASTE("Paste", "Paste"),
    IMAGE("Image", "Send an image"),
    READ("Read", "Read aloud"),
    SLASH("/", "Slash"),
    PIPE("|", "Pipe"),
    TILDE("~", "Tilde"),
    DASH("-", "Dash"),
    PAGE_UP("PgUp", "Page up", Vt.Key.PAGE_UP),
    PAGE_DOWN("PgDn", "Page down", Vt.Key.PAGE_DOWN),
    HOME("Home", "Home", Vt.Key.HOME),
    END("End", "End", Vt.Key.END);

    /** Whether it is down: until the next key, or while denoise reads. Null for keys that never stay down. */
    fun held(keys: Keys): Boolean? = when (this) {
        CTRL, ALT -> keys.held and mods != 0
        READ -> keys.reading
        else -> null
    }

    fun press(keys: Keys, context: Context) {
        when (this) {
            CTRL, ALT -> keys.held = keys.held xor mods
            CTRL_C -> keys.press(Vt.Key.of('c'), Vt.Key.CTRL, 'c'.code)
            PASTE -> context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.let {
                val uri = it.uri
                if (uri != null && Image.isAt(uri, context.contentResolver)) keys.send { Image.read(uri, context.contentResolver) }
                else keys.paste(it.coerceToText(context).toString())
            }
            IMAGE -> keys.pick()
            READ -> keys.readAloud()
            SLASH, PIPE, TILDE, DASH -> keys.type(label)
            else -> keys.press(key, mods)
        }
    }

    companion object {
        /** All keys, those that the user wants first in front. The bar takes as many from the front as it has places. */
        fun read(text: String?): List<SpecialKey> = (text.orEmpty().split(' ').mapNotNull { name -> entries.find { it.name == name } } + entries).distinct()
        fun write(order: List<SpecialKey>): String = order.joinToString(" ") { it.name }
    }
}

/** Puts [key] in a [place]. The one that was there goes where [key] was. */
internal fun List<SpecialKey>.placed(key: SpecialKey, place: Int): List<SpecialKey> = toMutableList().also {
    it[indexOf(key)] = this[place]
    it[place] = key
}

/** How wide everything in the bar is, apart from the keys. */
private val FIXED = 192.dp
private val GAP = 4.dp

/** How many keys of [key] wide fit in a bar of [width]. */
internal fun places(width: Dp, key: Dp): Int = ((width - FIXED + GAP) / (key + GAP)).toInt().coerceIn(1, SpecialKey.entries.size)

/** How many of them fit next to each other in the panel. */
internal fun columns(width: Dp, key: Dp): Int = ((width - 8.dp) / (key + GAP)).toInt().coerceAtLeast(1)

/** How many columns the text button in the panel takes. */
private const val BUTTON = 4

/**
 * The bar under a terminal. It is always one line and equally high, so the terminal doesn't
 * change size because of it. It has [places] for keys, and [more] tells whether the panel with
 * the others is open. While the user chooses keys for the bar, [place] is the one to fill.
 */
@Composable
fun InputBar(
    keys: Keys, bar: List<SpecialKey>, interactive: Boolean, enabled: Boolean, more: Boolean, place: Int?, composing: Boolean, keyboardOpen: Boolean,
    onMode: (Boolean) -> Unit, onPlace: (Int) -> Unit, onMore: () -> Unit, onMessage: () -> Unit, onKeyboard: () -> Unit,
) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ModeButton(interactive, onMode)
        if (interactive) {
            Row(Modifier.weight(1f).padding(horizontal = GAP), Arrangement.spacedBy(GAP)) {
                bar.forEachIndexed { i, key ->
                    if (place == null) KeyCap(key, enabled, key.held(keys) == true, key.held(keys), null, Modifier.weight(1f)) { key.press(keys, context) }
                    else KeyCap(key, true, false, place == i, MaterialTheme.colorScheme.run { if (place == i) BorderStroke(2.dp, primary) else BorderStroke(1.dp, outline) }, Modifier.weight(1f)) { onPlace(i) }
                }
            }
            BarButton(R.drawable.more, "More keys", more, Modifier.width(40.dp), onMore)
            BarButton(R.drawable.message, "Write a message", composing, Modifier.width(44.dp), onMessage)
            BarButton(R.drawable.keyboard, "Keyboard", keyboardOpen, Modifier.width(44.dp), onKeyboard)
        } else {
            Text(
                "Watching, at its own size", Modifier.weight(1f).padding(horizontal = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val reading = keys.reading
            BarButton(if (reading) R.drawable.stop else R.drawable.speaker, if (reading) "Stop reading" else "Read aloud", reading, Modifier.width(44.dp), keys::readAloud)
        }
    }
}

/** Says whether the user interacts with the terminal, a filled arrow, or only watches it, an eye. Changes it, too. */
@Composable
private fun ModeButton(interactive: Boolean, choose: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.size(48.dp).clip(CircleShape).toggleable(interactive, role = Role.Switch, onValueChange = choose).semantics { contentDescription = "Interact" },
        Alignment.Center,
    ) {
        Box(
            Modifier.size(44.dp, 36.dp).clip(shape).background(if (interactive) colors.primary else Color.Transparent)
                .border(1.dp, if (interactive) colors.primary else colors.outline, shape),
            Alignment.Center,
        ) {
            Icon(
                painterResource(if (interactive) R.drawable.interact else R.drawable.watch), null, Modifier.size(20.dp),
                if (interactive) colors.onPrimary else colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BarButton(icon: Int, spoken: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    IconButton(onClick, modifier.semantics { selected = on }) {
        Icon(painterResource(icon), spoken, tint = if (on) colors.primary else colors.onSurfaceVariant)
    }
}

/**
 * The keys that are not in the [bar], with [columns] of them in a row. It can also change which
 * ones are: then it shows all keys, and [place] is the place in the bar that the next one goes to.
 */
@Composable
fun KeyPanel(
    keys: Keys, bar: List<SpecialKey>, columns: Int, enabled: Boolean, place: Int?, modifier: Modifier,
    onChoosing: (Boolean) -> Unit, onKey: (SpecialKey) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(12.dp), colors.surfaceContainerHigh, border = BorderStroke(1.dp, colors.outline)) {
        Column(Modifier.padding(4.dp)) {
            if (place != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tap a place in the bar, then the key you want there.", Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium)
                TextButton({ onChoosing(false) }) { Text("Done") }
            }
            val button: @Composable (Modifier) -> Unit = { TextButton({ onChoosing(true) }, it) { Text("Choose keys for the bar", maxLines = 1) } }
            val rows = SpecialKey.entries.filter { place != null || it !in bar }.chunked(columns)
            // The button goes next to the last keys if there is room.
            val beside = columns - (rows.lastOrNull()?.size ?: columns) >= BUTTON
            for (row in rows) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(GAP), Alignment.CenterVertically) {
                for (key in row) {
                    if (place == null) KeyCap(key, enabled, key.held(keys) == true, key.held(keys), null, Modifier.weight(1f)) { key.press(keys, context) }
                    else KeyCap(key, true, key in bar, key in bar, null, Modifier.weight(1f)) { onKey(key) }
                }
                val left = columns - row.size
                if (place == null && beside && row === rows.last()) Box(Modifier.weight(left + (left - 1) * 0.08f), Alignment.CenterEnd) { button(Modifier) }
                else repeat(left) { Spacer(Modifier.weight(1f)) }
            }
            if (place == null && !beside) button(Modifier.align(Alignment.End))
        }
    }
}

/** One key. [filled] makes it stand out, and [chosen] is what a screen reader says of it, or null. */
@Composable
private fun KeyCap(key: SpecialKey, connected: Boolean, filled: Boolean, chosen: Boolean?, border: BorderStroke?, modifier: Modifier, onClick: () -> Unit) {
    // Reading needs no connection, and it must be possible to stop it.
    val enabled = connected || key == SpecialKey.READ
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.semantics {
            contentDescription = key.spoken
            if (chosen != null) selected = chosen
        },
        enabled = enabled,
        shape = RoundedCornerShape(8.dp),
        color = if (filled) colors.primary else colors.secondaryContainer,
        contentColor = if (filled) colors.onPrimary else colors.onSecondaryContainer,
        border = border,
    ) {
        Box(Modifier.height(36.dp).padding(horizontal = 2.dp).alpha(if (enabled) 1f else 0.4f), Alignment.Center) {
            Text(key.label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
        }
    }
}
