package pub.mkm.denoise

import android.content.ClipData
import android.content.ClipboardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.connectbot.sshlib.KeyFingerprint
import org.connectbot.sshlib.PublicKey
import java.io.IOException
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** M0: one bare screen to connect, list the Spaces and look at one terminal. M1 replaces it. */
class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("mac", MODE_PRIVATE) }
    private var key by mutableStateOf<PhoneKey?>(null)
    private var status by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var untrusted by mutableStateOf<PublicKey?>(null)
    private var mac by mutableStateOf<Mac?>(null)
    private var rows by mutableStateOf<List<Line>>(emptyList())
    private var open by mutableStateOf<Line?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        loadKey()
        setContent {
            MaterialTheme(darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().padding(8.dp), Arrangement.spacedBy(8.dp)) {
                        val m = mac
                        val o = open
                        when {
                            m == null -> Setup()
                            o == null -> Spaces()
                            else -> Terminal(m, o)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The user may be back from setting a screen lock.
        if (key == null) loadKey()
    }

    private fun loadKey() {
        try {
            key = PhoneKey.load()
            status = ""
        } catch (e: Exception) {
            Log.e(TAG, "key", e)
            status = "Can't make a key. The phone needs a screen lock. (${e.message})"
        }
    }

    @Composable
    private fun Setup() {
        var address by remember { mutableStateOf(prefs.getString(ADDRESS, "")!!) }
        val key = key
        OutlinedTextField(
            address, { address = it; untrusted = null },
            Modifier.fillMaxWidth(), label = { Text("user@host, or user@host:port") }, singleLine = true,
        )
        if (key != null) {
            Text("Add this line to ~/.ssh/authorized_keys on the Mac:")
            Text(key.line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SSH key", key.line))
                }) { Text("Copy key") }
                Button({ connect(address.trim(), key) }, enabled = !busy) { Text("Connect") }
            }
        }
        Text(status)
        untrusted?.let { host ->
            Button({
                prefs.edit { putString(HOST_KEY + address.trim(), "${host.type} ${Base64.getEncoder().encodeToString(host.encoded)}") }
                untrusted = null
                key?.let { connect(address.trim(), it) }
            }) { Text("Yes, trust this key") }
        }
    }

    private fun connect(address: String, key: PhoneKey) {
        val match = Regex("([^@\\s]+)@([^@:\\s]+)(?::(\\d{1,5}))?").matchEntire(address)
        val port = match?.groupValues?.get(3)?.ifEmpty { "22" }?.toInt()
        if (match == null || port !in 1..65535) {
            status = "Write the address as user@host"
            return
        }
        val (user, host) = match.destructured
        prefs.edit { putString(ADDRESS, address) }
        val trusted = prefs.getString(HOST_KEY + address, null)?.split(" ")?.let { (type, blob) -> PublicKey(type, Base64.getDecoder().decode(blob)) }
        busy = true
        status = "Connecting…"
        lifecycleScope.launch {
            var m: Mac? = null
            try {
                unlock()
                val t0 = SystemClock.elapsedRealtime()
                m = Mac.connect(user, host, port!!, key, trusted)
                val t1 = SystemClock.elapsedRealtime()
                rows = m.spaces()
                val t2 = SystemClock.elapsedRealtime()
                report("Connected in ${t1 - t0} ms, listed in ${t2 - t1} ms")
                mac = m
            } catch (e: HostKeyException) {
                val print = KeyFingerprint.sha256(e.key.encoded)
                if (e.changed) {
                    status = "Stopped: the Mac's host key changed. It is now\n$print\n" +
                        "Someone may be pretending to be your Mac. If you reinstalled it, clear denoise's app data."
                } else {
                    status = "First connection. Is this the Mac's host key (${e.key.type})?\n$print"
                    untrusted = e.key
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "connect", e)
                status = e.message ?: e.toString()
            } finally {
                if (mac == null) m?.disconnect()
                busy = false
            }
        }
    }

    /** Asks for fingerprint or screen lock, which lets the key sign for a minute. */
    private suspend fun unlock() = suspendCancellableCoroutine { c ->
        val cancel = CancellationSignal()
        c.invokeOnCancellation { cancel.cancel() }
        BiometricPrompt.Builder(this)
            .setTitle("Unlock the SSH key")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(cancel, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = c.resume(Unit)
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    if (c.isActive) c.resumeWithException(IOException("Not unlocked: $message"))
                }
            })
    }

    private fun disconnect(why: String) {
        val m = mac ?: return
        mac = null
        open = null
        status = why
        lifecycleScope.launch { m.disconnect() }
    }

    @Composable
    private fun Spaces() {
        BackHandler { disconnect("") }
        Text(status, style = MaterialTheme.typography.bodySmall)
        LazyColumn {
            items(rows) { row ->
                val line = row.title + if (row.state.isEmpty()) "" else "  [${row.state}]"
                val indent = Modifier.fillMaxWidth().padding(start = (row.depth * 16).dp)
                if (row.socket == null) {
                    Text(line, indent.padding(vertical = 4.dp))
                } else {
                    Text("› $line", indent.clickable { open = row }.padding(vertical = 10.dp), MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    @Composable
    private fun Terminal(mac: Mac, row: Line) {
        var vt by remember { mutableStateOf<Vt?>(null) }
        var drawn by remember { mutableIntStateOf(0) }
        BackHandler { open = null }
        LaunchedEffect(row) {
            val t0 = SystemClock.elapsedRealtime()
            status = "Opening…"
            try {
                val (lines, cols) = mac.size(row.pid)
                Vt(cols, lines).use { v ->
                    // Conflated: at most one draw per screen frame, however fast the output comes.
                    val changed = Channel<Unit>(Channel.CONFLATED)
                    val drawing = launch {
                        for (x in changed) {
                            withFrameNanos { }
                            val d0 = System.nanoTime()
                            val n = v.draw()
                            Log.d(TAG, "drew $n of $lines rows in ${(System.nanoTime() - d0) / 1000} µs")
                            drawn++
                        }
                    }
                    try {
                        channelFlow { mac.watch(row.socket!!, cols, lines) { send(it) } }.flowOn(Dispatchers.Default).collect { f ->
                            when (f.type) {
                                Den.OUTPUT -> {
                                    v.write(f.payload, Den.OFFSET_LEN)
                                    changed.trySend(Unit)
                                }
                                Den.SNAPSHOT -> {
                                    val w0 = System.nanoTime()
                                    v.write(f.payload, Den.OFFSET_LEN)
                                    val d0 = System.nanoTime()
                                    v.draw()
                                    drawn++
                                    vt = v
                                    report("${cols}x$lines, ${f.payload.size / 1024} KiB in ${SystemClock.elapsedRealtime() - t0} ms; " +
                                        "parsed in ${(d0 - w0) / 1000} µs, drawn in ${(System.nanoTime() - d0) / 1000} µs")
                                }
                            }
                        }
                        status = "The terminal closed"
                    } finally {
                        drawing.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "terminal", e)
                status = e.message ?: e.toString()
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall)
        vt?.let { v ->
            var zoom by remember { mutableFloatStateOf(1f) }
            var pan by remember { mutableStateOf(Offset.Zero) }
            val image = remember(v) { v.bitmap.asImageBitmap() }
            Canvas(
                Modifier.fillMaxSize().clipToBounds().pointerInput(v) {
                    detectTransformGestures { center, move, z, _ ->
                        val next = (zoom * z).coerceIn(1f, 8f)
                        pan = center - (center - pan) * (next / zoom) + move
                        zoom = next
                        val fit = size.width.toFloat() / v.bitmap.width * next
                        pan = Offset(
                            pan.x.coerceIn(minOf(0f, size.width - v.bitmap.width * fit), 0f),
                            pan.y.coerceIn(minOf(0f, size.height - v.bitmap.height * fit), 0f),
                        )
                    }
                },
            ) {
                drawn // The bitmap changes in place; reading this redraws it.
                val fit = size.width / v.bitmap.width * zoom
                withTransform({ translate(pan.x, pan.y); scale(fit, fit, Offset.Zero) }) {
                    drawImage(image)
                    if (v.cursor >= 0) drawRect(
                        Color.White.copy(alpha = 0.5f),
                        Offset((v.cursor % v.cols * v.cellW).toFloat(), (v.cursor / v.cols * v.cellH).toFloat()),
                        Size(v.cellW.toFloat(), v.cellH.toFloat()),
                    )
                }
            }
        }
    }

    private fun report(line: String) {
        status = line
        Log.i(TAG, line)
    }

    private companion object {
        const val TAG = "denoise"
        const val ADDRESS = "address"
        const val HOST_KEY = "hostkey "
    }
}
