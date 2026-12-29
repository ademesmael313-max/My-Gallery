package com.mygallery.feature.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.network.NetworkMonitor
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.data.repository.GalleryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.cachedIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class GalleryUiState(
    val isOnline: Boolean = true,
    val tdlib: TdlibState = TdlibState(),
)

@HiltViewModel
class GalleryViewModel @Inject constructor(
    repository: GalleryRepository,
    networkMonitor: NetworkMonitor,
    tdlibController: TdlibController,
) : ViewModel() {
    val mediaItems: Flow<PagingData<MediaItem>> =
        repository.observeMediaItems().cachedIn(viewModelScope)

    val uiState = combine(networkMonitor.isOnline, tdlibController.state) { online, tdlib ->
        GalleryUiState(isOnline = online, tdlib = tdlib)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GalleryUiState(),
    )
}
