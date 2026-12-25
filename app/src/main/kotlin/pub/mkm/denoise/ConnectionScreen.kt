package pub.mkm.denoise

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.connectbot.sshlib.KeyFingerprint

/** How a connection is doing, in words. */
fun words(link: Link) = when (link) {
    is Link.On -> "Connected"
    Link.Locked -> "Waits until you unlock the phone's key"
    Link.Connecting -> "Connecting…"
    Link.Off -> "Not connected"
}

/**
 * Adds a connection, or changes [one]. [back] is null when there is nothing to go back to: denoise
 * can't do anything without a connection. [added] is called with a new one, and [openKey] with a
 * key that the machine has to get to know first.
 */
@Composable
fun ConnectionScreen(
    model: Model, one: Seen?, all: List<Seen>, askLocal: () -> Unit, settings: () -> Unit, openKey: (PhoneKey) -> Unit, added: (Connection) -> Unit, back: (() -> Unit)?,
) {
    val context = LocalContext.current
    val saved = one?.connection?.saved
    var address by rememberSaveable { mutableStateOf(saved?.address.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var removing by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf(false) }
    if (back != null) BackHandler(onBack = back)

    val parsed = Address.parse(address.trim())
    val twin = all.find { it.connection.id != saved?.id && parsed != null && Address.parse(it.connection.saved.address) == parsed }
    // A new one gets the key that the first connection has, unless the user wants another.
    var chosen by rememberSaveable { mutableStateOf(all.firstOrNull()?.connection?.saved?.key ?: KeyNote.FIRST) }
    val key = if (saved != null) model.sshKey(saved.key) else model.sshKey(chosen) ?: model.sshKeys.firstOrNull()
    if (one != null) LaunchedEffect(one.link is Link.On, one.connection.saved.key, model.sshKeys.size) {
        if (one.connection.saved.on) for (other in model.sshKeys) if (other.id != one.connection.saved.key) one.connection.ask(other)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) TextButton(back, Modifier.semantics { contentDescription = "Back" }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
            Text(
                if (back == null) "Connect to your Mac" else saved?.label ?: "New connection",
                Modifier.weight(1f).padding(start = if (back == null) 16.dp else 0.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            )
            if (back == null) Menu("Settings" to settings)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("user@host, or user@host:port") }, singleLine = true)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name, if you want another than the host's") }, singleLine = true)
            when {
                twin != null -> Text("${twin.connection.label} already has this address.")
                address.isNotBlank() && parsed == null -> Text("Write the address as user@host.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val new = Saved(saved?.id ?: Saved.newId(all.map { it.connection.saved }), name.trim(), address.trim(), saved?.on ?: true, saved?.key ?: key?.id ?: KeyNote.FIRST)
                Button({
                    val connection = model.save(new)
                    if (saved == null) added(connection)
                }, enabled = parsed != null && twin == null && key != null && new != saved) { Text(if (saved == null) "Connect" else "Save") }
                if (one != null && saved?.on == true) {
                    if (one.link == Link.Off) TextButton(one.connection::connect) { Text("Connect") }
                    else TextButton(one.connection::pause) { Text("Disconnect") }
                }
            }
            if (one != null) Text(listOf(if (one.connection.saved.on) "${words(one.link)}." else "Switched off.", one.connection.problem).filter { it.isNotEmpty() }.joinToString(" "))
            if (model.problem.isNotEmpty()) Text(model.problem)
            one?.connection?.stranger?.takeIf { it.changed }?.let { TextButton({ replacing = true }) { Text("Look at the new host key…") } }
            if (one?.connection?.unreachable == true && context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
                Text("If it is on this Wi-Fi network and you don't use Tailscale, Android wants your permission first.")
                Button(askLocal) { Text("Allow the local network") }
            }
            if (model.sshKeys.size > 1) Column(Modifier.selectableGroup()) {
                Text("SSH key", Modifier.semantics { heading() }, MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                for (other in model.sshKeys) KeyChoice(other, other.id == key?.id, one) {
                    when {
                        one == null -> chosen = other.id
                        other.id == key?.id -> {}
                        one.connection.access[other.id] == Access.YES -> one.connection.take(other)
                        else -> openKey(other)
                    }
                }
            }
            if (key != null && one?.link !is Link.On) {
                Text("It needs this line in ~/.ssh/authorized_keys:")
                Text(key.line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                TextButton({ copyLine(context, model, key) }) { Text("Copy key") }
            }
            if (one != null) TextButton({ removing = true }) { Text("Remove this connection…", color = MaterialTheme.colorScheme.error) }
        }
    }

    if (one == null) return
    if (removing) AlertDialog(
        { removing = false },
        {
            TextButton({
                removing = false
                back?.invoke()
                model.remove(one.connection)
            }) { Text("Remove") }
        },
        dismissButton = { TextButton({ removing = false }) { Text("Cancel") } },
        title = { Text("Remove ${one.connection.label}?") },
        text = { Text("denoise forgets its address and host key. Nothing changes on the machine itself.") },
    )
    val stranger = one.connection.stranger
    if (replacing && stranger != null) AlertDialog(
        { replacing = false },
        {
            TextButton({
                replacing = false
                one.connection.trust()
            }) { Text("Trust the new key") }
        },
        dismissButton = { TextButton({ replacing = false }) { Text("Cancel") } },
        title = { Text("The host key of ${one.connection.label} changed") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text("That is normal after a reinstall, or when another SSH server took over the port. Otherwise someone may be pretending to be it. Only go on if this is its key:")
                Fingerprint(stranger)
            }
        },
    )
}

/** A [key] that a connection can use. [one] is that connection, or null for a new one. */
@Composable
private fun KeyChoice(key: PhoneKey, on: Boolean, one: Seen?, choose: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = choose).heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RadioButton(on, null)
    Column(Modifier.weight(1f)) {
        Text(key.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val unknown = !on && one?.connection?.access?.get(key.id) in listOf(Access.NO, Access.ELSEWHERE)
        Text(
            words(key) + if (unknown) ". Not known here yet" else "", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Asks whether a machine that denoise sees for the first time is the right one. */
@Composable
fun StrangerDialog(connection: Connection, stranger: HostKeyException) = AlertDialog(
    connection::distrust,
    { TextButton(connection::trust) { Text("Yes, trust this key") } },
    dismissButton = { TextButton(connection::distrust) { Text("No") } },
    title = { Text("Is this ${connection.label}?") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            Text("This is the first connection to ${connection.saved.address}. Its host key is:")
            Fingerprint(stranger)
        }
    },
)

@Composable
private fun Fingerprint(stranger: HostKeyException) =
    Text("${stranger.key.type}\n${KeyFingerprint.sha256(stranger.key.encoded)}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
