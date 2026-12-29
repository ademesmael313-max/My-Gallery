package com.mygallery.feature.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.data.repository.GalleryRepository
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.network.NetworkMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class DetailUiState(
    val item: MediaItem? = null,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val isOnline: Boolean = true,
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    repository: GalleryRepository,
    networkMonitor: NetworkMonitor,
) : ViewModel() {
    private val selectedMediaId = MutableStateFlow<String?>(null)

    val uiState = selectedMediaId
        .flatMapLatest { id ->
            if (id == null) {
                flowOf(DetailUiState())
            } else {
                repository.observeMediaItem(id)
                    .map { item ->
                        if (item == null) {
                            DetailUiState(isLoading = false)
                        } else {
                            DetailUiState(item = item, isLoading = false)
                        }
                    }
                    .catch { error ->
                        emit(
                            DetailUiState(
                                isLoading = false,
                                errorMessage = error.localizedMessage
                                    ?: "Unable to read the local photo index.",
                            ),
                        )
                    }
            }
        }
        .combine(networkMonitor.isOnline) { state, online ->
            state.copy(isOnline = online)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DetailUiState(),
        )

    fun load(mediaId: String) {
        selectedMediaId.value = null
        selectedMediaId.value = mediaId
    }
}
