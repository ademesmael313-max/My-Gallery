package com.mygallery.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import dagger.hilt.android.qualifiers.ApplicationContext

/** AES-GCM encryption for biometric embeddings and face thumbnails, backed by Android Keystore. */
@Singleton
class FaceDataCipher @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    data class Encrypted(val ciphertext: ByteArray, val iv: ByteArray)

    private val keyStore: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized
    private fun key(): SecretKey {
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val specification = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(specification)
        return generator.generateKey()
    }

    fun encrypt(plaintext: ByteArray): Encrypted {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Randomized Keystore keys reject caller-provided IVs during encryption.
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
            ?: throw IllegalStateException("The encryption IV is unavailable.")
        require(iv.size == GCM_IV_BYTES) { "Invalid encryption IV size." }
        return Encrypted(cipher.doFinal(plaintext), iv)
    }

    fun decrypt(ciphertext: ByteArray, iv: ByteArray): ByteArray {
        require(iv.size == GCM_IV_BYTES) { "Invalid face-data IV." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    fun encryptString(value: String): Encrypted = encrypt(value.toByteArray(Charsets.UTF_8))
    fun decryptString(value: Encrypted): String = String(decrypt(value.ciphertext, value.iv), Charsets.UTF_8)

    /** Deleting the key makes any accidentally retained ciphertext unusable as well. */
    @Synchronized
    fun deleteKey() {
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }

    private companion object {
        const val KEY_ALIAS = "com.mygallery.face_data_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
