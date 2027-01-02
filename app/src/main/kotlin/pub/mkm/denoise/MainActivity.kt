package pub.mkm.denoise

import android.Manifest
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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily

class MainActivity : ComponentActivity() {
    private val model by lazy { (application as App).model }

    /** The [Seen.place] of the Space on screen, or null for the tree. */
    private var space by mutableStateOf<String?>(null)

    /** The Space that was on screen last, to find it in the tree again. */
    private var last by mutableStateOf<String?>(null)

    /** Whether the user got to [last] by another way than the tree, which may have to scroll there. */
    private var seek = false

    /** The tab to show next in [space]. */
    private var tab by mutableStateOf<String?>(null)
    private var link by mutableStateOf<String?>(null)
    private var settings by mutableStateOf(false)

    /** The ids of the changes on the page "What's New", or null when it isn't on screen. */
    private var news by mutableStateOf<List<String>?>(null)

    /** Whether the user is choosing the size of the letters in terminals, and their font. */
    private var sizing by mutableStateOf(false)

    /** The id of the connection whose settings are on screen, [NEW] for a new one, or null. */
    private var editing by mutableStateOf<String?>(null)

    /** The id of the connection that was just added. Its Spaces come on screen when it works. */
    private var added by mutableStateOf<String?>(null)

    /** The id of the SSH key that is on screen, [NEW] to make one, or null. */
    private var sshKey by mutableStateOf<String?>(null)
    private var prompt: CancellationSignal? = null

    private val askAlerts = registerForActivityResult(RequestPermission()) { granted ->
        if (granted) alerts(true) else model.problem = "Android doesn't let denoise show notifications. You can change that in Settings."
    }
    // Once it may, the notification that says we are connected has to be posted again.
    private val askNotes = registerForActivityResult(RequestPermission()) { granted -> if (granted && model.connections.value.any { it.link.value != Link.Off }) LinkService.start(this) }
    private val pickFont = registerForActivityResult(OpenDocument()) { if (it != null) model.takeFace(it) }
    private val askLocal = registerForActivityResult(RequestPermission()) { granted -> if (granted) model.kick() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dress(model.theme)
        if (savedInstanceState == null) follow(intent)
        else {
            space = savedInstanceState.getString(Alerts.SPACE)
            last = savedInstanceState.getString(LAST)
            tab = savedInstanceState.getString(Alerts.TAB_ID)
            settings = savedInstanceState.getBoolean(SETTINGS)
            news = savedInstanceState.getStringArrayList(NEWS)
            sizing = savedInstanceState.getBoolean(SIZING)
            editing = savedInstanceState.getString(EDITING)
            added = savedInstanceState.getString(ADDED)
            sshKey = savedInstanceState.getString(SSH_KEY)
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
                    Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding().imePadding()) {
                        Content()
                        if (sizing && !settings && news == null && editing == null) TextPanel(
                            model, space == null, Modifier.align(Alignment.TopCenter), { pickFont.launch(arrayOf("*/*")) },
                        ) {
                            sizing = false
                            model.faceProblem = ""
                        }
                    } }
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
        val connection = intent.getStringExtra(Alerts.CONNECTION) ?: return
        space = "$connection ${intent.getStringExtra(Alerts.SPACE)}"
        tab = intent.getStringExtra(Alerts.TAB_ID)
        settings = false
        news = null
        sizing = false
        editing = null
        sshKey = null
        seek = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(Alerts.SPACE, space)
        outState.putString(Alerts.TAB_ID, tab)
        outState.putString(LAST, last)
        outState.putBoolean(SETTINGS, settings)
        outState.putStringArrayList(NEWS, news?.let(::ArrayList))
        outState.putBoolean(SIZING, sizing)
        outState.putString(EDITING, editing)
        outState.putString(ADDED, added)
        outState.putString(SSH_KEY, sshKey)
    }

    override fun onStart() {
        super.onStart()
        // Something went wrong. Maybe it doesn't now.
        if (model.sshKeys.isEmpty()) model.loadKeys()
        model.visible.value = true
    }

    override fun onStop() {
        super.onStop()
        model.visible.value = false
    }

    @Composable
    private fun Content() {
        val connections by model.connections.collectAsState()
        val all = connections.map { key(it.id) { Seen(it, it.world.collectAsState().value, it.link.collectAsState().value) } }
        val visible by model.visible.collectAsState()
        val locked = all.any { it.link == Link.Locked }
        // Asks once by itself each time. After a refusal it takes a tap on Unlock.
        var asked by remember { mutableStateOf(false) }
        LaunchedEffect(locked, visible) {
            if (!locked) asked = false
            else if (visible && !asked) {
                asked = true
                unlock()
            }
        }
        val connected = all.any { it.link is Link.On }
        LaunchedEffect(connected) {
            if (connected && !mayNotify() && model.mayAsk()) askNotes.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val works = all.any { it.connection.id == added && it.world.loaded }
        LaunchedEffect(works) {
            if (!works) return@LaunchedEffect
            if (editing == added) {
                editing = null
                settings = false
            }
            added = null
        }
        LaunchedEffect(space) { space?.let { last = it } }
        // Out here, the tree keeps its place while a Space is on screen.
        val tree = rememberLazyListState()
        // A Space keeps its tab and an unsent message while the settings are on screen, but not once the user leaves it.
        val kept = rememberSaveableStateHolder()
        val place = space
        DisposableEffect(place) { onDispose { if (place != null) kept.removeState(place) } }

        // A place is the id of a connection, and that of a Space there.
        val here = place?.let { at -> all.find { it.connection.id == at.substringBefore(' ') } }
        val now = here?.world?.spaces?.get(place?.substringAfter(' '))
        link?.let { OpenLink(it, here, now) }
        model.download?.let { DownloadDialog(it, ::openFile) { model.download = null } }
        all.firstNotNullOfOrNull { on -> on.connection.stranger?.takeIf { !it.changed }?.let { on.connection to it } }
            ?.let { (connection, stranger) -> StrangerDialog(connection, stranger) }

        val edited = all.find { it.connection.id == editing }
        val opened = sshKey?.let(model::sshKey)
        when {
            sshKey == NEW -> NewKeyScreen(model, { sshKey = it.id }) { sshKey = null }
            opened != null -> KeyScreen(model, all, opened) { sshKey = null }
            editing == NEW || edited != null -> key(editing) { Edit(edited, all) { editing = null } }
            settings -> SettingsScreen(model, all, { editing = it?.id ?: NEW }, { sshKey = it?.id ?: NEW }, ::chooseText) { settings = false }
            news != null -> NewsScreen(model.changes.filter { it.id in news.orEmpty() }) { news = null }
            all.isEmpty() -> Edit(null, all, null)
            here != null && (now != null || !here.world.loaded) -> {
                val details = { editing = here.connection.id }
                if (now == null) return Column {
                    BackHandler { space = null }
                    Banner(here.connection, here.link, ::unlock, details)
                }
                // Keeps no state from one Space to the next.
                key(place) {
                    kept.SaveableStateProvider(place!!) {
                        SpaceScreen(model, here.connection, here.world, here.link, now, tab, { tab = null }, visible, sizing, ::unlock, details, { settings = true }, { space = null }, { to, at ->
                            open(here.connection, to, at)
                            seek = true
                        }, { openTab(here.connection, it) }) { link = it }
                    }
                }
            }
            else -> SpacesScreen(model, all, tree, last, { seek.also { seek = false } }, ::unlock, ::alerts, { settings = true }, { news = model.takeNews() }, { editing = it.id }, ::open) { on, to ->
                open(on, to, null)
                seek = true
            }
        }
    }

    @Composable
    private fun Edit(one: Seen?, all: List<Seen>, back: (() -> Unit)?) = ConnectionScreen(
        model, one, all, { askLocal.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }, { settings = true }, { sshKey = it.id },
        {
            added = it.id
            editing = it.id
        }, back,
    )

    /** Leaves the settings for the terminal that the user interacted with last, because there you see what a choice does. */
    private fun chooseText() {
        settings = false
        sizing = true
        val (connection, id) = model.terminals.last ?: return
        val on = model.connections.value.find { it.id == connection } ?: return
        val world = on.world.value
        if (on.link.value is Link.On && model.interacts(connection, id) && world.tabs[id]?.let(world::session)?.running == true) openTab(on, id)
    }

    private fun open(on: Connection, to: Space, at: Tab?) {
        space = "${on.id} ${to.id}"
        tab = at?.id
    }

    private fun openTab(on: Connection, id: String) {
        // A tab that was just made isn't in the world yet. It is in the Space on screen.
        on.world.value.tabs[id]?.let {
            space = "${on.id} ${it.ns}/${it.space}"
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
    private fun OpenLink(url: String, on: Seen?, here: Space?) {
        val uri = Uri.parse(url)
        // Another app on the phone can't reach the Mac's localhost. A web tab can.
        val onMac = uri.scheme == "file" || isLocal(uri.host)
        val ok = if (onMac) here != null && on?.link is Link.On else uri.scheme in listOf("http", "https", "mailto")
        AlertDialog(
            { link = null },
            {
                val path = uri.path.takeIf { uri.scheme == "file" }
                if (path != null) TextButton({
                    link = null
                    on!!.connection.run { act { model.download = Download(contentResolver, it.mac, world.value.ssh(here!!.ns), path) } }
                }, enabled = ok) { Text("Download") }
                TextButton({
                    link = null
                    if (onMac) on!!.connection.run { act { openTab(this, it.dennet.newWeb(world.value, here!!, url)) } }
                    else runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }.onFailure { model.problem = "No app can open $url" }
                }, enabled = ok) { Text(if (onMac) "Open as a new tab" else "Open") }
            },
            dismissButton = { TextButton({ link = null }) { Text("Cancel") } },
            title = { Text(if (ok) "Open this link?" else "denoise doesn't open links like this") },
            text = { Text(url, Modifier.verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace) },
        )
    }

    /** For an APK, Android then asks whether to install it. */
    private fun openFile(file: Uri, type: String) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(file, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(view) }.onFailure { model.problem = "No app can open this file. It is in Downloads." }
    }

    private fun unlock() {
        prompt?.cancel()
        val signal = CancellationSignal().also { prompt = it }
        BiometricPrompt.Builder(this)
            .setTitle("Unlock the SSH key")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = model.kick()
                override fun onAuthenticationError(code: Int, message: CharSequence) {
                    if (!signal.isCanceled) model.problem = message.toString()
                }
            })
    }

    private companion object {
        const val SETTINGS = "settings"
        const val NEWS = "news"
        const val SIZING = "sizing"
        const val LAST = "last"
        const val EDITING = "editing"
        const val ADDED = "added"
        const val SSH_KEY = "ssh key"
        const val NEW = "new"
    }
}
