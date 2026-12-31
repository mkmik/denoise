package pub.mkm.denoise

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.time.Duration
import javax.net.SocketFactory

/** An object in dennet. Only the fields denoise uses are read. */
sealed interface Obj {
    val ns: String
    val name: String

    /** Unique across namespaces. */
    val id get() = "$ns/$name"
}

data class Badge(val text: String, val tone: String)

data class Space(
    override val ns: String,
    override val name: String,
    val parent: String = "",
    val gather: List<String> = emptyList(),
    val order: Int = 0,
    val title: String = "",
    val subtitle: String = "",
    val badges: List<Badge> = emptyList(),
    val state: String = "",
    val collapsed: Boolean = false,
    val workingDir: String = "",
    val archived: Boolean = false,
    val tags: List<String> = emptyList(),
    /** Such as its PR and its ticket. Not shown: pasting one finds the Space. */
    val links: List<String> = emptyList(),
) : Obj {
    val label get() = title.ifEmpty { name }
}

/** A web tab shows [html], or else the page at [url]. */
data class Web(val url: String, val html: String, val navigation: Boolean)

/** A Surface. One in a [box] sits under the Space tree in dense, not in the tabs. */
data class Tab(
    override val ns: String,
    override val name: String,
    val space: String,
    val order: Int = 0,
    val title: String = "",
    val box: String = "",
    val den: String = "",
    val web: Web? = null,
    val extension: String = "",
    /** What a program or an Extension here asked to show last, as it wrote it. See [World.asked]. */
    val show: String = "",
) : Obj

/** What a tab shows. dense has an icon for each, too. */
enum class Kind { TERMINAL, AGENT, BROWSER, PAGE, PANEL }

/** What a program says it is doing. */
data class Program(val id: String, val state: String, val title: String, val msg: String) {
    /** dense's word for the state dot. */
    val dot get() = when {
        state == "blocked" -> "waiting"
        // ponytail: Claude Code's wording, as in dense: its turn is over and only background
        // tasks still run, so it is the user's turn. Breaks quietly if Claude Code rewords it.
        state == "working" && msg.endsWith("still running") -> "idle"
        state == "working" -> "busy"
        else -> state
    }

    /** Part of the program's work, going on beside it, such as a background task. */
    val background get() = id.isNotEmpty() && state == "working"
}

/** A Den: one terminal session. */
data class Session(
    override val ns: String,
    override val name: String,
    val phase: String = "",
    val socket: String = "",
    val pid: Int = 0,
    val title: String = "",
    val programs: List<Program> = emptyList(),
    val command: List<String> = emptyList(),
) : Obj {
    val running get() = phase == "Running" && socket.isNotEmpty()

    /**
     * Whether it runs a coding agent, by dense's rules (Den.agent in its SpaceStore.swift): a word of the
     * command is one, or the title starts with a sign that Claude Code puts there, as in "✳ logo".
     */
    val agent get() = title.length > 1 && title[1] == ' ' && (title[0] in "✳✢✶✻✽◐◓◑◒" || title[0] in '\u2801'..'\u28FF') ||
        command.any { arg -> arg.split(' ', '\t', '\n', ';', '&', '|').any { it.substringAfterLast('/') in AGENTS } }
}

private val AGENTS = setOf("claude", "codex")

/** Another machine running dennet. Its objects show up in the namespace with its name. */
data class Host(override val name: String, val ssh: String) : Obj {
    override val ns get() = ""
}

data class Extension(override val ns: String, override val name: String, val endpoint: String) : Obj

/** The dots, from the one that needs the user least to the one that needs them most. */
private val URGENCY = listOf("idle", "busy", "done", "error", "waiting")

fun urgent(dots: Collection<String>): String? = dots.filter { it.isNotEmpty() }.maxByOrNull { URGENCY.indexOf(it) }

/**
 * Everything dennet has told us, as one list per watch. A watch's key is "scope/resource"; the
 * scope is a Host's name, or [LOCAL] for the Mac itself.
 */
class World(private val lists: Map<String, Map<String, Obj>> = emptyMap()) {
    private inline fun <reified T : Obj> all(): Map<String, T> =
        lists.values.flatMap { it.values }.filterIsInstance<T>().associateBy { it.id }

    val spaces by lazy { all<Space>() }
    val tabs by lazy { all<Tab>() }
    val sessions by lazy { all<Session>() }
    val hosts by lazy { all<Host>().values.associateBy { it.name }.toSortedMap() }
    val extensions by lazy { all<Extension>() }
    private val tabsBySpace by lazy {
        // The tabs first, then what dense shows in boxes.
        tabs.values.sortedWith(compareBy({ it.box }, { it.order }, { it.name })).groupBy { "${it.ns}/${it.space}" }
    }

    /** Whether the Mac's own lists have all arrived. */
    val loaded get() = RESOURCES.keys.all { "$LOCAL/$it" in lists }

    /** Whether the Spaces of [host] have arrived. */
    fun hasSpaces(host: String) = "$host/spaces" in lists

    fun with(key: String, list: Map<String, Obj>) = World(lists + (key to list))

    /** Without the lists of Hosts that are not in [names]. */
    fun keepHosts(names: Set<String>) = World(lists.filterKeys { it.substringBefore('/').let { s -> s == LOCAL || s in names } })

    /** How the Mac reaches the machine with the objects in namespace [ns]: null for itself, or an ssh destination. */
    fun ssh(ns: String): String? = hosts[ns]?.ssh

    fun tabs(space: Space): List<Tab> = tabsBySpace[space.id].orEmpty()
    fun session(tab: Tab): Session? = tab.den.ifEmpty { null }?.let { sessions["${tab.ns}/$it"] }
    fun title(tab: Tab): String = tab.title.ifEmpty { session(tab)?.title.orEmpty() }.ifEmpty { tab.extension }.ifEmpty { tab.name }

    fun kind(tab: Tab): Kind = when {
        tab.web != null -> if (tab.web.navigation) Kind.BROWSER else Kind.PAGE
        tab.extension.isNotEmpty() -> Kind.PANEL
        session(tab)?.agent == true -> Kind.AGENT
        else -> Kind.TERMINAL
    }

    /**
     * The Space, and maybe the tab in it, that [tab] asks to show, as in dense (ShowRequest in its
     * SpaceStore.swift). Null if it asks for nothing, or for something that has not arrived yet.
     */
    fun asked(tab: Tab): Pair<Space, Tab?>? {
        val names = runCatching { JSONObject(tab.show) }.getOrNull() ?: return null
        val at = names.optString("surface").ifEmpty { null }?.let { tabs["${tab.ns}/$it"] ?: return null }
        return spaces["${tab.ns}/${at?.space ?: names.optString("space")}"]?.let { it to at }
    }

    private fun programs(tab: Tab) = session(tab)?.programs.orEmpty()
    fun dot(tab: Tab): String? = urgent(programs(tab).filterNot { it.background }.map { it.dot })

    /** A Space's dot: its own state, or what a program in one of its tabs says, whichever is more urgent. */
    fun dot(space: Space): String? = urgent(tabs(space).mapNotNull { dot(it) } + space.state)
    fun background(space: Space) = tabs(space).any { t -> programs(t).any { it.background } }

    /** The directory for a new tab: the Space's own, or the nearest one set above it. */
    fun workingDir(space: Space): String {
        val seen = mutableSetOf<String>()
        var s: Space? = space
        while (s != null && seen.add(s.id)) {
            if (s.workingDir.isNotEmpty()) return s.workingDir
            s = spaces["${s.ns}/${s.parent}"]
        }
        return ""
    }

    /** The titles of the Spaces above [space], as "a / b". */
    fun path(space: Space): String {
        val seen = mutableSetOf(space.id)
        return generateSequence(spaces["${space.ns}/${space.parent}"]) { spaces["${it.ns}/${it.parent}"] }
            .takeWhile { seen.add(it.id) }.map { it.label }.toList().asReversed().joinToString(" / ")
    }

    /** One line of the Space tree. A [gathered] one is a second copy of a Space that lives elsewhere. */
    data class Row(val space: Space, val depth: Int, val title: String, val parents: Boolean, val open: Boolean, val key: String, val gathered: Boolean = false)

    /**
     * The Space tree of the Mac, or of [host], with dense's rules (Space.rows in its
     * SpaceStore.swift). [open] says whether to show what is under a Space.
     */
    fun rows(host: String? = null, open: (Space) -> Boolean = { !it.collapsed }): List<Row> {
        val shown = spaces.values.filter { !it.archived && if (host == null) it.ns !in hosts else it.ns == host }
        val ids = shown.associateBy { it.id }
        val children = shown.sortedWith(compareBy({ it.order }, { it.name }))
            .groupBy { s -> "${s.ns}/${s.parent}".takeIf { it in ids } }
        val out = mutableListOf<Row>()
        fun add(parent: String?, depth: Int) {
            for (space in children[parent].orEmpty()) {
                val gathered = space.gather.mapNotNull { ids["${space.ns}/$it"] }
                val isOpen = open(space)
                out += Row(space, depth, space.label, space.id in children || gathered.isNotEmpty(), isOpen, space.id)
                if (!isOpen) continue
                add(space.id, depth + 1)
                // Titled after its project, since the Space that gathers it names the topic.
                for (other in gathered) out += Row(
                    other, depth + 1, ids["${other.ns}/${other.parent}"]?.label ?: other.label,
                    parents = false, open = false, key = "${space.id}>${other.id}", gathered = true,
                )
            }
        }
        add(null, 0)
        return out
    }

    /** Something that waits for the user: a program in [tab], or, without one, what [space] itself says. */
    data class Need(val space: Space, val tab: Tab?, val dot: String, val message: String) {
        /** Changes when there is something new to tell. */
        val key get() = "${space.id} ${tab?.id} $dot $message"
        val urgency get() = URGENCY.indexOf(dot)
    }

    /** What is blocked, failed, or done and not looked at yet, the most urgent first. */
    fun needsYou(): List<Need> = spaces.values.filterNot { it.archived }.sortedWith(compareBy({ it.order }, { it.id })).flatMap { space ->
        val tabs = tabs(space).mapNotNull { tab ->
            val p = programs(tab).filter { it.dot in NEEDS }.maxByOrNull { URGENCY.indexOf(it.dot) } ?: return@mapNotNull null
            Need(space, tab, p.dot, p.msg.ifEmpty { p.title })
        }
        tabs.ifEmpty { if (space.state in NEEDS) listOf(Need(space, null, space.state, space.subtitle)) else emptyList() }
    }.sortedByDescending { it.urgency }

    companion object {
        const val LOCAL = "*"
        private val NEEDS = setOf("waiting", "error", "done")

        /** How to read each kind of object. */
        val RESOURCES: Map<String, (JSONObject) -> Obj> = mapOf(
            "spaces" to { o ->
                val s = o.spec
                Space(
                    o.ns, o.name, s.optString("parent"), s.optJSONArray("gather").strings(), s.optInt("order"),
                    s.optString("title"), s.optString("subtitle"),
                    s.optJSONArray("badges").objects().map { Badge(it.optString("text"), it.optString("tone")) },
                    s.optString("state"), s.optBoolean("collapsed"), s.optString("workingDir"), s.optBoolean("archived"),
                    s.optJSONArray("tags").strings(), o.links,
                )
            },
            "surfaces" to { o ->
                val s = o.spec
                Tab(
                    o.ns, o.name, s.optString("space"), s.optInt("order"), s.optString("title"), s.optString("placement"),
                    s.optJSONObject("terminal")?.optString("den").orEmpty(),
                    s.optJSONObject("web")?.let { Web(it.optString("url"), it.optString("html"), it.optBoolean("navigation")) },
                    s.optJSONObject("ui")?.optString("extension").orEmpty(),
                    o.getJSONObject("metadata").optJSONObject("annotations")?.optString("dense.mkm.pub/show").orEmpty(),
                )
            },
            "dens" to { o ->
                val s = o.optJSONObject("status") ?: JSONObject()
                Session(
                    o.ns, o.name, s.optString("phase"), s.optString("socket"), s.optInt("pid"), s.optString("title"),
                    s.optJSONArray("programStatus").objects()
                        .map { Program(it.optString("id"), it.optString("state"), it.optString("title"), it.optString("msg")) },
                    o.spec.optJSONArray("command").strings(),
                )
            },
            "hosts" to { o -> Host(o.name, o.spec.optString("ssh")) },
            "extensions" to { o -> Extension(o.ns, o.name, o.spec.optString("endpoint")) },
        )

        private val JSONObject.spec get() = optJSONObject("spec") ?: JSONObject()
        private val JSONObject.links: List<String> get() {
            val notes = getJSONObject("metadata").optJSONObject("annotations") ?: return emptyList()
            return notes.keys().asSequence().filter { it.startsWith("link.den.mkm.pub/") }.map { notes.optString(it).trim() }.filter { it.isNotEmpty() }.toList()
        }
        private val JSONObject.name get() = getJSONObject("metadata").getString("name")
        private val JSONObject.ns get() = getJSONObject("metadata").optString("namespace")
    }
}

/**
 * The tab to show once [closed] is gone, as in dense (SpaceTabs.tab(after:)): of [now], the one looked at
 * last, else the one that was left of it in [before], else the first. [recent] has the last one at the end.
 */
fun tabAfter(closed: String, before: List<String>, now: List<String>, recent: List<String>): String? =
    recent.lastOrNull { it != closed && it in now }
        ?: before.getOrNull(before.indexOf(closed) - 1)?.takeIf { it in now }
        ?: now.firstOrNull()

fun JSONArray?.objects(): List<JSONObject> = List(this?.length() ?: 0) { this!!.optJSONObject(it) }.filterNotNull()
fun JSONArray?.strings(): List<String> = List(this?.length() ?: 0) { this!!.optString(it) }

/**
 * Turns the lines of one watch into lists. dennet first sends every object, then a BOOKMARK;
 * until then there is no list, so a new watch never shows a half-filled one.
 */
class Watch(private val parse: (JSONObject) -> Obj) {
    private val objects = LinkedHashMap<String, Obj>()
    private var live = false

    /** The whole list after this line, or null if there is nothing new to show. */
    fun line(line: String): Map<String, Obj>? {
        val event = JSONObject(line)
        val o = event.optJSONObject("object")
        when (event.optString("type")) {
            "BOOKMARK" -> {
                if (live) return null
                live = true
                return HashMap(objects)
            }
            "ERROR" -> throw IOException("dennet: ${o?.optString("message")}")
        }
        val obj = parse(o ?: return null)
        // A deleted object stays for a minute, so that it can be brought back. Hide it at once.
        val gone = event.optString("type") == "DELETED" || o.getJSONObject("metadata").has("deletionTimestamp")
        val old = if (gone) objects.remove(obj.id) else objects.put(obj.id, obj)
        return if (!live || old == obj.takeUnless { gone }) null else HashMap(objects)
    }
}

/** dennet doesn't have what was asked for. */
class NotFoundException : IOException("dennet doesn't have that")

/** dennet's HTTP API, over [sockets]. All requests share one connection, with HTTP/2. */
class Dennet(sockets: SocketFactory) : AutoCloseable {
    private val http = OkHttpClient.Builder()
        .socketFactory(sockets)
        .proxy(Proxy.NO_PROXY)
        .dns(object : Dns {
            // There is nothing to look up: the socket knows where dennet is.
            override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getLoopbackAddress())
        })
        .protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE))
        .readTimeout(Duration.ZERO)
        .build()

    private suspend fun <T> call(request: Request, read: (okhttp3.ResponseBody) -> T): T = runInterruptible(Dispatchers.IO) {
        http.newCall(request).execute().use { r ->
            if (r.code == 404) throw NotFoundException()
            if (!r.isSuccessful) {
                val why = runCatching { JSONObject(r.body.string()).getString("message") }.getOrNull()
                throw IOException("dennet: ${why ?: "HTTP ${r.code}"}")
            }
            read(r.body)
        }
    }

    /** Fails if dennet doesn't answer. Call it first: it opens the connection the watches then share. */
    suspend fun hello() = call(Request.Builder().url("http://dennet/version").build()) { }

    /**
     * Watches one resource until dennet ends the watch. An older dennet may not have the resource
     * at all: then the list is empty, and this fails.
     */
    suspend fun watch(resource: String, host: String?, onList: (Map<String, Obj>) -> Unit) {
        val scope = if (host == null) "" else "namespaces/$host/"
        val url = "$API/$scope$resource?watch=1&sendInitialEvents=true&allowWatchBookmarks=true&resourceVersionMatch=NotOlderThan"
        val watch = Watch(World.RESOURCES.getValue(resource))
        // Not zipped: SSH does that, and OkHttp fails when a zipped answer is cut off.
        val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
        try {
            call(request) { body ->
                val lines = body.source()
                while (true) watch.line(lines.readUtf8Line() ?: break)?.let(onList)
            }
        } catch (e: NotFoundException) {
            onList(emptyMap())
            throw e
        }
    }

    /** Makes an object and returns its name. */
    suspend fun create(resource: String, kind: String, ns: String, metadata: JSONObject, spec: JSONObject): String {
        val body = JSONObject().put("apiVersion", "den.mkm.pub/v1alpha1").put("kind", kind).put("metadata", metadata).put("spec", spec)
        val request = Request.Builder().url("$API/namespaces/$ns/$resource")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return call(request) { JSONObject(it.string()).getJSONObject("metadata").getString("name") }
    }

    /** Makes a terminal tab at the end of [space] and returns its id. An empty [command] is the user's shell. */
    suspend fun newTerminal(world: World, space: Space, command: String, home: String): String {
        val den = JSONObject().put("inheritEnv", JSONArray(listOf("LANG", "LC_*", "SSH_AUTH_SOCK", "TMPDIR")))
        world.workingDir(space).ifEmpty { if (world.ssh(space.ns) == null) home else "" }
            .let { if (it.isNotEmpty()) den.put("workingDir", it) }
        if (command.isNotBlank()) den.put("command", JSONArray(listOf("/bin/sh", "-c", "exec \"\${SHELL:-/bin/sh}\" -l -c \"\$0\"", command)))
        val name = create("dens", "Den", space.ns, JSONObject().put("generateName", "${space.name}-"), den)
        val spec = tab(world, space, "terminal").put("terminal", JSONObject().put("den", name))
        return "${space.ns}/${create("surfaces", "Surface", space.ns, JSONObject().put("name", name), spec)}"
    }

    /** Makes a web tab at the end of [space] and returns its id. */
    suspend fun newWeb(world: World, space: Space, url: String): String {
        val spec = tab(world, space, "web").put("web", JSONObject().put("url", url).put("navigation", true))
        return "${space.ns}/${create("surfaces", "Surface", space.ns, JSONObject().put("generateName", "${space.name}-"), spec)}"
    }

    /** Makes a Space, under [parent] or at the top level of the Mac, after its siblings. */
    suspend fun newSpace(world: World, parent: Space?, title: String): Space {
        val ns = parent?.ns ?: "default"
        val order = (world.spaces.values.filter { it.ns == ns && it.parent == parent?.name.orEmpty() }.maxOfOrNull { it.order } ?: 0) + 10
        val spec = JSONObject().put("title", title).put("order", order)
        if (parent != null) spec.put("parent", parent.name)
        val name = create("spaces", "Space", ns, JSONObject().put("generateName", "space-"), spec)
        return Space(ns, name, parent?.name.orEmpty(), order = order, title = title)
    }

    /** Gives [obj] another title. An empty one takes the title away, and then clients choose what to show. */
    suspend fun rename(obj: Obj, title: String) {
        val resource = if (obj is Space) "spaces" else "surfaces"
        val body = JSONObject().put("spec", JSONObject().put("title", title.ifEmpty { JSONObject.NULL }))
        call(Request.Builder().url("$API/namespaces/${obj.ns}/$resource/${obj.name}")
            .patch(body.toString().toRequestBody("application/merge-patch+json".toMediaType())).build()) { }
    }

    /**
     * Closes [tab]. That also ends its den, in a minute: until then, Undo in dense brings both back.
     * With [keepDen], the den runs on without a tab.
     */
    suspend fun close(world: World, tab: Tab, keepDen: Boolean) {
        delete("surfaces", tab)
        if (!keepDen) world.session(tab)?.let { delete("dens", it) }
    }

    /** What has already gone is not an error. */
    private suspend fun delete(resource: String, obj: Obj) = try {
        call(Request.Builder().url("$API/namespaces/${obj.ns}/$resource/${obj.name}").delete().build()) { }
    } catch (_: NotFoundException) {
    }

    private fun tab(world: World, space: Space, kind: String) = JSONObject().put("space", space.name).put("kind", kind)
        .put("order", (world.tabs(space).filter { it.box.isEmpty() }.maxOfOrNull { it.order } ?: 0) + 10)

    override fun close() {
        http.dispatcher.cancelAll()
        http.connectionPool.evictAll()
        http.dispatcher.executorService.shutdown()
    }

    companion object {
        private const val API = "http://dennet/apis/den.mkm.pub/v1alpha1"

        /** dennet's own probe for its socket (probeSocket in its internal/server/remote.go). */
        const val PROBE = "sh -c 'for s in \${XDG_RUNTIME_DIR:+\"\$XDG_RUNTIME_DIR/dennet/dennet.sock\"} " +
            "\"\${XDG_STATE_HOME:-\$HOME/.local/state}/dennet/dennet.sock\"; do " +
            "[ -S \"\$s\" ] && { echo \"\$s\"; exit 0; }; done; exit 1'"
    }
}
