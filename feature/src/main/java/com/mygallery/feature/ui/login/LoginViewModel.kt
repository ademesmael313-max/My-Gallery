package com.mygallery.feature.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class LoginStep {
    PHONE,
    CODE,
    PASSWORD,
}

data class LoginUiState(
    val tdlib: TdlibState = TdlibState(),
    val step: LoginStep = LoginStep.PHONE,
    val phoneNumber: String = "",
    val code: String = "",
    val password: String = "",
    /** Null means that TDLib did not provide a code length; the UI then uses one field. */
    val codeLength: Int? = null,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    /** Changes for each new error so a repeated error can produce one new shake. */
    val errorRevision: Long = 0L,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val tdlibController: TdlibController,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = mutableUiState.asStateFlow()

    /*
     * A completed code is submitted once per entry. In particular, do not use an animation
     * completion callback to start TDLib: the request starts synchronously with the input event.
     */
    private var autoSubmittedCode: String? = null

    init {
        viewModelScope.launch {
            tdlibController.state.collect { state ->
                val current = mutableUiState.value
                val step = when (state.status) {
                    TdlibStatus.WAITING_FOR_PHONE_NUMBER -> LoginStep.PHONE
                    TdlibStatus.WAITING_FOR_CODE -> LoginStep.CODE
                    TdlibStatus.WAITING_FOR_PASSWORD -> LoginStep.PASSWORD
                    else -> current.step
                }
                val stepChanged = step != current.step
                if (stepChanged) autoSubmittedCode = null

                val nextError = if (state.status == TdlibStatus.ERROR) {
                    state.message?.let {
                        UserErrorMessage.fromMessage(it, "Cloud request failed.")
                    } ?: current.errorMessage
                } else {
                    current.errorMessage
                }
                val nextErrorRevision = if (nextError != current.errorMessage && nextError != null) {
                    current.errorRevision + 1L
                } else {
                    current.errorRevision
                }
                val nextCodeLength = when (step) {
                    LoginStep.CODE -> state.codeLength?.takeIf { it > 0 }
                        ?: current.codeLength?.takeIf { !stepChanged && it > 0 }
                    else -> null
                }

                mutableUiState.value = current.copy(
                    tdlib = state,
                    step = step,
                    code = if (stepChanged) "" else current.code,
                    password = if (stepChanged) "" else current.password,
                    codeLength = nextCodeLength,
                    errorMessage = nextError,
                    errorRevision = nextErrorRevision,
                )
                // A length can arrive after the user has already pasted a code. The guard in
                // maybeSubmitAuthenticationCode prevents this from becoming a second request.
                maybeSubmitAuthenticationCode()
            }
        }
    }

    fun onPhoneNumberChange(value: String) {
        // Do not strip '+' or other paste formatting here. TDLib remains the authority for
        // validating the number, and the phone keyboard retains a leading plus when supplied.
        mutableUiState.value = mutableUiState.value.copy(
            phoneNumber = value,
            errorMessage = null,
        )
    }

    fun onCodeChange(value: String) {
        val current = mutableUiState.value
        val knownLength = current.codeLength?.takeIf { it > 0 }
        val digits = value.filter { it.isDigit() }
        val normalized = knownLength?.let { digits.take(it) } ?: digits
        if (knownLength == null || normalized.length < knownLength) {
            autoSubmittedCode = null
        }
        mutableUiState.value = current.copy(code = normalized, errorMessage = null)
        maybeSubmitAuthenticationCode()
    }

    fun onPasswordChange(value: String) {
        mutableUiState.value = mutableUiState.value.copy(password = value, errorMessage = null)
    }

    fun submitPhoneNumber() {
        autoSubmittedCode = null
        submit(
            action = { tdlibController.submitPhoneNumber(mutableUiState.value.phoneNumber) },
            onSuccess = { current ->
                current.copy(
                    step = when (current.tdlib.status) {
                        TdlibStatus.WAITING_FOR_CODE -> LoginStep.CODE
                        TdlibStatus.WAITING_FOR_PASSWORD -> LoginStep.PASSWORD
                        else -> current.step
                    },
                    code = "",
                    password = "",
                    codeLength = current.tdlib.codeLength?.takeIf { it > 0 },
                    errorMessage = null,
                )
            },
        )
    }

    fun submitAuthenticationCode() {
        // Also covers a manual Done/button action, preventing a subsequent automatic duplicate.
        autoSubmittedCode = mutableUiState.value.code
        submit(action = { tdlibController.submitAuthenticationCode(mutableUiState.value.code) })
    }

    fun submitPassword() {
        submit(action = { tdlibController.submitPassword(mutableUiState.value.password) })
    }

    fun restart() {
        autoSubmittedCode = null
        mutableUiState.value = mutableUiState.value.copy(
            step = LoginStep.PHONE,
            code = "",
            password = "",
            codeLength = null,
            errorMessage = null,
            isSubmitting = false,
        )
        tdlibController.start()
    }

    private fun maybeSubmitAuthenticationCode() {
        val current = mutableUiState.value
        val length = current.codeLength?.takeIf { it > 0 } ?: return
        if (
            current.step != LoginStep.CODE ||
            current.isSubmitting ||
            current.errorMessage != null ||
            current.code.length != length ||
            autoSubmittedCode == current.code ||
            current.tdlib.status == TdlibStatus.AUTHENTICATING ||
            current.tdlib.status == TdlibStatus.STARTING ||
            current.tdlib.status == TdlibStatus.WAITING_FOR_PARAMETERS ||
            current.tdlib.status == TdlibStatus.CLOSED ||
            current.tdlib.status == TdlibStatus.READY
        ) return

        autoSubmittedCode = current.code
        submitAuthenticationCode()
    }

    private fun submit(
        action: suspend () -> Unit,
        onSuccess: (LoginUiState) -> LoginUiState = { it },
    ) {
        if (mutableUiState.value.isSubmitting) return
        mutableUiState.value = mutableUiState.value.copy(isSubmitting = true, errorMessage = null)
        viewModelScope.launch {
            try {
                action()
                mutableUiState.value = onSuccess(mutableUiState.value)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val current = mutableUiState.value
                val message = UserErrorMessage.from(error, "Cloud request failed.")
                mutableUiState.value = current.copy(
                    errorMessage = message,
                    // TDLib may publish ERROR just before this catch runs. Do not count the
                    // same failure twice and accidentally start a second shake/haptic.
                    errorRevision = if (current.errorMessage == message) {
                        current.errorRevision
                    } else {
                        current.errorRevision + 1L
                    },
                )
            } finally {
                mutableUiState.value = mutableUiState.value.copy(isSubmitting = false)
            }
        }
    }
}
