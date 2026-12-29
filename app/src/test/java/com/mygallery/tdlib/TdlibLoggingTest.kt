package com.mygallery.tdlib

import org.junit.Assert.assertEquals
import org.junit.Test

class TdlibLoggingTest {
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
