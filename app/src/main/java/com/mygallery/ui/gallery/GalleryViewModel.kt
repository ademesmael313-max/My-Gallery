package com.mygallery.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.mygallery.data.repository.GalleryRepository
import com.mygallery.domain.MediaItem
import com.mygallery.network.NetworkMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.cachedIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class GalleryUiState(
    val isOnline: Boolean = true,
)

@HiltViewModel
class GalleryViewModel @Inject constructor(
    repository: GalleryRepository,
    networkMonitor: NetworkMonitor,
) : ViewModel() {
    val mediaItems: Flow<PagingData<MediaItem>> =
        repository.observeMediaItems().cachedIn(viewModelScope)

    val uiState = networkMonitor.isOnline
        .map { online -> GalleryUiState(isOnline = online) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = GalleryUiState(),
        )
}
