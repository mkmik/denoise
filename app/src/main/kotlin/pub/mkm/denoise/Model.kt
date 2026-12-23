package pub.mkm.denoise

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.connectbot.sshlib.KeyFingerprint
import org.connectbot.sshlib.PublicKey
import java.io.IOException
import java.util.Base64

const val TAG = "denoise"

class App : Application() {
    val model by lazy { Model(this) }
}

/** user@host, with an optional port. */
data class Address(val user: String, val host: String, val port: Int) {
    companion object {
        private val FORM = Regex("([^@\\s]+)@([^@:\\s]+)(?::(\\d{1,5}))?")

        fun parse(text: String): Address? {
            val (user, host, port) = FORM.matchEntire(text)?.destructured ?: return null
            return Address(user, host, port.ifEmpty { "22" }.toInt().takeIf { it in 1..65535 } ?: return null)
        }
    }
}

/** The connection, and what dennet told us through it. One per process: it outlives the activity. */
class Model(private val context: Context) {
    sealed interface Link {
        /** Not connected, and not trying to be. */
        data object Off : Link

        /** Waits for the user to unlock the key. */
        data object Locked : Link
        data object Connecting : Link

        /** [home] is the home directory on the Mac. */
        class On(val mac: Mac, val dennet: Dennet, val home: String) : Link
    }

    val link = MutableStateFlow<Link>(Link.Off)

    /** Stays as it was while [link] is down. */
    val world = MutableStateFlow(World())

    /** What went wrong last, or empty. */
    var problem by mutableStateOf("")

    /** The Mac's host key, when the user has to say whether to trust it. */
    var untrusted by mutableStateOf<PublicKey?>(null)
        private set

    /** Whether the last try failed on the way to the Mac, before SSH. */
    var unreachable by mutableStateOf(false)
        private set

    var key by mutableStateOf<PhoneKey?>(null)
        private set

    private val prefs = context.getSharedPreferences("mac", Context.MODE_PRIVATE)
    var address: String
        get() = prefs.getString(ADDRESS, "")!!
        private set(value) = prefs.edit { putString(ADDRESS, value) }

    var alerts by mutableStateOf(prefs.getBoolean(ALERTS, false))
        private set

    var theme by mutableStateOf(Theme.of(prefs.getString(THEME, null)))
        private set

    fun choose(theme: Theme) {
        this.theme = theme
        prefs.edit { putString(THEME, theme.name) }
    }

    /** The letters' size while typing, in sp. */
    var font by mutableFloatStateOf(prefs.getFloat(FONT, 12f))
        private set

    fun zoomFont(by: Float) {
        font = (font * by).coerceIn(6f, 30f)
        prefs.edit { putFloat(FONT, font) }
    }

    /** Whether the app is on screen. */
    val visible = MutableStateFlow(false)

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var connection: Job? = null

    /** Something changed that makes it worth looking at the connection now. */
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    private val unlocks = Channel<Unit>(Channel.CONFLATED)
    private var unlockedOnce = false

    init {
        loadKey()
        context.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                kicks.trySend(Unit)
            }
        })
        scope.launch {
            visible.collect { if (it) kicks.trySend(Unit) }
        }
        Alerts.start(context, this)
        val saved = Address.parse(address)
        if (saved != null && trusted(address) != null) connect(address)
    }

    fun loadKey() {
        try {
            key = PhoneKey.load()
            problem = ""
        } catch (e: Exception) {
            Log.e(TAG, "key", e)
            problem = "Can't make a key. The phone needs a screen lock. (${e.message})"
        }
    }

    fun switchAlerts(on: Boolean) {
        alerts = on
        prefs.edit { putBoolean(ALERTS, on) }
    }

    private fun trusted(address: String) = prefs.getString(HOST_KEY + address, null)?.split(" ")
        ?.let { (type, blob) -> PublicKey(type, Base64.getDecoder().decode(blob)) }

    /** The user says that [untrusted] is the Mac's. */
    fun trust() {
        val host = untrusted ?: return
        prefs.edit { putString(HOST_KEY + address, "${host.type} ${Base64.getEncoder().encodeToString(host.encoded)}") }
        connect(address)
    }

    fun unlocked() {
        unlockedOnce = true
        unlocks.trySend(Unit)
    }

    fun connect(to: String) {
        val (user, host, port) = Address.parse(to) ?: run {
            problem = "Write the address as user@host"
            return
        }
        val key = key ?: return
        if (to != address) world.value = World()
        address = to
        val old = connection
        connection = scope.launch {
            old?.cancel()
            old?.join()
            untrusted = null
            unreachable = false
            problem = ""
            try {
                stayConnected { Mac.connect(user, host, port, key, trusted(to)) }
            } catch (e: HostKeyException) {
                val print = KeyFingerprint.sha256(e.key.encoded)
                if (e.changed) {
                    problem = "The Mac's host key changed. It is now $print. Someone may be pretending to be your Mac, so denoise won't connect."
                } else {
                    untrusted = e.key
                    problem = "First connection to $host. Its ${e.key.type} host key is $print. Is that your Mac?"
                }
            } catch (e: RefusedException) {
                problem = e.message!!
            } finally {
                link.value = Link.Off
            }
        }
    }

    fun disconnect() {
        connection?.cancel()
        world.value = World()
        problem = ""
    }

    /** Connects, and connects again whenever the connection drops. Ends only when trying again is no use. */
    private suspend fun stayConnected(open: suspend () -> Mac) {
        var pause = 1_000L
        while (true) {
            while (!unlockedOnce || key!!.locked) {
                link.value = Link.Locked
                unlocks.receive()
            }
            link.value = Link.Connecting
            var mac: Mac? = null
            try {
                mac = withTimeoutOrNull(20_000) { open() } ?: throw IOException("The Mac doesn't answer")
                unreachable = false
                use(mac) { pause = 1_000L }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HostKeyException) {
                throw e
            } catch (e: RefusedException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "connection", e)
                problem = e.message ?: e.toString()
                unreachable = mac == null
            } finally {
                link.value = Link.Connecting
                withContext(NonCancellable) { mac?.disconnect() }
            }
            // With the app closed and no alerts to give, there is no point in trying until it opens.
            if (!visible.value && !alerts) kicks.receive()
            else withTimeoutOrNull(pause) { kicks.receive() }
            pause = (pause * 2).coerceAtMost(if (visible.value) 15_000 else 120_000)
        }
    }

    /** Follows dennet through [mac] until the connection is gone. */
    private suspend fun use(mac: Mac, onGood: () -> Unit) = coroutineScope {
        val home = async { mac.run("sh -c 'echo \"\$HOME\"'").orEmpty() }
        val path = mac.run(Dennet.PROBE)?.takeIf { it.startsWith("/") } ?: throw IOException("dennet is not running on the Mac")
        Dennet(SshSockets { mac.socket(path) }).use { dennet ->
            dennet.hello()
            link.value = Link.On(mac, dennet, home.await())
            problem = ""
            onGood()
            val work = launch { follow(dennet) }
            val drop = launch { mac.dropped() }
            do {
                withTimeoutOrNull(if (visible.value) 15_000L else 300_000L) {
                    select {
                        drop.onJoin { }
                        kicks.onReceive { }
                    }
                }
            } while (drop.isActive && mac.alive())
            Log.i(TAG, "connection lost")
            drop.cancel()
            work.cancel()
        }
    }

    private suspend fun follow(dennet: Dennet): Unit = coroutineScope {
        fun watch(resource: String, host: String?) = launch {
            while (true) {
                var pause = 2_000L
                try {
                    dennet.watch(resource, host) { list -> world.update { it.with("${host ?: World.LOCAL}/$resource", list) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "watch ${host.orEmpty()}/$resource", e)
                    if (e is NotFoundException) pause = 60_000
                }
                delay(pause)
            }
        }
        for (r in World.RESOURCES.keys) watch(r, null)
        world.map { it.hosts.keys.toSet() }.distinctUntilChanged().collectLatest { names ->
            world.update { it.keepHosts(names) }
            coroutineScope {
                for (host in names) for (r in World.RESOURCES.keys - "hosts") watch(r, host)
            }
        }
    }

    /** Does something in dennet, and says so if it fails. */
    fun act(body: suspend (Link.On) -> Unit) {
        scope.launch {
            try {
                body(link.value as? Link.On ?: throw IOException("Not connected"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "action", e)
                problem = e.message ?: e.toString()
            }
        }
    }

    private companion object {
        const val ADDRESS = "address"
        const val HOST_KEY = "hostkey "
        const val ALERTS = "alerts"
        const val FONT = "font"
        const val THEME = "theme"
    }
}
