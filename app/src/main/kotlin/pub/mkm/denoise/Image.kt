package pub.mkm.denoise

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException

/** An image to send to the Mac. [type] is the end of its file's name. */
class Image(val bytes: ByteArray, val type: String) {
    companion object {
        /** What coding agents can read. Everything else, such as a camera's HEIC, becomes a JPEG. */
        private val TYPES = mapOf("image/png" to "png", "image/jpeg" to "jpg", "image/gif" to "gif", "image/webp" to "webp")
        private const val MAX_MB = 32

        /** Large enough to read small text, and still fits in memory. */
        private const val MAX_SIDE = 4096

        fun isAt(uri: Uri, resolver: ContentResolver) = resolver.getType(uri)?.startsWith("image/") == true

        /** Takes a while, so not on the main thread. */
        fun read(uri: Uri, resolver: ContentResolver): Image {
            val type = TYPES[resolver.getType(uri)]
            if (type != null) {
                val bytes = resolver.openInputStream(uri)?.use { it.readNBytes((MAX_MB shl 20) + 1) } ?: throw IOException("Android doesn't hand it over")
                if (bytes.size > MAX_MB shl 20) throw IOException("It is larger than $MAX_MB MB")
                return Image(bytes, type)
            }
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) + MAX_SIDE - 1) / MAX_SIDE)
            }
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            bitmap.recycle()
            return Image(out.toByteArray(), "jpg")
        }
    }
}

/**
 * Puts [image] into a new file in [folder], on the Mac or, [via] it, on a Host, where only the user
 * can read it. Returns its path, or null if that fails. The system there deletes it some day.
 */
suspend fun Mac.upload(image: Image, via: String? = null, folder: String = "/tmp"): String? = run(
    script(
        // Counts, because a connection that drops looks like the end of the image.
        $$"""
        umask 077
        d=$(mktemp -d "$1/denoise.XXXXXX") || exit 1
        f=$d/image.$2
        head -c "$3" > "$f"
        [ $(wc -c < "$f") -eq "$3" ] && echo "$f" && exit 0
        rm -rf "$d"
        exit 1
        """,
        folder, image.type, "${image.bytes.size}",
    ),
    via, image.bytes,
)
