package pub.mkm.denoise

import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The app's settings. A choice counts at once, so there is nothing to save. */
@Composable
fun SettingsScreen(model: Model, back: () -> Unit) {
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(back, Modifier.semantics { contentDescription = "Back" }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
            Text("Settings", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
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
