package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionTest {
    /** Before denoise knew several connections, it only had an address. */
    @Test
    fun takesOverTheOldAddress() {
        assertEquals(listOf(Saved("1", "", "mkm@mac:22", on = true)), Saved.read(null, "mkm@mac:22"))
        assertEquals(emptyList<Saved>(), Saved.read(null, null))
        assertEquals(emptyList<Saved>(), Saved.read(null, ""))
        // Only once: whoever removed it doesn't want it back.
        assertEquals(emptyList<Saved>(), Saved.read(Saved.write(emptyList()), "mkm@mac:22"))
    }

    @Test
    fun remembers() {
        val list = listOf(Saved("1", "", "mkm@mac", on = true), Saved("7", "The \"big\" one", "root@10.0.0.1:2222", on = false))
        assertEquals(list, Saved.read(Saved.write(list), null))
        assertEquals("8", Saved.newId(list))
        assertEquals("1", Saved.newId(emptyList()))
    }

    @Test
    fun labels() {
        assertEquals("mac", Saved("1", "", "mkm@mac:22", on = true).label)
        assertEquals("mac:2222", Saved("1", "", "mkm@mac:2222", on = true).label)
        assertEquals("Work", Saved("1", "Work", "mkm@mac", on = true).label)
    }

    @Test
    fun addresses() {
        assertEquals(Address("mkm", "mac", 22), Address.parse("mkm@mac"))
        assertEquals(Address.parse("mkm@mac"), Address.parse("mkm@mac:22"))
        for (bad in listOf("", "mac", "mkm@", "mkm@mac:", "mkm@mac:0", "mkm@mac:70000", "a b@mac")) assertNull(bad, Address.parse(bad))
    }

    @Test
    fun theNotificationSaysHowAllAreDoing() {
        val none = emptyList<String>()
        assertEquals("Connected to a" to null, Alerts.summary(listOf("a"), none, none))
        assertEquals("Connected to a, b" to "Not to c.", Alerts.summary(listOf("a", "b"), listOf("c"), none))
        assertEquals("Connecting to c…" to null, Alerts.summary(none, listOf("c"), none))
        val unlock = "Unlock the phone or open denoise to connect again."
        assertEquals("Not connected to a" to unlock, Alerts.summary(none, none, listOf("a")))
        assertEquals("Connected to a" to "Not to b. $unlock", Alerts.summary(listOf("a"), none, listOf("b")))
    }
}
