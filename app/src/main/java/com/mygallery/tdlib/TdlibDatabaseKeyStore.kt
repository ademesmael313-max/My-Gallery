package com.mygallery.tdlib

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores the TDLib database key as an Android-Keystore-wrapped value.
 *
 * Android Keystore symmetric keys cannot be exported. A random 32-byte TDLib key is therefore
 * generated here, wrapped with an AES-GCM key held by Android Keystore, and only the wrapped
 * value is written to private no-backup storage. The raw key is never written to disk or logged.
 * Any failure fails closed: an unavailable Keystore must never silently select an empty key.
 */
@Singleton
class TdlibDatabaseKeyStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        private const val WRAPPER_ALIAS = "com.mygallery.tdlib.database-wrapper.v1"
        private const val KEY_FILE_NAME = "tdlib-database-key.v1.bin"
        private const val FORMAT_VERSION = 1
        private const val DATABASE_KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }

    private val keyFile: File
        get() = File(context.noBackupFilesDir, KEY_FILE_NAME)

    @Synchronized
    fun hasStoredKey(): Boolean = keyFile.isFile

    /** Returns the Base64 representation expected by TDLib's JSON bytes fields. */
    @Synchronized
    fun getOrCreateEncodedKey(): String {
        val wrapped = readWrappedKey()
        if (wrapped != null) {
            return encodeAndClear(unwrap(wrapped))
        }

        val random = SecureRandom()
        val databaseKey = ByteArray(DATABASE_KEY_BYTES)
        random.nextBytes(databaseKey)
        try {
            val newWrapped = wrap(databaseKey)
            writeWrappedKey(newWrapped)
            // Read back before returning. A successful-looking write must not leave a database
            // that cannot be opened on the next process start.
            val stored = readWrappedKey() ?: throw SecurityException("Secure key storage failed.")
            val encoded = encodeAndClear(unwrap(stored))
            return encoded
        } finally {
            databaseKey.fill(0)
        }
    }

    /** Used only to choose the one-time legacy re-key path; never a reason to delete data. */
    fun databaseDirectoryHasFiles(directory: File): Boolean =
        directory.listFiles().orEmpty().any { it.isFile }

    private fun readWrappedKey(): ByteArray? {
        if (!keyFile.isFile) return null
        return try {
            keyFile.readBytes()
        } catch (_: Exception) {
            throw SecurityException("The secure database key could not be read.")
        }
    }

    private fun writeWrappedKey(bytes: ByteArray) {
        val parent = keyFile.parentFile ?: throw SecurityException("Secure key storage failed.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw SecurityException("Secure key storage failed.")
        }
        val temporary = File(parent, "$KEY_FILE_NAME.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (keyFile.exists() && !keyFile.delete()) {
                throw SecurityException("Secure key storage failed.")
            }
            if (!temporary.renameTo(keyFile)) {
                throw SecurityException("Secure key storage failed.")
            }
        } catch (error: SecurityException) {
            throw error
        } catch (_: Exception) {
            throw SecurityException("Secure key storage failed.")
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        bytes.fill(0)
    }

    private fun wrap(databaseKey: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // The Keystore key requires randomized encryption, so the cipher must generate the IV.
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val iv = cipher.iv ?: throw SecurityException("The secure database key is unavailable.")
        try {
            if (iv.size != IV_BYTES) {
                throw SecurityException("The secure database key is unavailable.")
            }
            val encrypted = cipher.doFinal(databaseKey)
            try {
                return ByteArray(1 + iv.size + encrypted.size).also { output ->
                    output[0] = FORMAT_VERSION.toByte()
                    iv.copyInto(output, destinationOffset = 1)
                    encrypted.copyInto(output, destinationOffset = 1 + iv.size)
                }
            } finally {
                encrypted.fill(0)
            }
        } finally {
            iv.fill(0)
        }
    }

    private fun unwrap(wrapped: ByteArray): ByteArray {
        val headerBytes = 1 + IV_BYTES
        if (wrapped.size <= headerBytes + GCM_TAG_BITS / 8 || wrapped[0] != FORMAT_VERSION.toByte()) {
            throw SecurityException("The secure database key is invalid.")
        }
        return try {
            val iv = wrapped.copyOfRange(1, headerBytes)
            val encrypted = wrapped.copyOfRange(headerBytes, wrapped.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(encrypted)
        } catch (_: Exception) {
            throw SecurityException("The secure database key could not be unlocked.")
        }
    }

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(WRAPPER_ALIAS)) {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    WRAPPER_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generator.generateKey()
        }
        return keyStore.getKey(WRAPPER_ALIAS, null) as? SecretKey
            ?: throw SecurityException("The secure database key is unavailable.")
    }

    private fun encodeAndClear(key: ByteArray): String = try {
        Base64.encodeToString(key, Base64.NO_WRAP)
    } finally {
        key.fill(0)
    }
}
