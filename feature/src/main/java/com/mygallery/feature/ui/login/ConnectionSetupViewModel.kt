package com.mygallery.feature.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.core.tdlib.parseTelegramApiCredentials
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ConnectionSetupUiState(
    val apiId: String = "",
    val apiHash: String = "",
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
    val connectionMessage: String? = null,
) {
    override fun toString(): String =
        "ConnectionSetupUiState(apiId=$apiId, apiHash=***, isSaving=$isSaving)"
}

@HiltViewModel
class ConnectionSetupViewModel @Inject constructor(
    private val tdlibController: TdlibController,
) : ViewModel() {
    private val mutableUiState = MutableStateFlow(ConnectionSetupUiState())
    val uiState: StateFlow<ConnectionSetupUiState> = mutableUiState.asStateFlow()

    init {
        viewModelScope.launch {
            tdlibController.state.collect { state ->
                val current = mutableUiState.value
                val connectionMessage = if (
                    state.status == TdlibStatus.WAITING_FOR_API_CREDENTIALS && !current.isSaving
                ) {
                    state.message?.let {
                        UserErrorMessage.fromMessage(
                            it,
                            "Check your Telegram API credentials and try again.",
                        )
                    }
                } else {
                    current.connectionMessage
                }
                mutableUiState.value = current.copy(connectionMessage = connectionMessage)
            }
        }
    }

    fun onApiIdChange(value: String) {
        mutableUiState.value = mutableUiState.value.copy(
            apiId = value,
            errorMessage = null,
            connectionMessage = null,
        )
    }

    fun onApiHashChange(value: String) {
        mutableUiState.value = mutableUiState.value.copy(
            apiHash = value,
            errorMessage = null,
            connectionMessage = null,
        )
    }

    fun save() {
        val current = mutableUiState.value
        if (current.isSaving) return
        val credentials = try {
            parseTelegramApiCredentials(current.apiId, current.apiHash)
        } catch (error: IllegalArgumentException) {
            mutableUiState.value = current.copy(
                errorMessage = UserErrorMessage.from(error, "Check your Telegram API credentials."),
            )
            return
        }

        mutableUiState.value = current.copy(
            isSaving = true,
            errorMessage = null,
            connectionMessage = null,
        )
        viewModelScope.launch {
            try {
                tdlibController.saveTelegramApiCredentials(
                    credentials.apiId.toString(),
                    credentials.apiHash,
                )
                // The hash is no longer needed in the UI after a successful save.
                mutableUiState.value = mutableUiState.value.copy(apiHash = "")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableUiState.value = mutableUiState.value.copy(
                    errorMessage = UserErrorMessage.from(
                        error,
                        "The Telegram connection could not be saved. Try again.",
                    ),
                )
            } finally {
                mutableUiState.value = mutableUiState.value.copy(isSaving = false)
            }
        }
    }
}
