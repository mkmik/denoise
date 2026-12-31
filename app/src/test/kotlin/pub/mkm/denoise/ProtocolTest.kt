package pub.mkm.denoise

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.time.ZoneId

class ProtocolTest {
    /** The frame den's own "frame round trip" test builds: output, offset 7, "hi". */
    private val hi = byteArrayOf(11, 0, 0, 0, 3, 7, 0, 0, 0, 0, 0, 0, 0) + "hi".toByteArray()

    private fun reader(bytes: ByteArray, chunk: Int): Den.Reader {
        val chunks = bytes.toList().chunked(chunk).map { it.toByteArray() }.iterator()
        return Den.Reader { if (chunks.hasNext()) chunks.next() else null }
    }

    @Test
    fun framesSurviveAnyChunking() = runBlocking {
        val empty = byteArrayOf(1, 0, 0, 0, 8)
        for (chunk in 1..40) {
            val r = reader(hi + empty + hi, chunk)
            for (want in listOf("hi", null, "hi")) {
                val f = r.next()!!
                if (want == null) assertEquals(0, f.payload.size)
                else assertEquals(want, String(f.payload, Den.OFFSET_LEN, f.payload.size - Den.OFFSET_LEN))
            }
            assertNull(r.next())
        }
    }

    @Test
    fun badFramesFail() {
        assertThrows(EOFException::class.java) { runBlocking { reader(hi.copyOf(9), 4).next() } }
        for (len in listOf(byteArrayOf(0, 0, 0, 0), byteArrayOf(-1, -1, -1, -1), byteArrayOf(0, 0, 0, 0x7f)))
            assertThrows(IOException::class.java) { runBlocking { reader(len + 3, 5).next() } }
    }

    @Test
    fun framesForDen() {
        // Reading must not ask to type: the last byte says so.
        assertArrayEquals(byteArrayOf(6, 0, 0, 0, 1, 0xbb.toByte(), 0, 81, 0, 0), Den.attach(187, 81, typing = false))
        assertArrayEquals(byteArrayOf(6, 0, 0, 0, 1, 40, 0, 50, 0, 1), Den.attach(40, 50, typing = true))
        assertArrayEquals(byteArrayOf(5, 0, 0, 0, 5, 40, 0, 50, 0), Den.frame(Den.RESIZE, Den.size(40, 50)))
        assertArrayEquals(byteArrayOf(1, 0, 0, 0, 8), Den.frame(Den.DETACH))
        assertArrayEquals(
            byteArrayOf(11, 0, 0, 0, 13, 1, 2, 3, 0xff.toByte(), 0xfe.toByte(), 0xfd.toByte(), 20, 0, 0x2c, 1),
            Den.display(0x010203, 0xfffefd, 20 to 300),
        )
    }

    private fun obj(name: String, spec: String = "{}", status: String = "{}", ns: String = "default", metadata: String = "") =
        JSONObject("""{"metadata":{"name":"$name","namespace":"$ns"$metadata},"spec":$spec,"status":$status}""")

    private fun event(type: String, o: JSONObject) = JSONObject().put("type", type).put("object", o).toString()

    @Test
    fun aWatchShowsNothingUntilItHasEverything() {
        val w = Watch(World.RESOURCES.getValue("spaces"))
        val bookmark = """{"type":"BOOKMARK","object":{"metadata":{"resourceVersion":"7"}}}"""
        assertNull(w.line(event("ADDED", obj("a", """{"title":"A"}"""))))
        assertNull(w.line(event("ADDED", obj("b", metadata = ""","deletionTimestamp":"2026-12-23T00:00:00Z""""))))
        assertEquals(setOf("default/a"), w.line(bookmark)!!.keys)
        assertNull(w.line(bookmark))
        assertEquals("B", (w.line(event("MODIFIED", obj("a", """{"title":"B"}""")))!!.getValue("default/a") as Space).title)
        assertNull("nothing we show changed", w.line(event("MODIFIED", obj("a", """{"title":"B"}""", """{"x":1}"""))))
        assertEquals(emptySet<String>(), w.line(event("MODIFIED", obj("a", metadata = ""","deletionTimestamp":"2026-12-23T00:00:00Z"""")))!!.keys)
        assertEquals(setOf("default/a"), w.line(event("MODIFIED", obj("a", """{"title":"B"}""")))!!.keys)
        assertEquals(emptySet<String>(), w.line(event("DELETED", obj("a")))!!.keys)
        assertNull(w.line(event("DELETED", obj("a"))))
        assertThrows(IOException::class.java) { w.line("""{"type":"ERROR","object":{"message":"too old","code":410}}""") }
    }

    private fun world(vararg lists: Pair<String, List<JSONObject>>) = lists.fold(World()) { w, (key, list) ->
        w.with(key, list.map(World.RESOURCES.getValue(key.substringAfter('/'))).associateBy { it.id })
    }

    private val world = world(
        "*/spaces" to listOf(
            obj("child", """{"parent":"top","title":"Child","badges":[{"text":"CI","tone":"error"}]}"""),
            obj("last", """{"order":2,"gather":["child","gone"],"workingDir":"/last"}"""),
            obj("top", """{"order":1,"title":"Top","workingDir":"/top","collapsed":true}"""),
            obj("orphan", """{"parent":"gone","state":"done","subtitle":"Read me"}"""),
            obj("old", """{"archived":true,"state":"waiting"}"""),
        ),
        "*/surfaces" to listOf(
            obj("s1", """{"space":"top","order":2,"terminal":{"den":"d1"}}"""),
            obj("s0", """{"space":"top","order":1,"web":{"url":"https://example.com"}}"""),
            obj("box", """{"space":"top","order":0,"placement":"details","ui":{"extension":"dowt"}}"""),
            obj("s2", """{"space":"child","title":"Tests","terminal":{"den":"d2"}}"""),
        ),
        "*/dens" to listOf(
            obj("d1", "{}", """{"phase":"Running","socket":"/d1","pid":42,"title":"claude","programStatus":[
                {"state":"working","title":"Refactor","msg":"Edit"},{"id":"bg","state":"working"},{"id":"x","state":"blocked","msg":"Run make test?"}]}"""),
            obj("d2", "{}", """{"phase":"Exited","socket":"/d2","programStatus":[{"state":"working","msg":"1 shell still running"}]}"""),
        ),
        "*/hosts" to listOf(JSONObject("""{"metadata":{"name":"box"},"spec":{"ssh":"me@box"}}""")),
        "*/extensions" to emptyList(),
        "box/spaces" to listOf(obj("top", """{"title":"There"}""", ns = "box")),
    )

    @Test
    fun rowsFollowTheTree() {
        fun rows(w: World = world, host: String? = null, open: (Space) -> Boolean) = w.rows(host, open).map { "${" ".repeat(it.depth)}${it.title}${if (it.gathered) "*" else ""}" }
        assertEquals(listOf("orphan", "Top", " Child", "last", " Top*"), rows { true })
        assertEquals(listOf("orphan", "Top", "last", " Top*"), rows { !it.collapsed })
        assertEquals(listOf("There"), rows(host = "box") { true })
        assertEquals("a Host that is gone takes its Spaces along", emptyList<String>(), rows(world.keepHosts(emptySet()), "box") { true })
        assertEquals("keys are unique, or the list crashes", 5, world.rows { true }.map { it.key }.toSet().size)
    }

    @Test
    fun whatNeedsYou() {
        val spaces = world.spaces
        val top = spaces.getValue("default/top")
        assertEquals(listOf("s0", "s1", "box"), world.tabs(top).map { it.name })
        assertEquals("waiting", world.dot(top))
        assertTrue(world.background(top))
        assertEquals("only background work is left, so it is your turn", "idle", world.dot(spaces.getValue("default/child")))
        assertEquals(
            listOf("Top/claude waiting: Run make test?", "orphan/ done: Read me"),
            world.needsYou().map { "${it.space.label}/${it.tab?.let(world::title).orEmpty()} ${it.dot}: ${it.message}" },
        )
        assertEquals("/top", world.workingDir(spaces.getValue("default/child")))
        assertEquals("me@box", world.ssh("box"))
        assertNull(world.ssh("default"))
        assertTrue(world.loaded)
    }

    @Test
    fun whatATabShows() {
        val shown = world(
            "*/surfaces" to listOf(
                obj("page", """{"web":{"url":"https://example.com"}}"""),
                obj("browser", """{"web":{"url":"https://example.com","navigation":true}}"""),
                obj("panel", """{"ui":{"extension":"dowt"}}"""),
                obj("early", """{"terminal":{"den":"gone"}}"""),
            ) + listOf("shell", "started", "titled", "spinning", "notes").map { obj(it, """{"terminal":{"den":"$it"}}""") },
            "*/dens" to listOf(
                obj("shell", """{"command":["/bin/zsh","-l"]}""", """{"title":"exedev@denbox: ~"}"""),
                obj("started", """{"command":["/bin/zsh","-lic","claude --resume 1; exec /bin/zsh -l"]}"""),
                obj("titled", "{}", """{"title":"✳ logo"}"""),
                obj("spinning", "{}", """{"title":"⠐ logo"}"""),
                obj("notes", """{"command":["vi","claude.md"]}""", """{"title":"✳"}"""),
            ),
        )
        assertEquals(
            mapOf(
                "page" to Kind.PAGE, "browser" to Kind.BROWSER, "panel" to Kind.PANEL, "early" to Kind.TERMINAL, "shell" to Kind.TERMINAL,
                "started" to Kind.AGENT, "titled" to Kind.AGENT, "spinning" to Kind.AGENT, "notes" to Kind.TERMINAL,
            ),
            shown.tabs.values.associate { it.name to shown.kind(it) },
        )
    }

    @Test
    fun whatComesAfterAClosedTab() {
        val all = listOf("a", "b", "c", "d")
        fun after(closed: String, vararg recent: String) = tabAfter(closed, all, all - closed, recent.toList())
        assertEquals("the one looked at last", "a", after("c", "d", "a", "c"))
        assertEquals("not one that is gone", "a", after("c", "a", "gone", "c"))
        assertEquals("the one on the left", "b", after("c", "c"))
        assertEquals("the first one has none on its left", "b", after("a", "a"))
        assertNull(tabAfter("a", listOf("a"), emptyList(), listOf("a")))
    }

    @Test
    fun whatAPanelAsksToShow() {
        fun asked(show: String): String? {
            val panel = obj("panel", metadata = ""","annotations":{"dense.mkm.pub/show":${JSONObject.quote(show)}}""")
            val tab = World.RESOURCES.getValue("surfaces")(panel) as Tab
            return world.asked(tab)?.let { (space, at) -> "${space.id} ${at?.id}" }
        }
        assertEquals("default/child null", asked("""{"space":"child","at":"x"}"""))
        assertEquals("a tab is enough", "default/child default/s2", asked("""{"surface":"s2","at":"x"}"""))
        for (none in listOf("", "not json", """{"at":"x"}""", """{"space":"not here yet"}""", """{"surface":"not here yet"}""")) assertNull(none, asked(none))
    }

    @Test
    fun addresses() {
        assertEquals(Address("me", "mac", 22), Address.parse("me@mac"))
        assertEquals(Address("me", "mac.tail.net", 2222), Address.parse("me@mac.tail.net:2222"))
        for (bad in listOf("", "mac", "me@", "me@mac:0", "me@mac:99999", "me@mac x")) assertNull(bad, Address.parse(bad))
    }

    @Test
    fun links() {
        val text = "see (https://a.b/c?d=1), or http://x."
        assertEquals("https://a.b/c?d=1", linkAt(text, 10))
        assertEquals("http://x", linkAt(text, text.length - 2))
        assertEquals("file:///tmp/a.apk", linkAt("at file:///tmp/a.apk.", 9))
        assertNull(linkAt("at /tmp/a.apk.", 9))
        for (at in listOf(0, text.indexOf(")"), text.length - 1)) assertNull(linkAt(text, at))
        assertEquals("'a'\\''b'", Mac.quote("a'b"))
        for (host in listOf("localhost", "app.localhost", "127.0.0.1", "[::1]")) assertTrue(host, isLocal(host))
        for (host in listOf(null, "example.com", "localhost.example.com")) assertFalse("$host", isLocal(host))
    }

    @Test
    fun panels() {
        val p = Panel("s")
        val root = Panel.ROOT
        fun say(json: String) = p.handle(json)
        assertEquals("s", p.hello().getJSONObject("dense").getJSONObject("hello").getJSONArray("surfaces").getString(0))
        assertFalse(say("""{"dense":{"actions":[]}}"""))
        assertFalse(say("""{"version":"1.0","createSurface":{"surfaceId":"other","components":[]}}"""))
        assertFalse(p.ready)
        assertTrue(say("""{"version":"1.0","createSurface":{"surfaceId":"s","dataModel":{"on":true,"list":[{"n":"a","v":1},{"n":"b","v":2.5}]},"components":[
            {"id":"root","component":"Column","children":{"componentId":"item","path":"/list"}},
            {"id":"item","component":"Button","child":"name","action":{"event":{"name":"go","context":{"n":{"@path":"n"},"on":{"@path":"/on"},"lit":3}}}},
            {"id":"name","component":"Text","text":{"@call":"formatString","args":{"value":"${'$'}{n}=${'$'}{v} ${'$'}{/on}"}}},
            {"id":"field","component":"TextField","value":{"@path":"/new/name"}},
            {"id":"open","component":"ToolbarButton","action":{"functionCall":{"@call":"openUrl","args":{"url":"https://x"}}}}]}}"""))
        assertTrue(p.ready)
        val items = p.children(root)
        assertEquals(listOf("a=1 true", "b=2.5 true"), items.map { p.text(p.child(it, "child")!!, "text") })
        val event = p.click(items[1])!!.event!!
        assertEquals("1.0", event.getString("version"))
        val action = event.getJSONObject("action")
        assertEquals("go", action.getString("name"))
        assertEquals("s", action.getString("surfaceId"))
        for ((k, v) in mapOf("n" to "b", "on" to true, "lit" to 3)) assertEquals(v, action.getJSONObject("context").get(k))
        val link = p.click(Panel.Part("open"))!!
        assertEquals("openUrl https://x", "${link.function} ${link.args.getString("url")}")
        // What is typed goes into the data at once, even where there was none.
        val field = Panel.Part("field")
        assertEquals("", p.text(field, "value"))
        assertTrue(p.enter(field, "value", "x"))
        assertEquals("x", p.text(field, "value"))
        assertTrue(say("""{"updateDataModel":{"surfaceId":"s","path":"/list/0/n","value":"z"}}"""))
        assertTrue(say("""{"updateComponents":{"surfaceId":"s","components":[{"id":"name","component":"Text","text":{"@path":"n"}}]}}"""))
        assertEquals("z", p.text(p.child(items[0], "child")!!, "text"))
        say("""{"updateDataModel":{"surfaceId":"s","path":"/list/999999999","value":1}}""")
        assertEquals(2, p.children(root).size)
        say("""{"deleteSurface":{"surfaceId":"s"}}""")
        assertFalse(p.ready)
    }

    @Test
    fun choices() {
        val p = Panel("s")
        p.handle("""{"createSurface":{"surfaceId":"s","dataModel":{"one":["a"],"name":"B"},"components":[
            {"id":"one","component":"ChoicePicker","value":{"@path":"/one"},"options":[{"label":"A","value":"a"},{"label":{"@path":"/name"},"value":"b"}]},
            {"id":"many","component":"ChoicePicker","variant":"multipleSelection","value":{"@path":"/many"},"options":[]}]}}""")
        val one = Panel.Part("one")
        val many = Panel.Part("many")
        assertEquals(listOf("A" to "a", "B" to "b"), p.items(one, "options", "label", "value"))
        assertTrue(p.pick(one, "b"))
        assertEquals(listOf("b"), p.picked(one))
        for ((tap, want) in listOf("a" to listOf("a"), "b" to listOf("a", "b"), "a" to listOf("b"))) {
            p.pick(many, tap)
            assertEquals(want, p.picked(many))
        }
    }

    @Test
    fun datesAndTimes() {
        val zone = ZoneId.of("Europe/Rome")
        for (value in listOf("2024-12-15T14:30:00Z", "2024-12-15", "08:30:00")) {
            val at = Panel.time(value, zone)!!
            assertEquals(value, Panel.time(at, zone, date = '-' in value, time = ':' in value))
        }
        assertEquals("on the phone's clock", 15, Panel.time("2024-12-15T14:30:00Z", zone)!!.hour)
        for (bad in listOf("", "soon")) assertNull(Panel.time(bad, zone))
    }
}
