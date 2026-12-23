package pub.mkm.denoise

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.connectbot.sshlib.SshSigning
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * The phone's SSH key. It is made in the Android Keystore and can't leave it. It signs only
 * for [UNLOCK_SECONDS] after an unlock with fingerprint or screen lock.
 */
class PhoneKey private constructor(private val private: PrivateKey, val blob: ByteArray) {
    /** The line for ~/.ssh/authorized_keys. */
    val line get() = "$TYPE ${Base64.getEncoder().encodeToString(blob)} denoise"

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
        private const val ALIAS = "denoise"
        private const val UNLOCK_SECONDS = 60

        /** Loads the key, or makes it on first use. Fails if the phone has no screen lock. */
        fun load(): PhoneKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!store.containsAlias(ALIAS)) {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                    initialize(
                        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                            .setDigests(KeyProperties.DIGEST_SHA256)
                            .setUserAuthenticationRequired(true)
                            .setUserAuthenticationParameters(
                                UNLOCK_SECONDS,
                                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                            )
                            .build(),
                    )
                }.generateKeyPair()
            }
            return PhoneKey(
                store.getKey(ALIAS, null) as PrivateKey,
                SshSigning.encodePublicKeyBlob(store.getCertificate(ALIAS).publicKey),
            )
        }
    }
}
