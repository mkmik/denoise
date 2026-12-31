package pub.mkm.denoise

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** How large the file at [path] is, on the Mac or, [via] it, on a Host. Null if it is no file, or the user may not read it. */
suspend fun Mac.size(path: String, via: String? = null): Long? =
    Mac.quote(path).let { run("[ -f $it ] && [ -r $it ] && wc -c < $it", via) }?.toLong()

/** Copies the file at [path] to the phone's Downloads. Goes on when the user uses another app. */
class Download(private val resolver: ContentResolver, private val mac: Mac, private val via: String?, val path: String) {
    sealed interface State {
        data class Loading(val done: Long) : State
        data class Saved(val file: Uri, val type: String) : State
        data class Failed(val why: String) : State
    }

    var state by mutableStateOf<State>(State.Loading(0))
        private set
    var size by mutableLongStateOf(0)
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    init {
        scope.launch {
            try {
                size = mac.size(path, via) ?: throw IOException("There is no such file, or you may not read it.")
                state = save()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "download", e)
                state = State.Failed(e.message ?: e.toString())
            }
        }
    }

    fun cancel() = scope.cancel()

    private suspend fun save(): State {
        val name = path.substringAfterLast('/')
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        return withContext(Dispatchers.IO) {
            // Other apps don't see it until it is complete.
            val file = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, type)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }) ?: throw IOException("Android can't make a new file")
            var complete = false
            try {
                var done = 0L
                val all = (resolver.openOutputStream(file) ?: throw IOException("Android can't write the file")).use { out ->
                    mac.read("cat < ${Mac.quote(path)}", via) {
                        out.write(it)
                        done += it.size
                        state = State.Loading(done)
                    }
                }
                if (!all) throw IOException("The download stopped. Is the connection gone?")
                resolver.update(file, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                complete = true
            } finally {
                if (!complete) resolver.delete(file, null, null)
            }
            State.Saved(file, type)
        }
    }
}

private fun size(bytes: Long) = if (bytes < 1_000_000) "${(bytes + 999) / 1000} kB" else "${bytes / 1_000_000} MB"

/** Shows how far it is. [open] opens the file in another app. */
@Composable
fun DownloadDialog(download: Download, open: (Uri, String) -> Unit, close: () -> Unit) {
    val state = download.state
    val leave = {
        download.cancel()
        close()
    }
    AlertDialog(
        // A tap next to it must not throw away half a download.
        { if (state !is Download.State.Loading) leave() },
        confirmButton = {
            if (state is Download.State.Saved) TextButton({
                open(state.file, state.type)
                leave()
            }) { Text("Open") }
        },
        dismissButton = { TextButton(leave) { Text(if (state is Download.State.Loading) "Cancel" else "Close") } },
        title = {
            Text(when (state) {
                is Download.State.Loading -> "Downloading…"
                is Download.State.Saved -> "It is in Downloads"
                is Download.State.Failed -> "Can't download this"
            })
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(download.path, fontFamily = FontFamily.Monospace)
                when (state) {
                    is Download.State.Saved -> Text(size(download.size))
                    is Download.State.Loading -> {
                        LinearProgressIndicator({ if (download.size == 0L) 0f else (state.done.toFloat() / download.size).coerceAtMost(1f) }, Modifier.fillMaxWidth())
                        Text("${size(state.done)} of ${size(download.size)}")
                    }
                    is Download.State.Failed -> Text(state.why)
                }
            }
        },
    )
}
