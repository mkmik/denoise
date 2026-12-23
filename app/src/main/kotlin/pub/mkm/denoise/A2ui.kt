package pub.mkm.denoise

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * One surface of an Extension, in A2UI 1.0: components that refer to each other by id, and the
 * data they show. An Extension sends one JSON message per line; [handle] takes them in.
 */
class Panel(private val surface: String) {
    /** A component to draw. In a list made from data, [scope] is the path of the item it is for. */
    data class Part(val id: String, val scope: String = "")

    private var components = HashMap<String, JSONObject>()
    private var data: Any? = JSONObject()

    /** Whether the Extension has described the surface yet. */
    val ready get() = ROOT.id in components

    fun hello() = JSONObject().put("dense", JSONObject().put("hello", JSONObject()
        .put("frontendId", "denoise-${UUID.randomUUID()}")
        .put("rendererCapabilities", JSONObject().put("1.0", JSONObject().put("supportedCatalogIds", JSONArray(CATALOGS))))
        .put("surfaces", JSONArray(listOf(surface)))))

    /** Takes in one line. Returns whether there is something new to draw. */
    fun handle(line: String): Boolean {
        val message = JSONObject(line)
        fun of(kind: String) = message.optJSONObject(kind)?.takeIf { it.optString("surfaceId") == surface }
        of("createSurface")?.let {
            components = HashMap()
            add(it)
            data = it.opt("dataModel") ?: JSONObject()
            return true
        }
        of("updateComponents")?.let {
            add(it)
            return true
        }
        of("updateDataModel")?.let {
            set(it.optString("path"), it.opt("value"))
            return true
        }
        of("deleteSurface")?.let {
            components = HashMap()
            return true
        }
        return false
    }

    private fun add(message: JSONObject) {
        for (c in message.optJSONArray("components").objects()) components[c.optString("id")] = c
    }

    fun kind(part: Part): String = components[part.id]?.optString("component").orEmpty()

    /** The value of a property: a literal, something in the data, or what a function makes of it. */
    fun value(part: Part, name: String): Any? = resolve(components[part.id]?.opt(name), part.scope)

    fun text(part: Part, name: String): String = string(value(part, name))
    fun flag(part: Part, name: String): Boolean = value(part, name) == true

    /** The component that the property [name] refers to. */
    fun child(part: Part, name: String): Part? = components[part.id]?.optString(name)?.takeIf { it in components }?.let { Part(it, part.scope) }

    /** The components in the property "children": a list of them, or one for each item in the data. */
    fun children(part: Part): List<Part> = when (val c = components[part.id]?.opt("children")) {
        is JSONArray -> c.strings().map { Part(it, part.scope) }
        is JSONObject -> {
            val path = absolute(c.optString("path"), part.scope)
            List((get(path) as? JSONArray)?.length() ?: 0) { Part(c.optString("componentId"), "$path/$it") }
        }
        else -> emptyList()
    }.filter { it.id in components }

    /** The list in the property [name], such as a picker's options, as pairs of a text and [id]. */
    fun items(part: Part, name: String, text: String, id: String): List<Pair<String, String>> =
        (value(part, name) as? JSONArray).objects().map { string(resolve(it.opt(text), part.scope)) to it.optString(id) }

    /** What is picked in a ChoicePicker. */
    fun picked(part: Part): List<String> = (value(part, "value") as? JSONArray).strings()

    /** Taps [option] in a ChoicePicker: picks it, or in one that takes several, drops it again. */
    fun pick(part: Part, option: String): Boolean {
        val now = picked(part)
        return enter(part, "value", JSONArray(when {
            text(part, "variant") != "multipleSelection" -> listOf(option)
            option in now -> now - option
            else -> now + option
        }))
    }

    /** Changes the data behind the property [name], as an input does. Returns false if there is none. */
    fun enter(part: Part, name: String, value: Any): Boolean {
        val path = (components[part.id]?.opt(name) as? JSONObject)?.optString("@path").orEmpty().ifEmpty { return false }
        set(absolute(path, part.scope), value)
        return true
    }

    /** What a click does: send the Extension [event], or call [function] here. */
    class Click(val event: JSONObject?, val function: String, val args: JSONObject)

    fun click(part: Part): Click? {
        val action = components[part.id]?.optJSONObject("action") ?: return null
        action.optJSONObject("functionCall")?.let { return Click(null, it.optString("@call"), resolveAll(it.optJSONObject("args"), part.scope)) }
        val event = action.optJSONObject("event") ?: return null
        val message = JSONObject().put("name", event.optString("name")).put("surfaceId", surface).put("sourceComponentId", part.id)
            .put("timestamp", Instant.now().toString()).put("context", resolveAll(event.optJSONObject("context"), part.scope))
        return Click(JSONObject().put("version", "1.0").put("action", message), "", JSONObject())
    }

    private fun resolveAll(from: JSONObject?, scope: String) = JSONObject().also { out ->
        for (k in from?.keys() ?: return@also) out.put(k, resolve(from.opt(k), scope) ?: JSONObject.NULL)
    }

    private fun resolve(value: Any?, scope: String): Any? = when {
        value is JSONObject && value.has("@path") -> get(absolute(value.optString("@path"), scope))
        // ponytail: only this function, and only with paths in it. No panel uses more yet.
        value is JSONObject && value.optString("@call") == "formatString" ->
            HOLE.replace(string(resolve(value.optJSONObject("args")?.opt("value"), scope))) { string(get(absolute(it.groupValues[1].trim(), scope))) }
        value is JSONObject && value.has("@call") -> null
        value == JSONObject.NULL -> null
        else -> value
    }

    private fun absolute(path: String, scope: String) = if (path.startsWith("/") || scope.isEmpty()) path else "$scope/$path"
    private fun keys(path: String) = path.split("/").filter { it.isNotEmpty() }.map { it.replace("~1", "/").replace("~0", "~") }

    private fun get(path: String): Any? = keys(path).fold(data, ::child)

    /** Sets what is at [path], making what is missing on the way. Null removes it. */
    private fun set(path: String, value: Any?) {
        val keys = keys(path)
        if (keys.isEmpty()) {
            data = value
            return
        }
        var at: Any = data ?: JSONObject().also { data = it }
        for (k in keys.dropLast(1)) {
            at = child(at, k) ?: JSONObject().also { put(at, k, it) }
        }
        put(at, keys.last(), value)
    }

    private fun child(of: Any?, key: String): Any? = when (of) {
        is JSONObject -> of.opt(key)
        is JSONArray -> key.toIntOrNull()?.let(of::opt)
        else -> null
    }.takeUnless { it == JSONObject.NULL }

    private fun put(into: Any, key: String, value: Any?) {
        if (into is JSONObject) into.put(key, value)
        // Up to its end: a far index would fill a phone's memory with nulls.
        else if (into is JSONArray) key.toIntOrNull()?.takeIf { it in 0..into.length() }?.let { into.put(it, value ?: JSONObject.NULL) }
    }

    companion object {
        val ROOT = Part("root")
        private val HOLE = Regex("\\$\\{([^}]*)\\}")
        private val CATALOGS = listOf("https://dense.mkm.pub/a2ui/v1/catalog.json", "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json")

        /** The date and time in a DateTimeInput, which may have only one of them, here on the phone. */
        fun time(value: String, zone: ZoneId): LocalDateTime? = listOf<(String) -> LocalDateTime>(
            { OffsetDateTime.parse(it).atZoneSameInstant(zone).toLocalDateTime() },
            LocalDateTime::parse,
            { LocalDate.parse(it).atStartOfDay() },
            { LocalTime.parse(it).atDate(LocalDate.now(zone)) },
        ).firstNotNullOfOrNull { parse -> runCatching { parse(value) }.getOrNull() }

        /** The other way round, as dense writes them: with both, in UTC. */
        fun time(at: LocalDateTime, zone: ZoneId, date: Boolean, time: Boolean): String = when {
            date && time -> at.atZone(zone).toInstant().toString()
            time -> at.format(DateTimeFormatter.ofPattern("HH:mm:ss"))
            else -> at.toLocalDate().toString()
        }

        fun string(value: Any?): String = when (value) {
            null, JSONObject.NULL -> ""
            is Double -> if (value % 1 == 0.0 && value in -1e15..1e15) value.toLong().toString() else value.toString()
            else -> value.toString()
        }
    }
}
