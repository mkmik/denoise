package pub.mkm.denoise

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.zip.GZIPInputStream

/** One line of the list: a Space, or, when [socket] is set, a terminal that can be opened. */
data class Line(val depth: Int, val title: String, val state: String = "", val socket: String? = null, val pid: Int = 0)

object Dennet {
    /** dennet's own probe for its socket (probeSocket in its internal/server/remote.go). */
    const val PROBE = "sh -c 'for s in \${XDG_RUNTIME_DIR:+\"\$XDG_RUNTIME_DIR/dennet/dennet.sock\"} " +
        "\"\${XDG_STATE_HOME:-\$HOME/.local/state}/dennet/dennet.sock\"; do " +
        "[ -S \"\$s\" ] && { echo \"\$s\"; exit 0; }; done; exit 1'"

    // HTTP/1.0, so the answer is not chunked and ends when dennet closes. gzip makes it about
    // ten times smaller.
    // ponytail: enough for a list. M1's watch needs a stream: OkHttp, as in the PRD.
    fun request(resource: String) = ("GET /apis/den.mkm.pub/v1alpha1/$resource HTTP/1.0\r\n" +
        "Host: dennet\r\nAccept: application/json\r\nAccept-Encoding: gzip\r\n\r\n").toByteArray()

    /** The objects in an HTTP answer to [request], without the ones being deleted. */
    fun items(answer: ByteArray): List<JSONObject> {
        val end = String(answer, Charsets.ISO_8859_1).indexOf("\r\n\r\n")
        if (end < 0) throw IOException("dennet closed the connection without an answer")
        val head = String(answer, 0, end, Charsets.ISO_8859_1).lines()
        if (head[0].split(" ").getOrNull(1) != "200") throw IOException("dennet: ${head[0]}")
        val raw = answer.copyOfRange(end + 4, answer.size)
        val gzip = head.any { it.equals("Content-Encoding: gzip", ignoreCase = true) }
        val body = if (gzip) GZIPInputStream(ByteArrayInputStream(raw)).readBytes() else raw
        val items = JSONObject(String(body)).optJSONArray("items") ?: return emptyList()
        return List(items.length()) { items.getJSONObject(it) }
            .filterNot { it.getJSONObject("metadata").has("deletionTimestamp") }
    }

    /**
     * The Space tree with each Space's terminals under it, ordered as in dense: by order, then
     * name. A Space whose parent is missing goes to the top level.
     *
     * ponytail: ignores `collapsed` and `gather`; M1 brings dense's full rules.
     */
    fun rows(spaces: List<JSONObject>, surfaces: List<JSONObject>, dens: List<JSONObject>): List<Line> {
        val order = compareBy<JSONObject>({ it.spec.optInt("order") }, { it.name })
        val shown = spaces.filterNot { it.spec.optBoolean("archived") }.sortedWith(order)
        val ids = shown.map { it.id }.toSet()
        val children = shown.groupBy { s -> "${s.ns}/${s.spec.optString("parent")}".takeIf { it in ids } }
        val tabs = surfaces.sortedWith(order).groupBy { "${it.ns}/${it.spec.optString("space")}" }
        val denById = dens.associateBy { it.id }

        val out = mutableListOf<Line>()
        fun add(parent: String?, depth: Int) {
            for (space in children[parent].orEmpty()) {
                out += Line(depth, space.spec.optString("title").ifEmpty { space.name })
                for (tab in tabs[space.id].orEmpty()) {
                    val den = tab.spec.optJSONObject("terminal")?.optString("den") ?: continue
                    val status = denById["${tab.ns}/$den"]?.optJSONObject("status") ?: continue
                    val socket = status.optString("socket")
                    if (status.optString("phase") != "Running" || socket.isEmpty()) continue
                    val programs = status.optJSONArray("programStatus")
                    out += Line(
                        depth + 1,
                        tab.spec.optString("title").ifEmpty { status.optString("title") }.ifEmpty { den },
                        List(programs?.length() ?: 0) { programs!!.getJSONObject(it).optString("state") }.joinToString(),
                        socket,
                        status.optInt("pid"),
                    )
                }
                add(space.id, depth + 1)
            }
        }
        add(null, 0)
        return out
    }

    private val JSONObject.spec get() = optJSONObject("spec") ?: JSONObject()
    private val JSONObject.name get() = getJSONObject("metadata").getString("name")
    private val JSONObject.ns get() = getJSONObject("metadata").optString("namespace")
    private val JSONObject.id get() = "$ns/$name"
}
