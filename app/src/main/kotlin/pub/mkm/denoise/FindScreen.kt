package pub.mkm.denoise

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId

/** Under the list of Spaces, as in dense. A tap on the icon switches the filter off and on, and keeps its text. */
@Composable
fun FilterBar(model: Model, today: LocalDate) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val text = model.filter
    val off = model.filterOff
    // With a space after it, for what is typed next.
    val pick = { day: LocalDate -> "${Days.pick(text, day, today).trimEnd()} " }
    // Leaving the field first, so that Back doesn't leave the app.
    BackHandler(focused) { focus.clearFocus() }
    HorizontalDivider()
    // Words that are a nuisance to type on a phone.
    if (focused || Days.word(text, today) != null && !off) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
            for ((name, day) in listOf("@today" to today, "@yesterday" to today.minusDays(1))) {
                val on = !off && day in Days.all(text, today)
                FilterChip(on, { model.filter(if (on) text.split(SPACE).filter { Days.named(it, today) != day }.joinToString(" ") else pick(day)) }, { Text(name) })
            }
            FilterChip(false, {
                val from = Days.all(text, today).firstOrNull() ?: today
                DatePickerDialog(context, { _, y, m, d -> model.filter(pick(LocalDate.of(y, m + 1, d))) }, from.year, from.monthValue - 1, from.dayOfMonth)
                    .apply { datePicker.maxDate = today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.show()
            }, { Text("Pick a day…") })
        }
    }
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({
            if (!off) focus.clearFocus()
            model.filter(text, !off)
        }, enabled = text.isNotBlank()) {
            Icon(
                painterResource(R.drawable.filter), if (off) "Switch the filter on" else "Switch the filter off",
                tint = if (text.isBlank() || off) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
            )
        }
        Entry(text, { model.filter(it) }, "Filter: title, #tag, @today", Modifier.weight(1f).alpha(if (off) 0.4f else 1f).onFocusChanged {
            focused = it.isFocused
            if (it.isFocused && model.filterOff) model.filter(model.filter)
        }) { focus.clearFocus() }
        if (text.isNotEmpty()) IconButton({
            model.filter("")
            focus.clearFocus()
        }, Modifier.semantics { contentDescription = "Clear the filter" }) { Text("✕") }
    }
}

/** One line to type in, without a frame and without the keyboard's corrections. */
@Composable
private fun Entry(text: String, onText: (String) -> Unit, hint: String, modifier: Modifier = Modifier, done: () -> Unit) {
    // Keeps the cursor. It goes to the end when the text changes in another way than by typing.
    var typed by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    if (typed.text != text) typed = TextFieldValue(text, TextRange(text.length))
    TextField(
        typed, {
            typed = it
            if (it.text != text) onText(it.text)
        }, modifier, placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go), keyboardActions = KeyboardActions { done() },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

/** Type a part of a Space's name, and go there. Before typing, the Spaces opened last come first: [recent] has their places. */
@Composable
fun QuickSwitch(all: List<Seen>, recent: List<String>, close: () -> Unit, go: (Connection, Space) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val spots = remember(all.map { it.world }) {
        all.flatMap { on -> spots(on, on.connection.id, on.connection.label.takeIf { all.size > 1 }, on.world) }
    }
    val found = remember(spots, text) { switchTo(spots, text, recent) }
    val field = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { field.requestFocus() }
    LaunchedEffect(text) { list.scrollToItem(0) }
    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(painterResource(R.drawable.back), "Back", Modifier.size(20.dp), MaterialTheme.colorScheme.primary) }
            Entry(text, { text = it }, "Go to a Space…", Modifier.weight(1f).focusRequester(field)) { found.firstOrNull()?.let { go(it.on.connection, it.space) } }
        }
        HorizontalDivider()
        if (found.isEmpty()) Text("No Space has that name.", Modifier.padding(16.dp))
        LazyColumn(Modifier.fillMaxSize(), list) {
            items(found, { it.place }) { (on, space, _, above) ->
                Row(
                    Modifier.fillMaxWidth().clickable { go(on.connection, space) }.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 6.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(space.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (above.isNotEmpty()) Text(above, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    }
                    Dot(on.world.dot(space))
                }
            }
        }
    }
}
