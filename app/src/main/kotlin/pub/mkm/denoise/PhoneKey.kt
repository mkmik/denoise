package pub.mkm.denoise

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import org.connectbot.sshlib.SshSigning
import org.json.JSONArray
import org.json.JSONObject
import java.security.InvalidKeyException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** What we remember about a key: its [id] in the Keystore, what the user calls it, and when it was last used and copied, in ms. Null is never, 0 is [UNKNOWN]. */
data class KeyNote(val id: String, val name: String, val used: Long? = null, val copied: Long? = null) {
    companion object {
        /** The id of the first key. It was the only one once, and then connections didn't say which key they use. */
        const val FIRST = "denoise"
        const val UNKNOWN = 0L

        fun write(list: List<KeyNote>): String = JSONArray(
            // A null is left out.
            list.map { JSONObject().put("id", it.id).put("name", it.name).put("used", it.used).put("copied", it.copied) },
        ).toString()

        /** Reads what [write] wrote. Without it, there may be the one key from before denoise wrote this. */
        fun read(text: String?): List<KeyNote> {
            if (text == null) return listOf(KeyNote(FIRST, "denoise", UNKNOWN, UNKNOWN))
            fun JSONObject.time(name: String) = if (has(name)) getLong(name) else null
            return JSONArray(text).objects().map { KeyNote(it.getString("id"), it.getString("name"), it.time("used"), it.time("copied")) }
        }

        /** An id that none of [list] has. */
        fun newId(list: List<KeyNote>) = "$FIRST ${(list.mapNotNull { it.id.substringAfter(' ', "1").toIntOrNull() }.maxOrNull() ?: 0) + 1}"

        /** [name] as it can stand at the end of a line in authorized_keys. */
        fun clean(name: String) = name.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
    }
}

/**
 * One of the phone's SSH keys. It is made in the Android Keystore and can't leave it. One that
 * [asks] signs only for [UNLOCK_SECONDS] after an unlock with fingerprint or screen lock, be it of
 * the phone or in denoise. That is part of the key: Android doesn't let anyone change it.
 */
class PhoneKey private constructor(val note: KeyNote, private val private: PrivateKey, val blob: ByteArray, val asks: Boolean, val made: Long) {
    val id get() = note.id
    val name get() = note.name

    /** The line for ~/.ssh/authorized_keys, up to the name. */
    val public get() = "$TYPE ${Base64.getEncoder().encodeToString(blob)}"

    /** That line. */
    val line get() = "$public $name"

    fun with(note: KeyNote) = PhoneKey(note, private, blob, asks, made)

    /** Whether it needs an unlock before it can sign. */
    val locked get() = asks && try {
        Signature.getInstance("SHA256withECDSA").initSign(private)
        false
    } catch (e: InvalidKeyException) {
        // It can also be gone for good, because the screen lock was removed. Then sign() says so.
        e is UserNotAuthenticatedException
    }

    fun sign(data: ByteArray): ByteArray {
        val der = Signature.getInstance("SHA256withECDSA").run {
            initSign(private)
            update(data)
            sign()
        }
        return SshSigning.encodeEcdsaSignature(TYPE, der)
    }

    companion object {
        const val TYPE = "ecdsa-sha2-nistp256"
        private const val STORE = "AndroidKeyStore"
        private const val UNLOCK_SECONDS = 60
        private val store get() = KeyStore.getInstance(STORE).apply { load(null) }

        /** The key that [note] is about, or null if it is gone. */
        fun load(note: KeyNote): PhoneKey? {
            val store = store
            val private = store.getKey(note.id, null) as? PrivateKey ?: return null
            val info = KeyFactory.getInstance(private.algorithm, STORE).getKeySpec(private, KeyInfo::class.java)
            return PhoneKey(
                note, private, SshSigning.encodePublicKeyBlob(store.getCertificate(note.id).publicKey),
                info.isUserAuthenticationRequired, store.getCreationDate(note.id)?.time ?: KeyNote.UNKNOWN,
            )
        }

        /** Makes a key. One that [asks] fails if the phone has no screen lock. */
        fun make(note: KeyNote, asks: Boolean): PhoneKey {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE).apply {
                initialize(
                    KeyGenParameterSpec.Builder(note.id, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .apply {
                            if (asks) setUserAuthenticationRequired(true)
                                .setUserAuthenticationParameters(UNLOCK_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                        }
                        .build(),
                )
            }.generateKeyPair()
            return load(note)!!
        }

        fun delete(id: String) = store.deleteEntry(id)
    }
}
