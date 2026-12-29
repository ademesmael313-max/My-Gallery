package com.mygallery.tdlib

import android.content.Context
import android.os.Build
import com.mygallery.core.tdlib.FloodWaitPolicy
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.drinkless.tdlib.JsonClient
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Official TDLib JSONJava implementation.
 *
 * The native library is deliberately loaded here, rather than allowing JsonClient's static
 * initializer to fail during class loading. All expected setup failures become TdlibState.ERROR.
 */
@Singleton
class AndroidTdlibController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val config: TdlibConfig,
) : TdlibController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val closeRequested = AtomicBoolean(false)
    private val parametersSent = AtomicBoolean(false)
    private val requestIds = AtomicLong(0L)
    private val pendingRequests = ConcurrentHashMap<String, PendingRequest>()
    private val mutableState = MutableStateFlow(TdlibState())

    override val state: StateFlow<TdlibState> = mutableState.asStateFlow()

    @Volatile
    private var clientId: Int? = null

    override fun start() {
        if (closeRequested.get() || !started.compareAndSet(false, true)) return
        mutableState.value = TdlibState(status = TdlibStatus.STARTING)
        scope.launch { initialize() }
    }

    private suspend fun initialize() {
        val apiId = config.apiId
        when {
            apiId == null || apiId <= 0 -> {
                fail("Add a valid telegram.api_id to the ignored local.properties file.")
                return
            }
            config.apiHash.isBlank() -> {
                fail("Add telegram.api_hash to the ignored local.properties file.")
                return
            }
        }

        try {
            // JsonClient also loads this library in its static initializer. Loading it here
            // lets us catch a missing/ incompatible ABI before touching any native method.
            System.loadLibrary("tdjsonjava")
            val id = JsonClient.createClientId()
            clientId = id
            scope.launch { receiveLoop(id) }
            sendRequest(
                id,
                JSONObject()
                    .put("@type", "getOption")
                    .put("name", "version"),
            )
        } catch (error: UnsatisfiedLinkError) {
            fail("TDLib native library is missing or incompatible with this device ABI.")
        } catch (error: LinkageError) {
            fail("TDLib native library could not be linked: ${error.message ?: "linkage error"}")
        } catch (error: Exception) {
            fail("TDLib could not start: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private suspend fun receiveLoop(id: Int) {
        try {
            while (currentCoroutineContext().isActive) {
                // receive is blocking, but only this single thread may call it concurrently.
                val json = JsonClient.receive(1.0) ?: continue
                val update = JSONObject(json)
                val extra = update.optString("@extra", "")
                val pending = if (extra.isEmpty()) null else pendingRequests[extra]

                when (update.optString("@type", "")) {
                    "updateAuthorizationState" -> {
                        handleAuthorization(update.getJSONObject("authorization_state"), id)
                    }
                    "error" -> handleError(update, id, extra, pending)
                    else -> if (extra.isNotEmpty()) {
                        // A non-error response completes the request, including Ok responses.
                        pendingRequests.remove(extra)
                    }
                }
            }
        } catch (error: JSONException) {
            fail("TDLib returned an invalid JSON response.")
        } catch (error: Exception) {
            if (currentCoroutineContext().isActive) {
                fail("TDLib update loop stopped: ${error.message ?: error.javaClass.simpleName}")
            }
        } catch (error: LinkageError) {
            if (currentCoroutineContext().isActive) {
                fail("TDLib native update loop stopped: ${error.message ?: "linkage error"}")
            }
        }
    }

    private fun handleAuthorization(authorization: JSONObject, id: Int) {
        val type = authorization.optString("@type", "")
        val status = when (type) {
            "authorizationStateWaitTdlibParameters" -> TdlibStatus.WAITING_FOR_PARAMETERS
            "authorizationStateWaitPhoneNumber" -> TdlibStatus.WAITING_FOR_PHONE_NUMBER
            "authorizationStateWaitCode", "authorizationStateWaitEmailCode" ->
                TdlibStatus.WAITING_FOR_CODE
            "authorizationStateWaitPassword" -> TdlibStatus.WAITING_FOR_PASSWORD
            "authorizationStateReady" -> TdlibStatus.READY
            "authorizationStateLoggingOut" -> TdlibStatus.LOGGING_OUT
            "authorizationStateClosing", "authorizationStateClosed" -> TdlibStatus.CLOSING
            else -> TdlibStatus.AUTHENTICATING
        }
        val closed = type == "authorizationStateClosed"
        mutableState.value = TdlibState(
            status = if (closed) TdlibStatus.CLOSED else status,
            authorizationState = type.ifEmpty { null },
        )

        if (type == "authorizationStateWaitTdlibParameters" &&
            parametersSent.compareAndSet(false, true)
        ) {
            sendParameters(id)
        }
        if (closed) {
            pendingRequests.clear()
            clientId = null
        }
    }

    private fun sendParameters(id: Int) {
        val apiId = config.apiId ?: return
        val databaseDirectory = context.getDir("tdlib", Context.MODE_PRIVATE)
        val filesDirectory = File(context.filesDir, "tdlib-files").apply { mkdirs() }
        val language = Locale.getDefault().toLanguageTag().ifBlank { "en" }
        val deviceModel = Build.MODEL.ifBlank { "Android" }

        // This is the flattened v1.8.72 schema. Do not use the removed nested TdlibParameters
        // object or enable_storage_optimizer/ignore_file_names fields from old examples.
        val request = JSONObject()
            .put("@type", "setTdlibParameters")
            .put("use_test_dc", false)
            .put("database_directory", databaseDirectory.absolutePath)
            .put("files_directory", filesDirectory.absolutePath)
            .put("database_encryption_key", "")
            .put("use_file_database", true)
            .put("use_chat_info_database", true)
            .put("use_message_database", true)
            .put("use_secret_chats", false)
            .put("api_id", apiId)
            .put("api_hash", config.apiHash)
            .put("system_language_code", language)
            .put("device_model", deviceModel)
            .put("system_version", Build.VERSION.RELEASE)
            .put("application_version", config.applicationVersion.ifBlank { "unknown" })
        sendRequest(id, request)
    }

    private fun sendRequest(id: Int, request: JSONObject) {
        val extra = "request-${requestIds.incrementAndGet()}"
        val body = request.put("@extra", extra).toString()
        pendingRequests[extra] = PendingRequest(body)
        try {
            JsonClient.send(id, body)
        } catch (error: Exception) {
            pendingRequests.remove(extra)
            throw error
        } catch (error: LinkageError) {
            pendingRequests.remove(extra)
            throw error
        }
    }

    private fun handleError(
        error: JSONObject,
        id: Int,
        extra: String,
        pending: PendingRequest?,
    ) {
        val code = error.optInt("code", 0)
        val message = error.optString("message", "TDLib request failed")
        val wait = FloodWaitPolicy.from(code, message)

        if (wait != null && pending != null && extra.isNotEmpty()) {
            if (pending.retryScheduled.compareAndSet(false, true)) {
                scope.launch {
                    // Never tight-loop: honor the server-provided delay before one retry.
                    delay(FloodWaitPolicy.delayMillis(wait))
                    if (closeRequested.get()) return@launch
                    val current = pendingRequests[extra] ?: return@launch
                    current.retryScheduled.set(false)
                    try {
                        JsonClient.send(id, current.body)
                    } catch (retryError: Exception) {
                        pendingRequests.remove(extra)
                        fail("TDLib retry failed: ${retryError.message ?: "request error"}")
                    } catch (retryError: LinkageError) {
                        pendingRequests.remove(extra)
                        fail("TDLib native retry failed: ${retryError.message ?: "linkage error"}")
                    }
                }
            }
            return
        }

        if (extra.isNotEmpty()) pendingRequests.remove(extra)
        fail("TDLib error $code: $message")
    }

    private fun fail(message: String) {
        mutableState.value = TdlibState(
            status = TdlibStatus.ERROR,
            message = message,
        )
    }

    override fun close() {
        if (!closeRequested.compareAndSet(false, true)) return
        val id = clientId
        if (id == null) {
            mutableState.value = TdlibState(status = TdlibStatus.CLOSED)
            return
        }
        mutableState.value = TdlibState(
            status = TdlibStatus.CLOSING,
            authorizationState = "authorizationStateClosing",
        )
        scope.launch {
            pendingRequests.clear()
            try {
                JsonClient.send(id, JSONObject().put("@type", "close").toString())
            } catch (error: Exception) {
                // Closing is best-effort during process teardown; never crash the host app.
            } catch (error: LinkageError) {
                // The native library may already have been unloaded by the OS.
            }
        }
    }

    private class PendingRequest(val body: String) {
        val retryScheduled = AtomicBoolean(false)
    }
}
