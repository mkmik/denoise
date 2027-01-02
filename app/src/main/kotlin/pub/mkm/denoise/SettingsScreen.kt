package pub.mkm.denoise

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The app's settings. A choice counts at once, so there is nothing to save. [edit] and [openKey] take null for a new one. */
@Composable
fun SettingsScreen(model: Model, all: List<Seen>, edit: (Connection?) -> Unit, openKey: (PhoneKey?) -> Unit, chooseText: () -> Unit, back: () -> Unit) {
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        Title("Settings", back)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Header("Connections")
            for (one in all) ConnectionRow(one, { model.save(one.connection.saved.copy(on = it)) }) { edit(one.connection) }
            TextButton({ edit(null) }, Modifier.padding(horizontal = 4.dp)) { Text("Add a connection…") }
            Header("SSH keys")
            for (key in model.sshKeys) KeyRow(key, all.filter { it.connection.saved.key == key.id }) { openKey(key) }
            TextButton({ openKey(null) }, Modifier.padding(horizontal = 4.dp)) { Text("Make a key…") }
            Header("Terminals")
            val looks = listOf(
                "Font" to model.face.label, "Text size" to sizeText(model.font),
                "Weight" to if (model.face.weights == null) "Fixed" else "${model.face.look.weight}", "Width" to "${model.face.look.width}%",
            )
            for ((name, now) in looks) Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Change", onClick = chooseText).heightIn(min = 48.dp).padding(horizontal = 16.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(now, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SwitchRow(
                "Interact when opened",
                if (model.interactFirst) "A terminal takes the phone's size when you open it." else "A terminal keeps its size when you open it, and you only watch.",
                model.interactFirst, model::chooseMode,
            )
            SwitchRow("Number row on the keyboard", "Asks the keyboard for a row of numbers at the top. Its keys get smaller.", model.numberRow, model::chooseNumberRow)
            Header("Dictation")
            PackRow(
                "Dictate messages", model.dictation.pack, model.dictation::switch,
                off = "Adds a microphone to the box for messages. What you say stays on the phone.", what = "the speech model below",
                ready = "Uses ${model.dictation.chosen.label}. You can choose another below, and this one stays on the phone. Switching dictation off deletes it.",
            )
            Column(Modifier.selectableGroup()) { for (speech in Speech.entries) SpeechRow(model.dictation, speech) }
            Header("Reading aloud")
            PackRow(
                "Read terminals aloud", model.reader.pack, model.reader::switch,
                off = "Reads what is on the screen of a terminal. The text stays on the phone.", what = "the voices",
                ready = "In a terminal, tap the three dots, then Read. Switching this off deletes the voices.",
            )
            if (model.reader.pack.state !is Pack.State.Off) Column(Modifier.selectableGroup()) {
                for (voice in Voice.entries) RadioRow(voice.label, voice == model.reader.voice) { model.reader.choose(voice) }
            }
            Header("Theme")
            Column(Modifier.selectableGroup()) {
                for (theme in Theme.entries) RadioRow(theme.label, theme == model.theme) { model.choose(theme) }
            }
        }
    }
}

@Composable
private fun RadioRow(label: String, chosen: Boolean, choose: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = choose).heightIn(min = 48.dp).padding(horizontal = 16.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RadioButton(chosen, null)
    Text(label, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun SwitchRow(title: String, about: String, on: Boolean, switch: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = switch).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(about, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    Switch(on, null)
}

/** Switches something on that needs [pack]. Says [off] and [what] it downloads, or what to do when it is [ready]. */
@Composable
private fun PackRow(title: String, pack: Pack, switch: (Boolean) -> Unit, off: String, what: String, ready: String) {
    val state = pack.state
    val on = state !is Pack.State.Off
    val size = pack.size / 1_000_000
    val about = when (state) {
        is Pack.State.Off -> "$off " +
            if (state.part > 0) "The download stopped at ${state.part / 1_000_000} of $size MB. Switch it on to go on." else "Downloads $what, of $size MB."
        is Pack.State.Loading -> "Downloading: ${state.done / 1_000_000} of $size MB"
        Pack.State.Unpacking -> "Unpacking. This can take a few minutes."
        Pack.State.Ready -> ready
    }
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = switch).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (pack.trouble.isNotEmpty()) Text(pack.trouble, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Text(about, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(on, null)
    }
}

@Composable
private fun SpeechRow(dictation: Dictation, speech: Speech) {
    val chosen = speech == dictation.chosen
    val here = if (dictation.pack(speech).state == Pack.State.Ready) "Downloaded." else "${speech.size / 1_000_000} MB."
    Row(
        Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton) { dictation.choose(speech) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        RadioButton(chosen, null)
        Column(Modifier.weight(1f)) {
            Text(speech.label, style = MaterialTheme.typography.bodyLarge)
            Text("${speech.about} $here", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun KeyRow(key: PhoneKey, users: List<Seen>, open: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Open", onClick = open).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Icon(painterResource(R.drawable.key), null, Modifier.size(22.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(key.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        for (text in listOf(words(key), if (users.isEmpty()) "Not used" else "Used for ${users.joinToString(" and ") { it.connection.label }}")) Text(
            text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConnectionRow(one: Seen, switch: (Boolean) -> Unit, edit: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "Change", onClick = edit).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    val saved = one.connection.saved
    Column(Modifier.weight(1f)) {
        Text(saved.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        for (text in listOf(saved.address, if (saved.on) words(one.link) else "Switched off")) Text(
            text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Switch(saved.on, switch, Modifier.semantics { contentDescription = "Use ${saved.label}" })
}
