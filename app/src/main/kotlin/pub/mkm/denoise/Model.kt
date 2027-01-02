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
import java.time.LocalDate
import java.time.LocalDateTime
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

/** The connections, the phone's keys and the settings. One per process: it outlives the activity. */
class Model(private val context: Context) {
    /** What went wrong last, apart from the connections, or empty. */
    var problem by mutableStateOf("")

    /** The file that the user is downloading, or null. */
    var download by mutableStateOf<Download?>(null)

    /** The phone's SSH keys, in the order in which they were made. There is always one, unless something went wrong. */
    var sshKeys by mutableStateOf(emptyList<PhoneKey>())
        private set

    fun sshKey(id: String): PhoneKey? = sshKeys.find { it.id == id }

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

    /** Whether the user interacts with a terminal for which they didn't choose a mode, instead of only watching it. */
    var interactFirst by mutableStateOf(prefs.getBoolean(INTERACT_FIRST, true))
        private set

    fun chooseMode(interact: Boolean) {
        interactFirst = interact
        prefs.edit { putBoolean(INTERACT_FIRST, interact) }
    }

    /** Whether to ask the on-screen keyboard for a row of numbers in terminals. That makes its keys smaller. */
    var numberRow by mutableStateOf(prefs.getBoolean(NUMBER_ROW, false))
        private set

    fun chooseNumberRow(on: Boolean) {
        numberRow = on
        prefs.edit { putBoolean(NUMBER_ROW, on) }
    }

    /** The terminals for which the user chose to interact, and to only watch: the ids of the connection and the tab. */
    private var interactive by mutableStateOf(prefs.getStringSet(INTERACTIVE, null).orEmpty().toSet())
    private var watched by mutableStateOf(prefs.getStringSet(WATCHED, null).orEmpty().toSet())

    fun interacts(connection: String, tab: String) = "$connection $tab".let { it in interactive || interactFirst && it !in watched }
    fun interact(connection: String, tab: String, on: Boolean) {
        val name = "$connection $tab"
        if (on) keepModes(interactive + name, watched - name) else keepModes(interactive - name, watched + name)
    }
    private fun keepModes(interactive: Set<String>, watched: Set<String>) {
        this.interactive = interactive
        this.watched = watched
        prefs.edit { putStringSet(INTERACTIVE, interactive).putStringSet(WATCHED, watched) }
    }

    /** What is folded in the list of Spaces. */
    var folds by mutableStateOf(Folds.read(prefs.getString(FOLDS, null)))
        private set

    /** Opens or folds something there. [usual] is how it is when the user didn't touch it. */
    fun fold(name: String, open: Boolean, usual: Boolean) = keep(folds.with(name, open, usual))
    private fun keep(folds: Folds) {
        this.folds = folds
        prefs.edit { putString(FOLDS, folds.write()) }
    }

    /** The text in the filter under the list of Spaces. It stays when the filter is off. */
    var filter by mutableStateOf(prefs.getString(FILTER, "")!!)
        private set
    var filterOff by mutableStateOf(prefs.getBoolean(FILTER_OFF, false))
        private set

    fun filter(text: String, off: Boolean = false) {
        filter = text
        filterOff = off
        prefs.edit { putString(FILTER, text).putBoolean(FILTER_OFF, off) }
    }

    /** The Spaces opened on this phone, by [Seen.place], the last one first. */
    var recent = prefs.getString(RECENT, "")!!.lines().filter { it.isNotEmpty() }
        private set

    private fun keepRecent(recent: List<String>) {
        this.recent = recent
        prefs.edit { putString(RECENT, recent.joinToString("\n")) }
    }

    /** How many seconds each Space was on this phone's screen, by day and [Seen.place]: "2026-12-24 1 default/name". */
    private val visits = context.getSharedPreferences("visits", Context.MODE_PRIVATE)

    /** Counts the Space at [place] as visited while it is on screen. Doesn't return. */
    suspend fun visit(place: String) {
        keepRecent((listOf(place) + (recent - place)).take(200))
        while (true) {
            delay(5_000)
            val key = "${Days.of(LocalDateTime.now())} $place"
            visits.edit { putInt(key, visits.getInt(key, 0) + 5) }
        }
    }

    /** The Spaces of [connection], by id, visited on [day], on the Mac or on this phone. */
    fun visited(connection: Connection, day: LocalDate): Set<String> {
        val here = "$day ${connection.id} "
        return connection.visits[day].orEmpty() +
            visits.all.filter { (k, v) -> k.startsWith(here) && v as Int >= Days.MINIMUM }.keys.map { it.removePrefix(here) }
    }

    /** What changed in denoise, the newest first. */
    val changes by lazy { Change.read(context.assets.open("changes.txt").use { it.reader().readText() }) }

    /** The ids of the [changes] that this didn't return before. */
    fun takeNews(): List<String> {
        val seen = prefs.getStringSet(SEEN_CHANGES, null).orEmpty()
        val new = changes.map { it.id }.filter { it !in seen }
        prefs.edit { putStringSet(SEEN_CHANGES, seen + new) }
        return new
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
    var face by mutableStateOf(tuned((faces.bundled + listOfNotNull(ownFace)).find { it.id == prefs.getString(FACE, null) } ?: faces.default))
        private set

    /** Each font keeps its own look. */
    private fun tuned(face: Face) = faces.tune(face, Look(prefs.getInt("$WEIGHT ${face.id}", 400), prefs.getInt("$WIDTH ${face.id}", 100)))

    /** Makes the letters thicker or thinner, and wider or narrower, as far as the font can. */
    fun chooseLook(look: Look) {
        val new = faces.tune(face, look)
        if (new === face) return
        face = new
        terminals.refont()
        prefs.edit {
            putInt("$WEIGHT ${new.id}", new.look.weight)
            putInt("$WIDTH ${new.id}", new.look.width)
        }
    }

    fun chooseFace(face: Face) {
        this.face = tuned(face)
        terminals.refont()
        prefs.edit { putString(FACE, face.id) }
    }

    /** Takes the font in a file, and uses it. */
    fun takeFace(uri: Uri) {
        scope.launch {
            try {
                val new = faces.copy(uri)
                ownFace = new
                prefs.edit {
                    putString(OWN_FACE, new.label)
                    // Those were for the font before.
                    remove("$WEIGHT ${new.id}")
                    remove("$WIDTH ${new.id}")
                }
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
    val dictation = Dictation(context, scope, prefs)
    val reader = Reader(context, scope, prefs)
    val terminals = Terminals(scope, { theme.terminal }, { face })
    val panels = Panels(scope)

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
        // Unlocking the phone also unlocks the keys that ask, so a connection that dropped can come back at once.
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = kick()
        }, IntentFilter(Intent.ACTION_USER_PRESENT), Context.RECEIVER_NOT_EXPORTED)
        scope.launch {
            visible.collect { if (it) kick() }
        }
        scope.launch {
            // What programs and Extensions write costs battery and data. Whoever is back within a minute finds everything as it was.
            visible.collectLatest {
                if (!it) {
                    delay(60_000)
                    terminals.disconnect()
                    panels.disconnect()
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
        loadKeys()
    }

    private fun make(saved: Saved) = Connection(this, saved).also { Alerts.follow(context, this, it) }

    /** Loads the keys, or makes the first one, and connects what the user wants connected. */
    fun loadKeys() {
        try {
            keep(
                KeyNote.read(prefs.getString(SSH_KEYS, null)).mapNotNull(PhoneKey::load)
                    .ifEmpty { listOf(PhoneKey.make(KeyNote(KeyNote.FIRST, "denoise"), asks = false)) },
            )
            problem = ""
        } catch (e: Exception) {
            Log.e(TAG, "keys", e)
            problem = "Can't load the SSH keys. (${e.message})"
        }
        connect()
    }

    private fun keep(keys: List<PhoneKey>) {
        sshKeys = keys
        prefs.edit { putString(SSH_KEYS, KeyNote.write(keys.map { it.note })) }
    }

    fun makeKey(name: String, asks: Boolean): PhoneKey =
        PhoneKey.make(KeyNote(KeyNote.newId(sshKeys.map { it.note }), KeyNote.clean(name)), asks).also { keep(sshKeys + it) }

    /** Writes something down about the key with this [id]. */
    fun noteKey(id: String, change: (KeyNote) -> KeyNote) = keep(sshKeys.map { if (it.id == id) it.with(change(it.note)) else it })

    /** Deletes a key that no connection uses. */
    fun deleteKey(key: PhoneKey) {
        if (connections.value.any { it.saved.key == key.id }) return
        PhoneKey.delete(key.id)
        keep(sshKeys.filter { it.id != key.id })
        connections.value.forEach { it.access.remove(key.id) }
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
        val others = { name: String -> !name.startsWith("${connection.id} ") }
        keepModes(interactive.filter(others).toSet(), watched.filter(others).toSet())
        keep(folds.without(connection.id))
        keepRecent(recent.filterNot { it.startsWith("${connection.id} ") })
        visits.edit { visits.all.keys.filter { it.split(" ")[1] == connection.id }.forEach { remove(it) } }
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

        /** With the font's id after it. */
        const val WEIGHT = "weight"
        const val WIDTH = "width"
        const val INTERACT_FIRST = "interact first"
        const val NUMBER_ROW = "number row"
        const val INTERACTIVE = "interactive"
        const val WATCHED = "watched"
        const val FOLDS = "folds"
        const val FILTER = "filter"
        const val FILTER_OFF = "filter off"
        const val SEEN_CHANGES = "seen changes"
        const val RECENT = "recent"

        /** The special keys. */
        const val KEYS = "keys"
        const val SSH_KEYS = "ssh keys"

        /** What the font from a file is called. */
        const val OWN_FACE = "own face"
        const val THEME = "theme"
        const val ASKED = "asked"
    }
}
