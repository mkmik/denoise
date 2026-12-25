package pub.mkm.denoise

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.connectbot.sshlib.PublicKey

const val TAG = "denoise"

class App : Application() {
    val model by lazy { Model(this) }
}

/** The connections, the phone's key and the settings. One per process: it outlives the activity. */
class Model(private val context: Context) {
    /** What went wrong last, apart from the connections, or empty. */
    var problem by mutableStateOf("")

    /** One key for all connections. */
    var key by mutableStateOf<PhoneKey?>(null)
        private set

    // Named after the only thing it had once.
    private val prefs = context.getSharedPreferences("mac", Context.MODE_PRIVATE)

    var alerts by mutableStateOf(prefs.getBoolean(ALERTS, false))
        private set

    var theme by mutableStateOf(Theme.of(prefs.getString(THEME, null)))
        private set

    fun choose(theme: Theme) {
        this.theme = theme
        // They have the old one's colors.
        terminals.clear()
        prefs.edit { putString(THEME, theme.name) }
    }

    /** The letters' size while typing, in sp. */
    var font by mutableFloatStateOf(prefs.getFloat(FONT, 12f))
        private set

    fun chooseFont(size: Float) {
        font = size.coerceIn(TEXT_SIZES)
        prefs.edit { putFloat(FONT, font) }
    }

    /** The terminals that the user interacts with, instead of only watching them: the ids of the connection and the tab. */
    private var interactive by mutableStateOf(prefs.getStringSet(INTERACTIVE, null).orEmpty().toSet())

    fun interacts(connection: String, tab: String) = "$connection $tab" in interactive
    fun interact(connection: String, tab: String, on: Boolean) = keep("$connection $tab".let { if (on) interactive + it else interactive - it })
    private fun keep(interactive: Set<String>) {
        this.interactive = interactive
        prefs.edit { putStringSet(INTERACTIVE, interactive) }
    }

    /** All special keys. The first ones are in the bar under a terminal. */
    var keys by mutableStateOf(SpecialKey.read(prefs.getString(KEYS, null)))
        private set

    fun placeKey(key: SpecialKey, place: Int) {
        keys = keys.placed(key, place)
        prefs.edit { putString(KEYS, SpecialKey.write(keys)) }
    }

    val faces = Faces(context)

    /** The font that the user took from a file, or null. */
    var ownFace by mutableStateOf(faces.own(prefs.getString(OWN_FACE, null)))
        private set

    /** The font of the terminals. */
    var face by mutableStateOf(listOfNotNull(faces.inconsolata, ownFace).find { it.id == prefs.getString(FACE, null) } ?: faces.default)
        private set

    fun chooseFace(face: Face) {
        this.face = face
        terminals.refont()
        prefs.edit { putString(FACE, face.id) }
    }

    /** Takes the font in a file, and uses it. */
    fun takeFace(uri: Uri) {
        scope.launch {
            try {
                val new = faces.copy(uri)
                ownFace = new
                prefs.edit { putString(OWN_FACE, new.label) }
                faceProblem = ""
                chooseFace(new)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "font", e)
                faceProblem = "denoise can't use that file. It takes fonts that end in .ttf or .otf."
            }
        }
    }

    /** Why the last file didn't work, or empty. */
    var faceProblem by mutableStateOf("")

    /** Whether the app is on screen. */
    val visible = MutableStateFlow(false)

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val terminals = Terminals(scope, { theme.terminal }, { face })
    private var unlockedOnce = false

    /** In the order in which the user added them. */
    val connections = MutableStateFlow<List<Connection>>(emptyList())

    /** How they are all doing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val links: Flow<Map<Connection, Link>> = connections.flatMapLatest { all ->
        if (all.isEmpty()) flowOf(emptyMap()) else combine(all.map { it.link }) { links -> all.zip(links.toList()).toMap() }
    }

    init {
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = kick()
        })
        // Unlocking the phone also unlocks the key, so a connection that dropped can come back at once.
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = kick()
        }, IntentFilter(Intent.ACTION_USER_PRESENT), Context.RECEIVER_NOT_EXPORTED)
        scope.launch {
            visible.collect { if (it) kick() }
        }
        scope.launch {
            // What programs write costs battery and data. Whoever is back within a minute finds everything as it was.
            visible.collectLatest {
                if (!it) {
                    delay(60_000)
                    terminals.disconnect()
                }
            }
        }
        // Android only lets an app start this while it is on screen.
        scope.launch {
            combine(links, visible) { all, v -> v && all.values.any { it is Link.On || it == Link.Connecting } }
                .distinctUntilChanged().collect { if (it) LinkService.start(context) }
        }
        Alerts.start(context, this)
        connections.value = Saved.read(prefs.getString(CONNECTIONS, null), prefs.getString(ADDRESS, null)).map(::make)
        loadKey()
    }

    private fun make(saved: Saved) = Connection(this, saved).also { Alerts.follow(context, this, it) }

    /** Loads the key, and connects what the user wants connected. */
    fun loadKey() {
        try {
            key = PhoneKey.load()
            problem = ""
        } catch (e: Exception) {
            Log.e(TAG, "key", e)
            problem = "Can't make a key. The phone needs a screen lock. (${e.message})"
        }
        connect()
    }

    /** Whether the user has to unlock [key] before it can be used. */
    fun locked(key: PhoneKey) = !unlockedOnce || key.locked

    fun unlocked() {
        unlockedOnce = true
        kick()
    }

    fun kick() = connections.value.forEach { it.kick() }

    /** Adds a connection, or changes the one with the same id. */
    fun save(saved: Saved): Connection {
        val old = connections.value.find { it.id == saved.id }
        val now = old ?: make(saved)
        if (old == null) connections.value += now
        now.change(saved)
        store()
        return now
    }

    fun remove(connection: Connection) {
        connections.value -= connection
        connection.close()
        // A machine that is added again later is a stranger again.
        prefs.edit { remove(HOST_KEY + connection.saved.address) }
        keep(interactive.filterNot { it.startsWith("${connection.id} ") }.toSet())
        store()
    }

    private fun store() = prefs.edit { putString(CONNECTIONS, Saved.write(connections.value.map { it.saved })) }

    /** Connects all that should be connected. */
    fun connect() = connections.value.forEach { if (it.saved.on && it.link.value == Link.Off) it.connect() }

    /** Disconnects all, until the user wants to connect again. */
    fun pause() = connections.value.forEach { it.pause() }

    fun trusted(address: String): PublicKey? = prefs.getString(HOST_KEY + address, null)?.split(" ")
        ?.let { (type, blob) -> PublicKey(type, Base64.getDecoder().decode(blob)) }

    fun trust(address: String, key: PublicKey) = prefs.edit {
        putString(HOST_KEY + address, "${key.type} ${Base64.getEncoder().encodeToString(key.encoded)}")
    }

    /** Whether to ask to show notifications, to say that denoise is connected. Only once. */
    fun mayAsk(): Boolean = !prefs.getBoolean(ASKED, false).also { prefs.edit { putBoolean(ASKED, true) } }

    fun switchAlerts(on: Boolean) {
        alerts = on
        prefs.edit { putBoolean(ALERTS, on) }
    }

    private companion object {
        const val CONNECTIONS = "connections"

        /** The only one, before there could be several. */
        const val ADDRESS = "address"
        const val HOST_KEY = "hostkey "
        const val ALERTS = "alerts"
        const val FONT = "font"
        const val FACE = "face"
        const val INTERACTIVE = "interactive"
        const val KEYS = "keys"

        /** What the font from a file is called. */
        const val OWN_FACE = "own face"
        const val THEME = "theme"
        const val ASKED = "asked"
    }
}
