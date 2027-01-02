package com.mygallery.feature.ui.gallery

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.isTimeCapsuleHidden
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.network.NetworkMonitor
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.data.repository.GalleryRepository
import com.mygallery.feature.ui.library.MediaFileActions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import androidx.paging.cachedIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GalleryUiState(
    val isOnline: Boolean = true,
    val tdlib: TdlibState = TdlibState(),
    val sync: ChannelSyncState = ChannelSyncState(),
    val busy: Boolean = false,
    val actionMessage: String? = null,
)

@HiltViewModel
class GalleryViewModel @Inject constructor(
    private val repository: GalleryRepository,
    networkMonitor: NetworkMonitor,
    private val tdlibController: TdlibController,
    private val fileActions: MediaFileActions,
) : ViewModel() {
    private val actionBusy = MutableStateFlow(false)
    private val actionMessage = MutableStateFlow<String?>(null)

    val mediaItems: Flow<PagingData<MediaItem>> =
        repository.observeMediaItems().cachedIn(viewModelScope)

    val timelineMetadata = repository.observeTimelineMetadata().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val cloudMetadata = repository.observeCloudMetadata()
        .map { items -> items.associateBy { it.id } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyMap(),
        )

    val uiState = combine(
        networkMonitor.isOnline,
        tdlibController.state,
        tdlibController.syncState,
        actionMessage,
        actionBusy,
    ) { online, tdlib, sync, message, busy ->
        GalleryUiState(
            isOnline = online,
            tdlib = tdlib,
            sync = sync,
            busy = busy,
            actionMessage = message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GalleryUiState(),
    )

    fun syncChannel() = tdlibController.syncChannel()

    fun setVisibleItems(items: List<MediaItem>) {
        tdlibController.setVisibleItems(
            items.filter { !it.isLocked && it.trashedAt == 0L && !isTimeCapsuleHidden(it.capsuleUntil) }
                .distinctBy { it.id }.map { item ->
                VisibleMediaDownload(
                    mediaId = item.id,
                    fullFileId = item.tdlibFileId,
                    thumbnailFileId = item.thumbnailFileId,
                    fullPath = item.localPath,
                    thumbnailPath = item.thumbnailPath,
                    chatId = item.chatId,
                    messageId = item.messageId,
                    fullRemoteUniqueId = item.remoteUniqueId,
                    thumbnailRemoteUniqueId = item.thumbnailRemoteUniqueId,
                    fullRemoteFileId = item.remoteFileId,
                    thumbnailRemoteFileId = item.thumbnailRemoteFileId,
                    kind = item.kind,
                )
            },
        )
    }

    fun shareSelected(activity: Activity, ids: Set<String>) = runAction {
        fileActions.share(selectedVisibleItems(ids), activity)
    }

    fun downloadSelected(ids: Set<String>) = runAction {
        fileActions.download(selectedVisibleItems(ids))
        actionMessage.value = "Downloaded the selected photo(s) to Pictures/MyGallery."
    }

    private suspend fun selectedVisibleItems(ids: Set<String>): List<MediaItem> {
        val selected = repository.itemsByIds(ids.toList())
            .filter {
                !it.isLocked && it.trashedAt == 0L && it.kind == MediaKind.PHOTO &&
                    !isTimeCapsuleHidden(it.capsuleUntil)
            }
        require(selected.size == ids.size) {
            "Some selected photos are no longer available. Refresh the selection and try again."
        }
        return selected
    }

    private fun runAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            actionBusy.value = true
            actionMessage.value = null
            try {
                block()
            } catch (error: Exception) {
                actionMessage.value = UserErrorMessage.from(error, "The action could not be completed.")
            } finally {
                actionBusy.value = false
            }
        }
    }

    fun logout() = tdlibController.logout()
}
