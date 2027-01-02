package com.mygallery.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TdlibLoggingTest {
    @Test
    fun galleryFailureLogIncludesLocationButNotSensitiveExceptionText() {
        val error = IllegalStateException("https://example.test secret-key file-123")
        error.stackTrace = arrayOf(
            StackTraceElement(
                "com.mygallery.tdlib.TdlibDownloadHandler",
                "downloadFileById",
                "TdlibDownloadHandler.kt",
                852,
            ),
        )

        val message = galleryDownloadFailureMessage(error)

        assertTrue(message.contains("downloadFileById:852"))
        assertFalse(message.contains("https://"))
        assertFalse(message.contains("secret-key"))
        assertFalse(message.contains("file-123"))
    }

    @Test
    fun nativeLoggingRequestsUseAnEmptyStreamAndFatalOnlyVerbosity() {
        val stream = TdlibLogging.emptyLogStreamRequest()
        assertEquals("setLogStream", stream.optString("@type"))
        assertEquals(
            "logStreamEmpty",
            stream.getJSONObject("log_stream").optString("@type"),
        )

        val verbosity = TdlibLogging.fatalOnlyVerbosityRequest()
        assertEquals("setLogVerbosityLevel", verbosity.optString("@type"))
        assertEquals(0, verbosity.optInt("new_verbosity_level", -1))
    }
}
