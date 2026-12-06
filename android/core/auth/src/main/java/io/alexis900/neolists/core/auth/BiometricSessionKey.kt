package io.alexis900.neolists.core.auth

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/** A protected session ready to be unwrapped with a biometric CryptoObject. */
data class ProtectedSessionPayload(
    val wrappedKey: ByteArray,
    val iv: ByteArray,
    val ciphertext: ByteArray,
)

/**
 * Hybrid encryption bound to a biometric Keystore key.
 *
 * The session is encrypted with a random AES-256-GCM key and that key is
 * wrapped with an RSA-OAEP public key. Only the private key can unwrap it, and
 * the Keystore requires user authentication for every private-key operation,
 * so the session cannot be read without BiometricPrompt.CryptoObject.
 */
object BiometricSessionKey {
    private const val ALIAS = "neolist_session_rsa_v3"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAPPED_LENGTH_BYTES = 2
    private const val IV_BYTES = 12
    /**
     * Keystore authorizes the MGF1 digest per key. API 35+ lets us request
     * SHA-256; older providers only authorize the default MGF1-SHA1, so the
     * parameter spec must be left to the provider there.
     */
    private val OAEP: OAEPParameterSpec? =
        if (Build.VERSION.SDK_INT >= 35) {
            OAEPParameterSpec(
                "SHA-256",
                "MGF1",
                MGF1ParameterSpec.SHA256,
                PSource.PSpecified.DEFAULT,
            )
        } else {
            null
        }

    class Invalidated : Exception("biometric key was invalidated")

    fun encrypt(plaintext: ByteArray): String {
        val aesKey = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { java.security.SecureRandom().nextBytes(it) }
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(aesKey, "AES"),
            GCMParameterSpec(128, iv),
        )
        val ciphertext = aes.doFinal(plaintext)

        val rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        if (OAEP != null) rsa.init(Cipher.ENCRYPT_MODE, publicKey(), OAEP) else rsa.init(Cipher.ENCRYPT_MODE, publicKey())
        val wrapped = rsa.doFinal(aesKey)

        val buffer = ByteBuffer.allocate(WRAPPED_LENGTH_BYTES + wrapped.size + IV_BYTES + ciphertext.size)
        buffer.putShort(wrapped.size.toShort())
        buffer.put(wrapped)
        buffer.put(iv)
        buffer.put(ciphertext)
        return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
    }

    fun decode(payload: String): ProtectedSessionPayload {
        val raw = Base64.decode(payload, Base64.NO_WRAP)
        val buffer = ByteBuffer.wrap(raw)
        val wrappedLength = buffer.short.toInt() and 0xffff
        val wrapped = ByteArray(wrappedLength).also(buffer::get)
        val iv = ByteArray(IV_BYTES).also(buffer::get)
        val ciphertext = ByteArray(buffer.remaining()).also(buffer::get)
        return ProtectedSessionPayload(wrapped, iv, ciphertext)
    }

    fun createDecryptCipher(): Cipher {
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        try {
            if (OAEP != null) {
                cipher.init(Cipher.DECRYPT_MODE, privateKey(), OAEP)
            } else {
                cipher.init(Cipher.DECRYPT_MODE, privateKey())
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw Invalidated()
        }
        return cipher
    }

    fun decrypt(payload: ProtectedSessionPayload, cipher: Cipher): ByteArray {
        val aesKey = try {
            cipher.doFinal(payload.wrappedKey)
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw Invalidated()
        }
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(aesKey, "AES"),
            GCMParameterSpec(128, payload.iv),
        )
        return aes.doFinal(payload.ciphertext)
    }

    fun clear() {
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    private fun publicKey(): PublicKey {
        ensureKey()
        return keyStore().getCertificate(ALIAS)?.publicKey
            ?: throw Invalidated()
    }

    private fun privateKey(): PrivateKey {
        ensureKey()
        return try {
            keyStore().getKey(ALIAS, null) as PrivateKey
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw Invalidated()
        } catch (_: java.security.UnrecoverableKeyException) {
            throw Invalidated()
        }
    }

    private fun ensureKey() {
        val store = keyStore()
        if (store.containsAlias(ALIAS)) return
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setDigests(
                KeyProperties.DIGEST_SHA1,
                KeyProperties.DIGEST_SHA256,
                KeyProperties.DIGEST_SHA512,
            )
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        // setMgf1Digests is API 35+; compileSdk 34 exposes it only by reflection.
        if (Build.VERSION.SDK_INT >= 35) {
            runCatching {
                KeyGenParameterSpec.Builder::class.java
                    .getMethod("setMgf1Digests", Array<String>::class.java)
                    .invoke(builder, arrayOf(KeyProperties.DIGEST_SHA256))
            }
        }
        generator.initialize(builder.build())
        generator.generateKeyPair()
    }

    private fun keyStore(): KeyStore =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }
}
