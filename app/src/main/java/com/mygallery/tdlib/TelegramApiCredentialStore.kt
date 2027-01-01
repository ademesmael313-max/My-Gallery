package com.mygallery.tdlib

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import com.mygallery.core.tdlib.TelegramApiCredentials
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android-Keystore-wrapped storage for app-entered Telegram API credentials.
 *
 * Only the wrapped bytes are written to private no-backup storage. The API hash is never included
 * in logs, source, or build configuration. A failed Keystore or file operation fails closed.
 */
@Singleton
class TelegramApiCredentialStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    companion object {
        private const val WRAPPER_ALIAS = "com.mygallery.telegram.api-credentials-wrapper.v1"
        private const val FILE_NAME = "telegram-api-credentials.v1.bin"
        private const val FORMAT_VERSION = 1
        private const val IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }

    private val credentialFile: File
        get() = File(context.noBackupFilesDir, FILE_NAME)

    @Synchronized
    fun read(): TelegramApiCredentials? {
        if (!credentialFile.isFile) return null
        val wrapped = try {
            credentialFile.readBytes()
        } catch (_: Exception) {
            throw SecurityException("The secure Telegram credentials could not be read.")
        }
        val plaintext = try {
            unwrap(wrapped)
        } catch (_: Exception) {
            throw SecurityException("The secure Telegram credentials could not be unlocked.")
        }
        return try {
            decodeTelegramApiCredentials(plaintext)
        } catch (_: Exception) {
            throw SecurityException("The secure Telegram credentials are invalid.")
        } finally {
            plaintext.fill(0)
            wrapped.fill(0)
        }
    }

    @Synchronized
    fun write(credentials: TelegramApiCredentials) {
        val plaintext = encodeTelegramApiCredentials(credentials)
        try {
            val wrapped = wrap(plaintext)
            try {
                writeWrapped(wrapped)
            } finally {
                wrapped.fill(0)
            }

            // Do not report success until the encrypted value can be unlocked again. This catches
            // a failed atomic replacement or an unavailable Keystore before TDLib uses the pair.
            val stored = read() ?: throw SecurityException("Secure Telegram credential storage failed.")
            if (stored.apiId != credentials.apiId || stored.apiHash != credentials.apiHash) {
                throw SecurityException("Secure Telegram credential storage verification failed.")
            }
        } finally {
            plaintext.fill(0)
        }
    }

    private fun writeWrapped(bytes: ByteArray) {
        val parent = credentialFile.parentFile
            ?: throw SecurityException("Secure Telegram credential storage failed.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw SecurityException("Secure Telegram credential storage failed.")
        }
        val temporary = File(parent, "$FILE_NAME.tmp")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            // POSIX rename atomically replaces an existing destination on Android. Unlike
            // Files.move(ATOMIC_MOVE), it does not ignore REPLACE_EXISTING or depend on a
            // java.nio.file provider that some Android devices implement inconsistently.
            Os.rename(temporary.absolutePath, credentialFile.absolutePath)
        } catch (error: SecurityException) {
            throw error
        } catch (_: Exception) {
            throw SecurityException("Secure Telegram credential storage failed.")
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun wrap(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // This key requires randomized encryption. Android rejects a caller-supplied IV in
        // ENCRYPT_MODE, so let the Keystore-backed cipher generate it and persist cipher.iv.
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val iv = cipher.iv
            ?: throw SecurityException("The secure Telegram credential key is unavailable.")
        try {
            if (iv.size != IV_BYTES) {
                throw SecurityException("The secure Telegram credential key is unavailable.")
            }
            val encrypted = cipher.doFinal(plaintext)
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
        if (wrapped.size <= headerBytes + GCM_TAG_BITS / 8 ||
            wrapped[0] != FORMAT_VERSION.toByte()
        ) {
            throw SecurityException("The secure Telegram credentials are invalid.")
        }
        val iv = wrapped.copyOfRange(1, headerBytes)
        val encrypted = wrapped.copyOfRange(headerBytes, wrapped.size)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(encrypted)
        } catch (_: Exception) {
            throw SecurityException("The secure Telegram credentials could not be unlocked.")
        } finally {
            iv.fill(0)
            encrypted.fill(0)
        }
    }

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(WRAPPER_ALIAS)) {
            val generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                "AndroidKeyStore",
            )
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
            ?: throw SecurityException("The secure Telegram credential key is unavailable.")
    }
}
