package pub.mkm.denoise

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** A terminal's default colors, as 0xRRGGBB. [palette] is the 16 ANSI colors. */
class TerminalColors(val text: Int, val background: Int, val cursor: Int, val palette: List<Int>) {
    init {
        require(palette.size == 16)
    }

    /** As vt.c takes them. */
    fun toArray() = (listOf(text, background, cursor) + palette).toIntArray()
}

/** The colors for dots and badges. */
class Tones(val busy: Color, val waiting: Color, val error: Color, val done: Color)

/** How the app looks. A null [terminal] leaves libghostty's own colors. The [name] is what gets saved. */
enum class Theme(val label: String, val light: Boolean, val colors: ColorScheme, val tones: Tones, val terminal: TerminalColors?) {
    DARK(
        "Dark", false, darkColorScheme(),
        // dense's colors (SpaceRow.color in its SpaceSidebar.swift), lighter to read on black.
        Tones(busy = Color(0xFF7BA0E0), waiting = Color(0xFFE09A4C), error = Color(0xFFE0706C), done = Color(0xFF6CBF7B)),
        null,
    ),

    /** The terminal is ghostty/themes/acme in mkmik's dotfiles, which dense uses too. The rest of the app goes with it. */
    ACME(
        "Acme", true, acme(),
        // The palette's blue and red. Its yellow and green are too pale for small letters, so these are darker.
        Tones(busy = Color(0xFF3465A4), waiting = Color(0xFF946200), error = Color(0xFFB13026), done = Color(0xFF3F7000)),
        TerminalColors(
            text = 0x333333, background = 0xffffec, cursor = 0x000000,
            palette = listOf(
                0x000000, 0xb13026, 0x508e02, 0xc4a007, 0x3465a4, 0x75507b, 0x13989a, 0x282928,
                0x555555, 0xd83a2f, 0x57932b, 0xfce94f, 0x5f7f9c, 0xb38daf, 0x34e2e2, 0x585857,
            ),
        ),
    );

    companion object {
        /** The theme saved as [name]. A name we don't know, or none, is the default. */
        fun of(name: String?) = entries.find { it.name == name } ?: DARK
    }
}

/** The theme on screen, for what Material has no color for. */
val LocalTheme = staticCompositionLocalOf { Theme.DARK }

private fun acme(): ColorScheme {
    val paper = Color(0xFFFFFFEC)
    val ink = Color(0xFF333333)
    val tag = Color(0xFFEAFFFF) // the bar above an Acme window
    val selection = Color(0xFFEEEDA7)
    val scrollbar = Color(0xFF99994C)
    val blue = Color(0xFF3465A4)
    val red = Color(0xFFB13026)
    return lightColorScheme(
        primary = blue, onPrimary = paper, primaryContainer = tag, onPrimaryContainer = ink,
        secondary = blue, onSecondary = paper, secondaryContainer = selection, onSecondaryContainer = ink,
        tertiary = Color(0xFF75507B), onTertiary = paper, tertiaryContainer = selection, onTertiaryContainer = ink,
        error = red, onError = paper, errorContainer = selection, onErrorContainer = red,
        background = paper, onBackground = ink, surface = paper, onSurface = ink,
        surfaceVariant = tag, onSurfaceVariant = Color(0xFF555555),
        surfaceBright = paper, surfaceDim = selection,
        surfaceContainerLowest = paper, surfaceContainerLow = paper, surfaceContainerHigh = paper,
        // Menus, and cards.
        surfaceContainer = tag, surfaceContainerHighest = tag,
        outline = Color(0xFF76766C), outlineVariant = scrollbar,
    )
}
