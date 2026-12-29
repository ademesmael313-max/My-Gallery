package com.mygallery.tdlib

import org.drinkless.tdlib.JsonClient
import org.json.JSONObject

/** TDLib logging is disabled before the first client is created. */
internal object TdlibLogging {
    fun disableNativeLogging() {
        requireOk(JsonClient.execute(emptyLogStreamRequest().toString()))
        requireOk(JsonClient.execute(fatalOnlyVerbosityRequest().toString()))
    }

    internal fun emptyLogStreamRequest(): JSONObject = JSONObject()
        .put("@type", "setLogStream")
        .put(
            "log_stream",
            JSONObject().put("@type", "logStreamEmpty"),
        )

    internal fun fatalOnlyVerbosityRequest(): JSONObject = JSONObject()
        .put("@type", "setLogVerbosityLevel")
        .put("new_verbosity_level", 0)

    private fun requireOk(response: String?) {
        if (response.isNullOrBlank()) {
            throw IllegalStateException("TDLib logging could not be disabled.")
        }
        val result = JSONObject(response)
        if (result.optString("@type", "") != "ok") {
            // Do not include the native response: it can contain request data or paths.
            throw IllegalStateException("TDLib logging could not be disabled.")
        }
    }
}
