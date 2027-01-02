package pub.mkm.denoise

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How thick a font's letters are, where 400 is normal, and how wide, in percent. */
data class Look(val weight: Int = 400, val width: Int = 100)

/**
 * A font for terminals. When it has no [bold], its letters are thickened. The [id] is what gets
 * saved. It comes from [font], except for Android's own, and [axes] says what can change in that.
 */
class Face(
    val id: String, val label: String, val regular: Typeface, val bold: Typeface? = null, private val symbols: Typeface? = null,
    val look: Look = Look(), val font: Font? = null, private val axes: Map<String, IntRange> = emptyMap(),
) {
    /** The weights that it can have, or null if it has just one. */
    val weights get() = axes[WEIGHT]

    /** The widths that it can have. Each font has some, see [scale]. */
    val widths get() = axes[WIDTH]?.let { maxOf(it.first, WIDTHS.first)..minOf(it.last, WIDTHS.last) }?.takeIf { !it.isEmpty() } ?: WIDTHS

    /** How much to stretch the letters sideways. Only for a font that has no widths of its own. */
    val scale get() = if (WIDTH in axes) 1f else look.width / 100f

    /** What to draw [char] with instead, if anything. */
    fun symbol(char: Int): Typeface? = if (char in 0x2300..0x2bff && SYMBOLS.indexOf(char.toChar()) >= 0) symbols else null

    companion object {
        const val WEIGHT = "wght"
        const val WIDTH = "wdth"

        /** Narrower or wider than this, letters are hard to read. */
        private val WIDTHS = 70..130

        /**
         * Android draws these as colorful pictures that are too wide for a terminal, or not at
         * all. The font `symbols` has just these: they come from Noto Sans Symbols 2, made
         * smaller to fit one cell.
         */
        private const val SYMBOLS = "⌨⏏⏭⏮⏯⏱⏲⏴⏵⏶⏷⏸⏹⏺⏻⏼⏽⏾▪▫▶◀◻◼☀☁☂☃☄☎☑☘☝☠☢☣♟♠♣♥♦♨⚠⛈⛏⛑⛓✂✈✉✌✍✏✒✔✖✳✴❄❇❣❤➡⬅⬆⬇"
    }
}

/** What can change in the font in [file], and how far: nothing, unless it is a variable font. */
internal fun fontAxes(file: ByteBuffer): Map<String, IntRange> {
    val b = file.duplicate().order(ByteOrder.BIG_ENDIAN)
    fun short(at: Int) = b.getShort(at).toInt() and 0xffff
    fun tag(at: Int) = String(CharArray(4) { (b.get(at + it).toInt() and 0xff).toChar() })
    // A file with more than one font starts with where they are.
    val start = if (tag(0) == "ttcf") b.getInt(12) else 0
    val record = (0 until short(start + 4)).map { start + 12 + it * 16 }.find { tag(it) == "fvar" } ?: return emptyMap()
    val table = b.getInt(record + 8)
    val first = table + short(table + 4)
    val size = short(table + 10)
    // The numbers have 16 bits after the point.
    return (0 until short(table + 8)).map { first + it * size }.associate { tag(it) to ((b.getInt(it + 4) shr 16)..(b.getInt(it + 12) shr 16)) }
}

/**
 * The fonts to choose from. Android has no fonts that a user installs for all apps, so denoise
 * brings some, and can keep a copy of one from a file.
 */
class Faces(private val context: Context) {
    private val symbols by lazy { runCatching { context.resources.getFont(R.font.symbols) }.onFailure { Log.e(TAG, "font", it) }.getOrNull() }

    val default = Face("", "Default", Typeface.MONOSPACE, symbols = symbols)

    val inconsolata by lazy { bundled("inconsolata", "Inconsolata", R.font.inconsolata) }
    val mapleMono by lazy { bundled("maple-mono", "Maple Mono", R.font.maple_mono) }

    /** The ones that come with denoise. */
    val bundled get() = listOfNotNull(inconsolata, mapleMono)

    /** The font in [resource], one file with all weights. Null if this Android can't read it. */
    private fun bundled(id: String, label: String, resource: Int): Face? = runCatching {
        build(id, label, Font.Builder(context.resources, resource).build())
    }.onFailure { Log.e(TAG, "font", it) }.getOrNull()

    private val file = File(context.filesDir, "font")

    /** The one that was read from a file, called [name], if there is any. */
    fun own(name: String?): Face? = if (name == null || !file.exists()) null else runCatching { read(file, name) }.getOrNull()

    /** Keeps a copy of the font at [uri] instead of the one before. Fails when it isn't a font. */
    suspend fun copy(uri: Uri): Face = withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty().substringBeforeLast('.').ifEmpty { "My font" }
        val new = File(context.filesDir, "font.new")
        try {
            val from = context.contentResolver.openInputStream(uri) ?: throw IOException("can't open it")
            from.use { new.outputStream().use { to -> it.copyTo(to) } }
            read(new, name)
            // The one before may still be in use. It is, until nobody needs it: this only takes its name.
            if (!new.renameTo(file)) throw IOException("can't keep it")
            read(file, name)
        } finally {
            new.delete()
        }
    }

    private fun read(file: File, name: String) = build("file", name, Font.Builder(file).build())

    /** The same font with another [look], or the nearest one that it can have. */
    fun tune(face: Face, look: Look): Face {
        val near = Look(face.weights?.let { look.weight.coerceIn(it) } ?: 400, look.width.coerceIn(face.widths))
        return when {
            near == face.look -> face
            face.font == null -> Face(face.id, face.label, face.regular, symbols = symbols, look = near)
            else -> build(face.id, face.label, face.font, near)
        }
    }

    private fun build(id: String, label: String, font: Font, look: Look = Look()): Face {
        val axes = runCatching { fontAxes(font.buffer) }.onFailure { Log.w(TAG, "font", it) }.getOrDefault(emptyMap())
        // Android chooses between the two by [name], which says nothing about how thick they are.
        fun cut(name: Int, weight: Int): Font {
            val settings = listOfNotNull(
                axes[Face.WEIGHT]?.let { "'${Face.WEIGHT}' ${weight.coerceIn(it)}" },
                axes[Face.WIDTH]?.let { "'${Face.WIDTH}' ${look.width.coerceIn(it)}" },
            )
            return if (settings.isEmpty()) font else Font.Builder(font).setFontVariationSettings(settings.joinToString()).setWeight(name).build()
        }
        val regular = cut(400, look.weight)
        if (Face.WEIGHT !in axes) return Face(id, label, typeface(regular), null, symbols, look, font, axes)
        val all = typeface(regular, cut(700, look.weight + BOLDER))
        return Face(id, label, all, Typeface.create(all, Typeface.BOLD), symbols, look, font, axes)
    }

    /** What the [fonts] lack comes from Android's own. */
    private fun typeface(vararg fonts: Font): Typeface {
        val family = FontFamily.Builder(fonts[0])
        for (font in fonts.drop(1)) family.addFont(font)
        return Typeface.CustomFallbackBuilder(family.build()).setSystemFallback("monospace").build()
    }

    private companion object {
        /** How much more weight bold text has: what is usual between regular, 400, and bold, 700. */
        const val BOLDER = 300
    }
}
