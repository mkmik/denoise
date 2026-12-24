package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class RecentTest {
    private class Thing(val name: String, var busy: Boolean = false)

    private val dropped = mutableListOf<String>()
    private val recent = Recent<Thing>(3, { !it.busy }) { dropped += it.name }
    private fun get(name: String) = recent.get(name) { Thing(name) }

    @Test
    fun dropsTheLeastRecentlyUsed() {
        val a = get("a")
        get("b")
        get("c")
        assertSame(a, get("a"))
        get("d")
        assertEquals(listOf("b"), dropped)
        assertEquals(listOf("c", "a", "d"), recent.list().map { it.name })
    }

    @Test
    fun keepsWhatIsBusy() {
        for (n in listOf("a", "b", "c")) get(n).busy = true
        get("d").busy = true
        assertEquals(emptyList<String>(), dropped)
        recent.list().forEach { it.busy = false }
        get("e")
        assertEquals(listOf("a", "b"), dropped)
    }

    @Test
    fun clears() {
        get("a").busy = true
        get("b")
        recent.clear()
        assertEquals(listOf("a", "b"), dropped)
        assertEquals(0, recent.list().size)
    }
}
