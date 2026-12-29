package com.mygallery.feature.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.network.NetworkMonitor
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.VisibleMediaDownload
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
    val sync: ChannelSyncState = ChannelSyncState(),
)

@HiltViewModel
class GalleryViewModel @Inject constructor(
    repository: GalleryRepository,
    networkMonitor: NetworkMonitor,
    private val tdlibController: TdlibController,
) : ViewModel() {
    val mediaItems: Flow<PagingData<MediaItem>> =
        repository.observeMediaItems().cachedIn(viewModelScope)

    val timelineMetadata = repository.observeTimelineMetadata().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val uiState = combine(
        networkMonitor.isOnline,
        tdlibController.state,
        tdlibController.syncState,
    ) { online, tdlib, sync ->
        GalleryUiState(isOnline = online, tdlib = tdlib, sync = sync)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GalleryUiState(),
    )

    fun syncChannel() = tdlibController.syncChannel()

    fun setVisibleItems(items: List<MediaItem>) {
        tdlibController.setVisibleItems(
            items.filter { !it.isLocked && it.trashedAt == 0L }
                .distinctBy { it.id }.map { item ->
                VisibleMediaDownload(
                    mediaId = item.id,
                    fullFileId = item.tdlibFileId,
                    thumbnailFileId = item.thumbnailFileId,
                    fullPath = item.localPath,
                    thumbnailPath = item.thumbnailPath,
                )
            },
        )
    }

    fun logout() = tdlibController.logout()
}
