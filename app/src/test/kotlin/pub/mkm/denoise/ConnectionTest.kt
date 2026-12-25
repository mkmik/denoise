package pub.mkm.denoise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class ConnectionTest {
    init {
        Locale.setDefault(Locale.ENGLISH)
    }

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
        val other = list.map { it.copy(key = "denoise 2") }
        assertEquals(other, Saved.read(Saved.write(other), null))
        // From before there could be several keys.
        assertEquals(listOf(Saved("1", "", "mkm@mac", on = true, key = KeyNote.FIRST)), Saved.read("""[{"id":"1","name":"","address":"mkm@mac","on":true}]""", null))
        assertEquals("8", Saved.newId(list))
        assertEquals("1", Saved.newId(emptyList()))
    }

    @Test
    fun remembersKeys() {
        val list = listOf(KeyNote(KeyNote.FIRST, "denoise", 7, 0), KeyNote("denoise 2", "Pixel 9"), KeyNote("denoise 7", "\"x\"", used = 8))
        assertEquals(list, KeyNote.read(KeyNote.write(list)))
        assertEquals("nobody wrote down when it was used", listOf(KeyNote(KeyNote.FIRST, "denoise", KeyNote.UNKNOWN, KeyNote.UNKNOWN)), KeyNote.read(null))
        assertEquals("denoise 8", KeyNote.newId(list))
        assertEquals("denoise 2", KeyNote.newId(list.take(1)))
        assertEquals("denoise 1", KeyNote.newId(emptyList()))
        assertEquals("my  key", KeyNote.clean(" my\n\tkey\u0000"))
    }

    @Test
    fun remembersFolds() {
        val none = Folds.read(null)
        assertTrue(none.open("1 default/a", usual = true))
        assertFalse(none.open("1 default/a", usual = false))
        val some = none.with("1 default/a", open = false, usual = true).with("1 default/b", open = true, usual = false)
            .with(Folds.machine("1"), open = false, usual = true).with(Folds.host("1", "attic"), open = false, usual = true).with("12 default/a", open = false, usual = true)
        val again = Folds.read(some.write())
        assertEquals(some, again)
        assertFalse(again.open("1 default/a", usual = true))
        assertTrue(again.open("1 default/b", usual = false))
        assertFalse(again.open(Folds.machine("1"), usual = true))
        assertFalse(again.open(Folds.host("1", "attic"), usual = true))
        assertTrue(again.open(Folds.host("12", "attic"), usual = true))
        assertEquals("only the other connection's", none.with("12 default/a", open = false, usual = true), again.without("1"))
        // Back to how it is on the Mac: from now on it follows the Mac.
        assertEquals(none, none.with("1 default/a", open = false, usual = true).with("1 default/a", open = true, usual = true))
    }

    @Test
    fun saysWhen() {
        val now = ZonedDateTime.of(2026, 12, 25, 0, 30, 0, 0, ZoneId.of("Europe/Rome"))
        fun ago(minutes: Long) = whenText(now.minusMinutes(minutes).toInstant().toEpochMilli(), now)
        assertEquals("Today, 00:05", ago(25))
        assertEquals("24 December 2026", ago(35))
        assertEquals("Not yet", whenText(null, now))
        assertEquals("Not known", whenText(KeyNote.UNKNOWN, now))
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
