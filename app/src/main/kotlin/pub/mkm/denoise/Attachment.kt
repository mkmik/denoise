package pub.mkm.denoise

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException

/** An image or another file to send to the Mac, where it is called [name]. */
class Attachment(val bytes: ByteArray, val name: String) {
    companion object {
        /** The images that coding agents can read. Others, such as a camera's HEIC, become JPEGs. */
        private val TYPES = mapOf("image/png" to "png", "image/jpeg" to "jpg", "image/gif" to "gif", "image/webp" to "webp")
        private const val MAX_MB = 32

        /** Large enough to read small text, and still fits in memory. */
        private const val MAX_SIDE = 4096

        /** Whether [item], from the clipboard or the keyboard, is an image. */
        fun isImage(item: ClipData.Item, resolver: ContentResolver) = item.uri?.let(resolver::getType)?.startsWith("image/") == true

        /** The image on the clipboard, or null. */
        fun copied(context: Context): Uri? {
            val clip = context.getSystemService(ClipboardManager::class.java).primaryClip ?: return null
            return (0 until clip.itemCount).map(clip::getItemAt).find { isImage(it, context.contentResolver) }?.uri
        }

        /** Takes a while, so not on the main thread. */
        fun read(uri: Uri, resolver: ContentResolver): Attachment {
            val type = resolver.getType(uri)
            TYPES[type]?.let { return Attachment(bytes(uri, resolver), "image.$it") }
            if (type?.startsWith("image/") == true) try {
                return Attachment(jpeg(uri, resolver), "image.jpg")
            } catch (_: ImageDecoder.DecodeException) {
                // Such as an SVG. It goes as it is.
            }
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            return Attachment(bytes(uri, resolver), safeName(name.orEmpty()))
        }

        private fun bytes(uri: Uri, resolver: ContentResolver): ByteArray {
            val bytes = resolver.openInputStream(uri)?.use { it.readNBytes((MAX_MB shl 20) + 1) } ?: throw IOException("Android doesn't hand it over")
            if (bytes.size > MAX_MB shl 20) throw IOException("It is larger than $MAX_MB MB")
            return bytes
        }

        private fun jpeg(uri: Uri, resolver: ContentResolver): ByteArray {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) + MAX_SIDE - 1) / MAX_SIDE)
            }
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            bitmap.recycle()
            return out.toByteArray()
        }
    }
}

/**
 * Makes a file's [name], which another app chose, one that is safe to use in a path and to type into
 * a shell. The end stays when it is too long, because it says what kind of file it is.
 */
internal fun safeName(name: String): String =
    name.replace(Regex("[^A-Za-z0-9._-]+"), "_").takeLast(100).trimStart('.', '-').ifEmpty { "file" }

/**
 * Puts [file] into a new file in [folder], on the Mac or, [via] it, on a Host, where only the user
 * can read it. Returns its path, or null if that fails. The system there deletes it some day.
 */
suspend fun Mac.upload(file: Attachment, via: String? = null, folder: String = "/tmp"): String? = run(
    script(
        // Counts, because a connection that drops looks like the end of the image.
        $$"""
        umask 077
        d=$(mktemp -d "$1/denoise.XXXXXX") || exit 1
        f=$d/$2
        head -c "$3" > "$f"
        [ $(wc -c < "$f") -eq "$3" ] && echo "$f" && exit 0
        rm -rf "$d"
        exit 1
        """,
        folder, file.name, "${file.bytes.size}",
    ),
    via, file.bytes,
)
