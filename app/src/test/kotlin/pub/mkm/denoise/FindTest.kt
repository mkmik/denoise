package pub.mkm.denoise

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** The same cases as dense's SpaceTreeTests, so that both find the same Spaces. */
class FindTest {
    private fun world(vararg spaces: Space) = World(World.RESOURCES.keys.associate { "*/$it" to emptyMap<String, Obj>() } + ("*/spaces" to spaces.associateBy { it.id }))
    private fun space(name: String, parent: String = "", order: Int = 0, tags: List<String> = emptyList(), links: List<String> = emptyList()) =
        Space("default", name, parent, order = order, title = name, tags = tags, links = links)

    private val today = LocalDate.of(2026, 12, 14)
    private fun World.names(query: String, visits: Map<String, String> = emptyMap()) =
        filterRows(rows { true }, query, today) { setOfNotNull(visits["$it"]) }.map { it.title }

    @Test
    fun byTagAndTitle() {
        val w = world(
            space("top", order = 1), space("work", "top", 1, listOf("job", "x")), space("w1", "work", 1), space("w11", "w1"),
            space("play", "top", 2, listOf("jobs")), space("other", order = 2, tags = listOf("fun")),
        )
        assertEquals(listOf("top", "work", "w1", "w11"), w.names("#job"))
        assertEquals(listOf("top", "work", "w1", "w11", "other"), w.names("#job #fun"))
        assertEquals(listOf("top", "work", "w1", "w11"), w.names("#job w11"))
        assertEquals(emptyList<String>(), w.names("#job other"))
        assertEquals(listOf("top", "play"), w.names("PLAY"))
        assertEquals(6, w.names("  ").size)
    }

    @Test
    fun byDay() {
        val w = world(space("top", order = 1), space("a", "top", 1), space("a1", "a"), space("b", "top", 2))
        val visits = mapOf("2026-12-14" to "default/a", "2026-12-13" to "default/b", "2026-12-11" to "default/a1")
        assertEquals(listOf("top", "a"), w.names("@today", visits))
        assertEquals(listOf("top", "b"), w.names("@Yesterday", visits))
        assertEquals(listOf("top", "a", "a1"), w.names("@2026-12-11", visits))
        assertEquals(listOf("top", "a", "b"), w.names("@today @yesterday", visits))
        for (none in listOf("@today b", "@2026-12-12", "@2026-1-5", "@2026-99-99")) assertEquals(none, emptyList<String>(), w.names(none, visits))
    }

    @Test
    fun byLink() {
        val w = world(space("top"), space("a", "top", links = listOf("https://x/pull/12")), space("b", "top", links = listOf("https://x/pull/123/")))
        for (q in listOf("https://x/pull/12", "https://x/pull/12/files", "https://x/pull/12#discussion")) assertEquals(listOf("top", "a"), w.names(q))
        assertEquals(listOf("top", "b"), w.names("https://x/pull/123"))
        for (q in listOf("https://x/pull/1", "https://x/pull/12 b")) assertEquals(emptyList<String>(), w.names(q))
        val o = JSONObject("""{"metadata":{"name":"a","namespace":"default","annotations":{"link.den.mkm.pub/review":" https://x/1\n","other":"https://x/2"}},"spec":{"tags":["t"]}}""")
        val read = World.RESOURCES.getValue("spaces")(o) as Space
        assertEquals(listOf("https://x/1") to listOf("t"), read.links to read.tags)
    }

    @Test
    fun days() {
        assertEquals(LocalDate.of(2026, 12, 31), Days.of(LocalDateTime.of(2027, 1, 1, 3, 59)))
        assertEquals(LocalDate.of(2027, 1, 1), Days.of(LocalDateTime.of(2027, 1, 1, 4, 0)))
        fun pick(filter: String, day: Int) = Days.pick(filter, LocalDate.of(2026, 12, day), today)
        assertEquals("@yesterday #review", pick("@today #review", 13))
        assertEquals("docs @2026-12-11", pick("docs @", 11))
        assertEquals("docs @today", pick("docs ", 14))
        assertEquals("@today", pick("", 14))
        assertNull(Days.word("@someone #tag", today))
        assertEquals(mapOf("default/den-upgrade" to 310, "box/x" to 5), Days.visits("{\n    \"default/den-upgrade\" = 310;\n    \"box/x\" = 5;\n}"))
    }

    @Test
    fun quickSwitch() {
        val w = world(
            space("Work"), space("fleet", "Work"), space("diagram", "fleet", tags = listOf("draw")),
            space("fix the parser", order = 1, links = listOf("https://x/1")), space("old fleet notes", order = 2),
        )
        fun go(q: String, vararg recent: String) = switchTo(spots("", "1", null, w), q, recent.map { "1 default/$it" }).map { it.space.name }
        assertEquals(listOf("old fleet notes", "diagram", "Work"), go("", "old fleet notes", "diagram").take(3))
        assertEquals("a title beats a Space above", listOf("fleet", "old fleet notes", "diagram"), go("fleet"))
        assertEquals(listOf("old fleet notes", "fleet", "diagram"), go("FLEET ", "old fleet notes"))
        assertEquals(listOf("diagram"), go("fleet di"))
        assertEquals(listOf("diagram"), go("#draw"))
        assertEquals(listOf("fix the parser"), go("ftp"))
        assertEquals(listOf("fix the parser"), go("https://x/1/files"))
        assertEquals(emptyList<String>(), go("zzz"))
        val two = spots("a", "1", "mini", w) + spots("b", "2", "studio", w)
        assertEquals("the same Space on two machines", listOf("2 default/fleet", "1 default/fleet"), switchTo(two, "fleet", listOf("2 default/fleet")).take(2).map { it.place })
        assertEquals(listOf("studio / Work / fleet"), switchTo(two, "studio diagram", emptyList()).map { it.above })
    }
}
