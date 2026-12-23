package pub.mkm.denoise

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test
    fun savedNames() {
        for (t in Theme.entries) assertEquals(t, Theme.of(t.name))
        assertEquals(Theme.DARK, Theme.of(null))
        assertEquals(Theme.DARK, Theme.of("a theme of a later version"))
    }

    /** The order that vt.c expects. */
    @Test
    fun terminalColors() {
        val c = Theme.ACME.terminal!!.toArray()
        assertEquals(19, c.size)
        assertEquals(listOf(0x333333, 0xffffec, 0x000000, 0x000000, 0xb13026), c.take(5))
        assertEquals(0x585857, c.last())
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    /** WCAG asks for 4.5 for text, and 3 for large text and symbols. */
    @Test
    fun everythingCanBeRead() {
        for (t in Theme.entries) with(t.colors) {
            fun check(what: String, over: Color, under: Color, least: Float) =
                assertTrue("$t: $what is ${contrast(over, under)}", contrast(over, under) >= least)
            check("text", onSurface, surface, 4.5f)
            check("small text", onSurfaceVariant, surface, 4.5f)
            check("the banner", onSurface, surfaceVariant, 4.5f)
            check("small text on a card", onSurfaceVariant, surfaceContainerHighest, 4.5f)
            check("a menu", onSurface, surfaceContainer, 4.5f)
            check("a link", primary, surface, 4.5f)
            check("a button", onPrimary, primary, 4.5f)
            check("a key", onSecondaryContainer, secondaryContainer, 4.5f)
            check("a box's edge", outline, surface, 3f)
            for (tone in listOf(t.tones.busy, t.tones.waiting, t.tones.error, t.tones.done)) {
                check("a dot", tone, surface, 3f)
                check("a badge", tone, tone.copy(alpha = 0.18f).compositeOver(surface), 3f)
            }
        }
    }
}
