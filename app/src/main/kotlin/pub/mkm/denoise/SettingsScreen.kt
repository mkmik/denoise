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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The app's settings. A choice counts at once, so there is nothing to save. */
@Composable
fun SettingsScreen(model: Model, all: List<Seen>, edit: (Connection?) -> Unit, chooseText: () -> Unit, back: () -> Unit) {
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(back, Modifier.semantics { contentDescription = "Back" }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
            Text("Settings", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Header("Connections")
            for (one in all) ConnectionRow(one, { model.save(one.connection.saved.copy(on = it)) }) { edit(one.connection) }
            TextButton({ edit(null) }, Modifier.padding(horizontal = 4.dp)) { Text("Add a connection…") }
            Header("Terminals")
            for ((name, now) in listOf("Font" to model.face.label, "Text size" to sizeText(model.font))) Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = "Change", onClick = chooseText).heightIn(min = 48.dp).padding(horizontal = 16.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(now, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Header("Theme")
            Column(Modifier.selectableGroup()) {
                for (theme in Theme.entries) Row(
                    Modifier.fillMaxWidth().selectable(theme == model.theme, role = Role.RadioButton) { model.choose(theme) }
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    RadioButton(theme == model.theme, null)
                    Text(theme.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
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
