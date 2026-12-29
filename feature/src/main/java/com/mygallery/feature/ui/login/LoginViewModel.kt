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
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val tdlibController: TdlibController,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = mutableUiState.asStateFlow()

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
                mutableUiState.value = current.copy(
                    tdlib = state,
                    step = step,
                    errorMessage = if (state.status == TdlibStatus.ERROR) {
                        state.message?.let {
                            UserErrorMessage.fromMessage(it, "Cloud request failed.")
                        } ?: current.errorMessage
                    } else {
                        current.errorMessage
                    },
                )
            }
        }
    }

    fun onPhoneNumberChange(value: String) {
        mutableUiState.value = mutableUiState.value.copy(phoneNumber = value, errorMessage = null)
    }

    fun onCodeChange(value: String) {
        mutableUiState.value = mutableUiState.value.copy(code = value, errorMessage = null)
    }

    fun onPasswordChange(value: String) {
        mutableUiState.value = mutableUiState.value.copy(password = value, errorMessage = null)
    }

    fun submitPhoneNumber() {
        submit(
            action = { tdlibController.submitPhoneNumber(mutableUiState.value.phoneNumber) },
            onSuccess = { it.copy(step = LoginStep.CODE) },
        )
    }

    fun submitAuthenticationCode() {
        submit(action = { tdlibController.submitAuthenticationCode(mutableUiState.value.code) })
    }

    fun submitPassword() {
        submit(action = { tdlibController.submitPassword(mutableUiState.value.password) })
    }

    fun restart() {
        mutableUiState.value = mutableUiState.value.copy(errorMessage = null)
        tdlibController.start()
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
                mutableUiState.value = mutableUiState.value.copy(
                    errorMessage = UserErrorMessage.from(error, "Cloud request failed."),
                )
            } finally {
                mutableUiState.value = mutableUiState.value.copy(isSubmitting = false)
            }
        }
    }
}
