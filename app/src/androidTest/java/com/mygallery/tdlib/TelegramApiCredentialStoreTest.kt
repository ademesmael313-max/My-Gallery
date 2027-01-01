package com.mygallery.tdlib

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mygallery.core.tdlib.TelegramApiCredentials
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class TelegramApiCredentialStoreTest {
    @Test
    fun `replacing saved credentials remains readable`() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "com.mygallery.telegram.api-credentials-wrapper.v1"
        val hadAlias = keyStore.containsAlias(alias)
        val directory = File(appContext.cacheDir, "telegram-credential-test-${System.nanoTime()}")
        check(directory.mkdirs()) { "Could not create isolated credential test directory." }
        val isolatedContext = object : ContextWrapper(appContext) {
            override fun getNoBackupFilesDir(): File = directory
        }
        val store = TelegramApiCredentialStore(isolatedContext)

        try {
            val first = TelegramApiCredentials(12345, "first-test-hash")
            val second = TelegramApiCredentials(67890, "second-test-hash")
            store.write(first)
            assertEquals(first, store.read())

            // The second write replaces an existing destination, which is the path that must not
            // depend on java.nio.file atomic-move provider behavior.
            store.write(second)
            assertEquals(second, store.read())
        } finally {
            directory.deleteRecursively()
            if (!hadAlias && keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }
}
