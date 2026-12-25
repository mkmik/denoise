package pub.mkm.denoise

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Whether [key] asks for an unlock, in words. */
fun words(key: PhoneKey) = if (key.asks) "Asks for your fingerprint" else "Never asks for your fingerprint"

/** Puts the line of [key] on the clipboard. */
fun copyLine(context: Context, model: Model, key: PhoneKey) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SSH key", key.line))
    model.noteKey(key.id) { it.copy(copied = System.currentTimeMillis()) }
}

/** When something about a key happened, as [KeyNote] writes it down. */
internal fun whenText(time: Long?, now: ZonedDateTime = ZonedDateTime.now()): String {
    if (time == null) return "Not yet"
    if (time == KeyNote.UNKNOWN) return "Not known"
    val then = Instant.ofEpochMilli(time).atZone(now.zone)
    return if (then.toLocalDate() == now.toLocalDate()) "Today, ${DateTimeFormatter.ofPattern("HH:mm").format(then)}" else DateTimeFormatter.ofPattern("d MMMM yyyy").format(then)
}

/** The top of a page, with a way back. */
@Composable
fun Title(text: String, back: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    TextButton(back, Modifier.semantics { contentDescription = "Back" }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
    Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Makes a key, and says so with [made]. */
@Composable
fun NewKeyScreen(model: Model, made: (PhoneKey) -> Unit, back: () -> Unit) {
    BackHandler(onBack = back)
    var name by rememberSaveable { mutableStateOf(Build.MODEL) }
    var asks by rememberSaveable { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val twin = model.sshKeys.any { it.name == KeyNote.clean(name) }
    val small = MaterialTheme.typography.bodyMedium
    val pale = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize()) {
        Title("Make a key", back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
            if (twin) Text("There is a key with this name.", style = small)
            Row(
                Modifier.fillMaxWidth().toggleable(asks, role = Role.Switch) { asks = it }, Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Ask for my fingerprint", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (asks) "When denoise connects, unless you unlocked the phone in the last minute."
                        else "Never. Whoever has your phone unlocked can open a shell on your machines.",
                        color = pale, style = small,
                    )
                }
                Switch(asks, null)
            }
            Text("Android fixes this when it makes the key. To change it later, make another key.", color = pale, style = small)
            Button({
                try {
                    made(model.makeKey(name, asks))
                } catch (e: Exception) {
                    Log.e(TAG, "make key", e)
                    problem = "Android can't make this key. ${if (asks) "One that asks needs a screen lock. " else ""}(${e.message})"
                }
            }, enabled = name.isNotBlank() && !twin) { Text("Make the key") }
            if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error, style = small)
        }
    }
}

/** What there is to know about [key], where it works, and what to do with it. */
@Composable
fun KeyScreen(model: Model, all: List<Seen>, key: PhoneKey, back: () -> Unit) {
    BackHandler(onBack = back)
    val context = LocalContext.current
    var deleting by remember { mutableStateOf(false) }
    // Again when a connection comes or goes: that can change the answer.
    LaunchedEffect(all.map { (it.link is Link.On) to it.connection.saved.key }) {
        for (one in all) if (one.connection.saved.on && one.connection.saved.key != key.id) one.connection.ask(key)
    }
    Column(Modifier.fillMaxSize()) {
        Title(key.name, back)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for ((name, text) in listOf(
                "Unlock" to words(key), "Made" to whenText(key.made), "Last used" to whenText(key.note.used), "Copied" to whenText(key.note.copied),
            )) Row(Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
                Text(name, Modifier.width(104.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            if (all.isNotEmpty()) Header("Where it works")
            for (one in all) Machine(model, one, key)
            Header("Public key")
            Text(key.line, Modifier.padding(horizontal = 16.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.padding(horizontal = 4.dp)) {
                TextButton({ copyLine(context, model, key) }) { Text("Copy") }
                TextButton({
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, key.line), null))
                }) { Text("Share…") }
            }
            TextButton({ deleting = true }, Modifier.padding(horizontal = 4.dp)) { Text("Delete this key…", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (deleting) DeleteDialog(model, all, key) { gone ->
        deleting = false
        if (gone) back()
    }
}

/** What the machine of [one] thinks of [key], and what to do about it. */
@Composable
private fun Machine(model: Model, one: Seen, key: PhoneKey) {
    val connection = one.connection
    val saved = connection.saved
    val access = connection.access[key.id]
    val inUse = saved.key == key.id
    val (text, button) = when {
        inUse -> "In use" to null
        !saved.on -> "Switched off" to null
        access == null || access == Access.ASKING -> "Asking it…" to null
        access == Access.YES -> "Works here. It uses ${model.sshKey(saved.key)?.name ?: "none"} now." to "Use it"
        access == Access.NO && one.link is Link.On -> "Not known here yet" to "Add and use"
        access == Access.NO -> "Not known here yet. Connect to it to add the key, or copy the line." to "Check again"
        access == Access.ELSEWHERE -> "Still refused. Its keys are managed elsewhere: copy the line and add it there." to "Check again"
        else -> "It doesn't answer." to "Check again"
    }
    val works = inUse || access == Access.YES
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(
            painterResource(if (works) R.drawable.yes else R.drawable.no), if (works) "Works" else "Doesn't work", Modifier.size(20.dp),
            if (works) LocalTheme.current.tones.done else MaterialTheme.colorScheme.outline,
        )
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(saved.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        if (button != null) TextButton({ if (button == "Check again") connection.ask(key, again = true) else connection.take(key) }) { Text(button) }
    }
}

/** Asks whether to delete [key], and where to delete its line, too. [done] says whether it is gone. */
@Composable
private fun DeleteDialog(model: Model, all: List<Seen>, key: PhoneKey, done: (Boolean) -> Unit) {
    val users = all.filter { it.connection.saved.key == key.id }.joinToString(" and ") { it.connection.label }
    // The connections to the machines that have it in their file.
    var listed by remember { mutableStateOf(emptyList<Connection>()) }
    var clean by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        if (users.isEmpty()) for (one in all) {
            val mac = (one.link as? Link.On)?.mac ?: continue
            try {
                if (mac.lists(key.public)) listed += one.connection
            } catch (e: IOException) {
                Log.w(TAG, "look for ${key.name} on ${one.connection.label}", e)
            }
        }
    }
    AlertDialog(
        { done(false) },
        {
            if (users.isEmpty()) TextButton({
                if (clean) for (connection in listed) connection.act {
                    if (!it.mac.forbid(key.public)) throw IOException("The key ${key.name} is still in ~/.ssh/authorized_keys. It is gone from the phone, so nobody can use it.")
                }
                model.deleteKey(key)
                done(true)
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton({ done(false) }) { Text(if (users.isEmpty()) "Cancel" else "OK") } },
        title = { Text(if (users.isEmpty()) "Delete ${key.name}?" else "${key.name} is in use") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(if (users.isEmpty()) "No connection uses it. You will not get it back." else "Switch $users to another key first.")
                if (listed.isNotEmpty()) Row(
                    Modifier.fillMaxWidth().toggleable(clean, role = Role.Checkbox) { clean = it }.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Checkbox(clean, null)
                    Text("Also delete its line on ${listed.joinToString(" and ") { it.label }}")
                }
            }
        },
    )
}
