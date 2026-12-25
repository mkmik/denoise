package pub.mkm.denoise

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** A font for terminals. When it has no [bold], its letters are thickened. The [id] is what gets saved. */
class Face(val id: String, val label: String, val regular: Typeface, val bold: Typeface? = null)

/**
 * The fonts to choose from. Android has no fonts that a user installs for all apps, so denoise
 * brings one, and can keep a copy of one from a file.
 */
class Faces(private val context: Context) {
    val default = Face("", "Default", Typeface.MONOSPACE)

    /** One file with all weights. Null if this Android can't read it. */
    val inconsolata by lazy { runCatching(::bundled).onFailure { Log.e(TAG, "font", it) }.getOrNull() }

    private fun bundled(): Face {
        fun weight(w: Int) = Font.Builder(context.resources, R.font.inconsolata).setFontVariationSettings("'wght' $w").setWeight(w).build()
        val all = typeface(weight(400), weight(700))
        return Face("inconsolata", "Inconsolata", all, Typeface.create(all, Typeface.BOLD))
    }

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

    private fun read(file: File, name: String) = Face("file", name, typeface(Font.Builder(file).build()))

    /** What the [fonts] lack comes from Android's own. */
    private fun typeface(vararg fonts: Font): Typeface {
        val family = FontFamily.Builder(fonts[0])
        for (font in fonts.drop(1)) family.addFont(font)
        return Typeface.CustomFallbackBuilder(family.build()).setSystemFallback("monospace").build()
    }
}
