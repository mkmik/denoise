package pub.mkm.denoise

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.time.LocalDate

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

/** What we remember about a connection. [on] is whether the user wants it, and [key] the id of the SSH key that it uses. */
data class Saved(val id: String, val name: String, val address: String, val on: Boolean, val key: String = KeyNote.FIRST) {
    /** What to call it. */
    val label get() = name.ifEmpty {
        val a = Address.parse(address) ?: return@ifEmpty address
        if (a.port == 22) a.host else "${a.host}:${a.port}"
    }

    companion object {
        fun write(list: List<Saved>): String = JSONArray(
            list.map { JSONObject().put("id", it.id).put("name", it.name).put("address", it.address).put("on", it.on).put("key", it.key) },
        ).toString()

        /** Reads what [write] wrote. Without it, [old] is the only address that denoise had before it knew several. */
        fun read(text: String?, old: String?): List<Saved> {
            if (text == null) return listOfNotNull(old?.takeIf { Address.parse(it) != null }?.let { Saved("1", "", it, on = true) })
            return JSONArray(text).objects().map { Saved(it.getString("id"), it.getString("name"), it.getString("address"), it.getBoolean("on"), it.optString("key", KeyNote.FIRST)) }
        }

        /** An id that none of [list] has. */
        fun newId(list: List<Saved>) = ((list.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
    }
}

/** How a connection is doing. */
sealed interface Link {
    /** Not connected, and not trying to be. */
    data object Off : Link

    /** Waits for the user to unlock the key. */
    data object Locked : Link
    data object Connecting : Link

    /** [home] is the home directory on the Mac. */
    class On(val mac: Mac, val dennet: Dennet, val home: String) : Link
}

/** What a machine says about a key: nothing yet, that it knows it, that it doesn't, that it still doesn't after denoise added it, or it doesn't answer. */
enum class Access { ASKING, YES, NO, ELSEWHERE, SILENT }

/** The connection to one Mac, and what its dennet told us through it. It outlives the activity. */
class Connection(private val model: Model, saved: Saved) {
    var saved by mutableStateOf(saved)
        private set
    val id = saved.id
    val label get() = saved.label

    val link = MutableStateFlow<Link>(Link.Off)

    /** Stays as it was while [link] is down. */
    val world = MutableStateFlow(World())

    /** What went wrong last, or empty. */
    var problem by mutableStateOf("")

    /** The Mac's host key, when the user has to say whether to trust it. */
    var stranger by mutableStateOf<HostKeyException?>(null)
        private set

    /** Whether the last try failed on the way to the Mac, before SSH. */
    var unreachable by mutableStateOf(false)
        private set

    /** The Spaces, by id, that dense says were visited on the Mac, by day. */
    val visits = mutableStateMapOf<LocalDate, Set<String>>()

    /** Asks [mac] what was visited on [days], now and again every half minute. dense keeps that in its settings. */
    suspend fun followVisits(days: Set<LocalDate>, mac: Mac) {
        while (days.isNotEmpty()) {
            for (day in days) try {
                // It fails when there is nothing for that day.
                visits[day] = Days.visits(mac.run("defaults read pub.mkm.dense dense.visits.$day").orEmpty()).filterValues { it >= Days.MINIMUM }.keys
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "visits on $label", e)
            }
            delay(30_000)
        }
    }

    /** What the machine says about the keys that it doesn't use, by their ids, as far as someone wanted to know. */
    val access = mutableStateMapOf<String, Access>()

    /** When it said so. */
    private val asked = mutableMapOf<String, Long>()

    val scope = CoroutineScope(SupervisorJob(model.scope.coroutineContext.job) + Dispatchers.Main.immediate)
    private var job: Job? = null

    /** Something changed that makes it worth looking at the connection now. */
    private val kicks = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            link.collect {
                if (it is Link.On) return@collect
                model.terminals.disconnect(id)
                model.panels.disconnect(id)
            }
        }
    }

    fun kick() {
        kicks.trySend(Unit)
    }

    /** Takes over what the user changed. */
    fun change(new: Saved) {
        val moved = new.address != saved.address
        val other = new.key != saved.key
        saved = new
        if (moved || !new.on) {
            pause()
            forget()
        }
        if (moved) {
            access.clear()
            visits.clear()
        }
        if (new.on && (moved || other || link.value == Link.Off)) connect()
    }

    /**
     * Finds out whether the machine knows [key]. That needs no unlock. For sshd, asking about a key
     * that it doesn't know is a failed login, and after a few of those it turns the phone away for
     * a while. So this looks into the file first, and doesn't ask [again] too soon by itself.
     */
    fun ask(key: PhoneKey, again: Boolean = false) {
        val old = access[key.id]
        val recent = System.currentTimeMillis() - (asked[key.id] ?: 0) < 60_000
        if (old == Access.ASKING || recent && !again && old != null && old != Access.SILENT) return
        look(key) {
            when {
                (link.value as? Link.On)?.mac?.lists(key.public) == true || accepts(key, null) -> Access.YES
                old == Access.ELSEWHERE -> old
                else -> Access.NO
            }
        }
    }

    /**
     * Uses [key] from now on. If the machine doesn't know it yet, denoise adds it there first, and
     * makes sure that it works. The old key stays there: if anything goes wrong, it still works.
     */
    fun take(key: PhoneKey) {
        val known = access[key.id] == Access.YES
        val mac = (link.value as? Link.On)?.mac
        access[key.id] = Access.ASKING
        look(key) {
            var added = false
            if (!known) added = (mac ?: return@look Access.NO).authorize(key.public, key.name, model.sshKey(saved.key)?.public.orEmpty()) ?: return@look Access.ELSEWHERE
            if (accepts(key, if (key.locked) null else key::sign)) {
                model.save(saved.copy(key = key.id))
                Access.YES
            } else {
                // The machine looks somewhere else for its keys, so the line is of no use.
                if (added) mac?.forbid(key.public)
                Access.ELSEWHERE
            }
        }
    }

    private fun look(key: PhoneKey, body: suspend () -> Access) {
        if (key.id !in access) access[key.id] = Access.ASKING
        scope.launch {
            access[key.id] = try {
                body()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "${key.name} on $label", e)
                Access.SILENT
            }
            asked[key.id] = System.currentTimeMillis()
        }
    }

    private suspend fun accepts(key: PhoneKey, sign: ((ByteArray) -> ByteArray)?): Boolean = withTimeoutOrNull(20_000) {
        Mac.accepts(Address.parse(saved.address)!!, key.blob, sign, model.trusted(saved.address))
    } ?: throw IOException("$label doesn't answer")

    fun connect() {
        val where = Address.parse(saved.address) ?: return
        if (model.sshKeys.isEmpty()) return
        val key = model.sshKey(saved.key)
        if (key == null) {
            problem = "Its SSH key is gone. Choose another one."
            return
        }
        val old = job
        job = scope.launch {
            old?.cancel()
            old?.join()
            stranger = null
            unreachable = false
            problem = ""
            try {
                stayConnected(where, key)
            } catch (e: HostKeyException) {
                stranger = e
                problem = if (e.changed) "Its host key changed, so denoise doesn't connect." else "Its host key is not trusted yet."
            } catch (e: RefusedException) {
                problem = e.message!!
            } finally {
                link.value = Link.Off
            }
        }
    }

    /** The user says that [stranger] is the Mac's key. */
    fun trust() {
        model.trust(saved.address, stranger?.key ?: return)
        connect()
    }

    /** The user says that it isn't. */
    fun distrust() {
        stranger = null
    }

    /** Disconnects until the user wants to connect again. What was there stays on screen. */
    fun pause() {
        job?.cancel()
        problem = ""
        stranger = null
    }

    private fun forget() {
        world.value = World()
        model.terminals.clear(id)
        model.panels.clear(id)
    }

    /** Ends it for good. */
    fun close() {
        pause()
        forget()
        scope.cancel()
    }

    /** Connects, and connects again whenever the connection drops. Ends only when trying again is no use. */
    private suspend fun stayConnected(where: Address, key: PhoneKey) {
        var pause = 1_000L
        suspend fun rest() {
            withTimeoutOrNull(pause) { kicks.receive() }
            pause = (pause * 2).coerceAtMost(if (model.visible.value) 15_000 else 120_000)
        }
        while (true) {
            while (key.locked) {
                // Asking for an unlock makes no sense for a Mac that is asleep.
                if (reaches(where)) {
                    link.value = Link.Locked
                    // After a kick, look again: the user may have unlocked the phone, and the key with it.
                    kicks.receive()
                } else {
                    link.value = Link.Connecting
                    rest()
                }
            }
            link.value = Link.Connecting
            var mac: Mac? = null
            try {
                mac = withTimeoutOrNull(20_000) {
                    Mac.connect(where, key.blob, key::sign, model.trusted(saved.address)) { withContext(Dispatchers.Main) { if (!model.terminals.makeRoom(id)) model.panels.makeRoom(id) } }
                } ?: throw IOException("${where.host} doesn't answer")
                unreachable = false
                model.noteKey(key.id) { it.copy(used = System.currentTimeMillis()) }
                use(mac) { pause = 1_000L }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HostKeyException) {
                throw e
            } catch (e: RefusedException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "connection to $label", e)
                problem = e.message ?: e.toString()
                unreachable = mac == null
            } finally {
                link.value = Link.Connecting
                // Nobody waits for this. It can take long when the network is dead.
                mac?.let {
                    model.scope.launch(Dispatchers.IO) {
                        runCatching { it.disconnect() }.onFailure { e -> Log.w(TAG, "disconnect", e) }
                    }
                }
            }
            rest()
        }
    }

    /** Whether something listens at [where]. */
    private suspend fun reaches(where: Address): Boolean {
        // Apart from us, because a socket doesn't stop connecting when we are cancelled.
        val trying = model.scope.async(Dispatchers.IO) {
            runCatching { Socket().use { it.connect(InetSocketAddress(where.host, where.port), 10_000) } }
        }
        val error = trying.await().exceptionOrNull()
        unreachable = error != null
        problem = if (error == null) "" else "Can't reach ${where.host}:${where.port}. Is it awake, and Tailscale on? (${error.message})"
        return error == null
    }

    /** Follows dennet through [mac] until the connection is gone. */
    private suspend fun use(mac: Mac, onGood: () -> Unit) {
        var dennet: Dennet? = null
        var work: Job? = null
        try {
            val home = withTimeoutOrNull(20_000) {
                coroutineScope {
                    val home = async { mac.run("sh -c 'echo \"\$HOME\"'").orEmpty() }
                    val path = mac.run(Dennet.PROBE)?.takeIf { it.startsWith("/") } ?: throw IOException("dennet is not running on the Mac")
                    dennet = Dennet(SshSockets { mac.socket(path) }).also { it.hello() }
                    home.await()
                }
            } ?: throw IOException("dennet doesn't answer")
            link.value = Link.On(mac, dennet!!, home)
            problem = ""
            onGood()
            work = scope.launch { follow(dennet) }
            do {
                withTimeoutOrNull(if (model.visible.value) 15_000L else 300_000L) {
                    select {
                        mac.dropped.onAwait { }
                        kicks.onReceive { }
                    }
                }
            } while (answers(mac))
            Log.i(TAG, "connection lost")
        } finally {
            // Nobody waits for these either, so that the next connection can start.
            work?.cancel()
            dennet?.let { model.scope.launch(Dispatchers.IO) { it.close() } }
        }
    }

    /**
     * Whether the Mac still answers. Doesn't give up too soon: when the phone changes network,
     * Tailscale needs a moment, and then the connection still works.
     */
    private suspend fun answers(mac: Mac): Boolean {
        repeat(3) {
            if (mac.alive(10_000)) return true
            // Someone is waiting, or it is no use.
            if (model.visible.value || mac.dropped.isCompleted) return false
        }
        return false
    }

    private suspend fun follow(dennet: Dennet): Unit = coroutineScope {
        fun watch(resource: String, host: String?) = launch {
            while (true) {
                var pause = 2_000L
                try {
                    dennet.watch(resource, host) { list -> if (isActive) world.update { it.with("${host ?: World.LOCAL}/$resource", list) } }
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
}
