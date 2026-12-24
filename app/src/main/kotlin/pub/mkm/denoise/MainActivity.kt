package pub.mkm.denoise

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val model by lazy { (application as App).model }

    /** The Space on screen, or null for the tree. */
    private var space by mutableStateOf<String?>(null)

    /** The Space that was on screen last, to find it in the tree again. */
    private var last by mutableStateOf<String?>(null)

    /** Whether the user got to [last] by another way than the tree, which may have to scroll there. */
    private var seek = false

    /** The tab to show next in [space]. */
    private var tab by mutableStateOf<String?>(null)
    private var link by mutableStateOf<String?>(null)
    private var settings by mutableStateOf(false)
    private var prompt: CancellationSignal? = null

    private val askAlerts = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) alerts(true) else model.problem = "Android doesn't let denoise show notifications. You can change that in Settings."
    }
    // Once it may, the notification that says we are connected has to be posted again.
    private val askNotes = registerForActivityResult(RequestPermission()) { granted -> if (granted && model.link.value != Model.Link.Off) LinkService.start(this) }
    private val askLocal = registerForActivityResult(RequestPermission()) { granted -> if (granted) model.connect(model.address) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dress(model.theme)
        if (savedInstanceState == null) follow(intent)
        else {
            space = savedInstanceState.getString(Alerts.SPACE)
            last = savedInstanceState.getString(LAST)
            tab = savedInstanceState.getString(Alerts.TAB_ID)
            settings = savedInstanceState.getBoolean(SETTINGS)
        }
        setContent {
            val theme = model.theme
            LaunchedEffect(theme) { dress(theme) }
            // Android's own date pickers take their colors from here, and web pages whether to be light or dark.
            val context = remember(theme) {
                ContextThemeWrapper(this, if (theme.light) android.R.style.Theme_DeviceDefault_Light_NoActionBar else android.R.style.Theme_DeviceDefault_NoActionBar)
            }
            CompositionLocalProvider(LocalTheme provides theme, LocalContext provides context) {
                MaterialTheme(theme.colors) {
                    Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding().imePadding()) { Content() } }
                }
            }
        }
    }

    /** Makes what is around our own screen go with [theme]: the clock and the icons next to it, and what is behind the keyboard. */
    private fun dress(theme: Theme) {
        val bars = if (theme.light) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT) else SystemBarStyle.dark(Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        window.setBackgroundDrawable(ColorDrawable(theme.colors.background.toArgb()))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    /** Opens what a notification is about. */
    private fun follow(intent: Intent) {
        space = intent.getStringExtra(Alerts.SPACE) ?: return
        tab = intent.getStringExtra(Alerts.TAB_ID)
        settings = false
        seek = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(Alerts.SPACE, space)
        outState.putString(Alerts.TAB_ID, tab)
        outState.putString(LAST, last)
        outState.putBoolean(SETTINGS, settings)
    }

    override fun onStart() {
        super.onStart()
        // The user may be back from setting a screen lock.
        if (model.key == null) model.loadKey()
        model.visible.value = true
    }

    override fun onStop() {
        super.onStop()
        model.visible.value = false
    }

    @Composable
    private fun Content() {
        val state by model.link.collectAsState()
        val world by model.world.collectAsState()
        val visible by model.visible.collectAsState()
        // Asks once by itself each time. After a refusal it takes a tap on Unlock.
        var asked by remember { mutableStateOf(false) }
        LaunchedEffect(state, visible) {
            if (state != Model.Link.Locked) asked = false
            else if (visible && !asked) {
                asked = true
                unlock()
            }
        }
        LaunchedEffect(state is Model.Link.On) {
            if (state is Model.Link.On && !mayNotify() && model.mayAsk()) askNotes.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        LaunchedEffect(space) { space?.let { last = it } }
        // Out here, the tree keeps its place and its folds while a Space is on screen.
        val tree = rememberLazyListState()
        val folds = remember { mutableStateMapOf<String, Boolean>() }
        link?.let { Link(it, state as? Model.Link.On, world) }
        if (settings) return SettingsScreen(model) { settings = false }
        if (!world.loaded && (state == Model.Link.Off || state == Model.Link.Connecting && model.problem.isNotEmpty())) return Setup(state)
        val now = space?.let { world.spaces[it] }
        if (space != null && (now != null || !world.loaded)) {
            if (now == null) return Column { Banner(model, state, ::unlock) }
            // Keeps no state from one Space to the next.
            key(now.id) {
                SpaceScreen(model, world, state, now, tab, { tab = null }, visible, ::unlock, { space = null }, { to, at ->
                    open(to, at)
                    seek = true
                }, ::openTab) { link = it }
            }
        } else SpacesScreen(model, world, state, tree, folds, last, { seek.also { seek = false } }, ::unlock, ::alerts, { settings = true }, ::open)
    }

    private fun open(to: Space, at: Tab?) {
        space = to.id
        tab = at?.id
    }

    private fun openTab(id: String) {
        // A tab that was just made isn't in the world yet. It is in the Space on screen.
        model.world.value.tabs[id]?.let {
            space = "${it.ns}/${it.space}"
            seek = true
        }
        tab = id
    }

    private fun alerts(on: Boolean) {
        if (on && !mayNotify()) return askAlerts.launch(Manifest.permission.POST_NOTIFICATIONS)
        model.switchAlerts(on)
    }

    private fun mayNotify() = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Asks before opening a link: what a program writes in a terminal is not to be trusted. */
    @Composable
    private fun Link(url: String, on: Model.Link.On?, world: World) {
        val uri = Uri.parse(url)
        val here = space?.let { world.spaces[it] }
        // Another app on the phone can't reach the Mac's localhost. A web tab can.
        val onMac = uri.scheme == "file" || isLocal(uri.host)
        val ok = if (onMac) here != null && on != null else uri.scheme in listOf("http", "https", "mailto")
        AlertDialog(
            { link = null },
            {
                TextButton({
                    link = null
                    if (onMac) model.act { openTab(it.dennet.newWeb(model.world.value, here!!, url)) }
                    else runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }.onFailure { model.problem = "No app can open $url" }
                }, enabled = ok) { Text(if (onMac) "Open as a new tab" else "Open") }
            },
            dismissButton = { TextButton({ link = null }) { Text("Cancel") } },
            title = { Text(if (ok) "Open this link?" else "denoise doesn't open links like this") },
            text = { Text(url, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace) },
        )
    }

    @Composable
    private fun Setup(state: Model.Link) {
        var address by remember { mutableStateOf(model.address) }
        val key = model.key
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Connect to your Mac", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Menu("Settings" to { settings = true })
            }
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("user@host, or user@host:port") }, singleLine = true)
            if (key != null) {
                Text("Add this line to ~/.ssh/authorized_keys on the Mac:")
                Text(key.line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({
                        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SSH key", key.line))
                    }) { Text("Copy key") }
                    Button({ model.connect(address.trim()) }) { Text("Connect") }
                    if (state == Model.Link.Connecting) TextButton(model::disconnect) { Text("Stop") }
                }
            }
            if (state == Model.Link.Connecting) Text("Connecting…")
            Text(model.problem)
            if (model.unreachable && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
                Text("If the Mac is on this Wi-Fi network and you don't use Tailscale, Android wants your permission first.")
                Button({ askLocal.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }) { Text("Allow the local network") }
            }
            if (model.untrusted != null && address.trim() == model.address) Button(model::trust) { Text("Yes, trust this key") }
        }
    }

    private fun unlock() {
        prompt?.cancel()
        val signal = CancellationSignal().also { prompt = it }
        BiometricPrompt.Builder(this)
            .setTitle("Unlock the SSH key")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = model.unlocked()
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    if (!signal.isCanceled) model.problem = message.toString()
                }
            })
    }

    private companion object {
        const val SETTINGS = "settings"
        const val LAST = "last"
    }
}
