package com.mygallery.feature.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.TimelineMetadata
import com.mygallery.core.network.NetworkMonitor
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.core.timeline.toPlaceholderMedia
import com.mygallery.core.viewer.viewerWindow
import com.mygallery.data.repository.GalleryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class DetailUiState(
    val item: MediaItem? = null,
    /** Full entities and lightweight placeholders in a small, ordered window around [item]. */
    val items: List<MediaItem> = emptyList(),
    val previousId: String? = null,
    val nextId: String? = null,
    val totalItems: Int = 0,
    val currentIndex: Int = -1,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val isOnline: Boolean = true,
)

private data class DetailRequest(
    val id: String?,
    val metadata: List<TimelineMetadata>,
    val sequence: List<String>,
    val includeLocked: Boolean,
    /** Null until Room has supplied the locked-ID snapshot; never treat that as unlocked. */
    val lockedIds: Set<String>?,
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val repository: GalleryRepository,
    private val networkMonitor: NetworkMonitor,
    private val tdlibController: TdlibController,
) : ViewModel() {
    private val selectedMediaId = MutableStateFlow<String?>(null)
    private val sequenceOverride = MutableStateFlow<List<String>>(emptyList())
    private val includeLocked = MutableStateFlow(false)

    private val timelineMetadata = repository.observeTimelineMetadata()
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val lockedItemIds: StateFlow<Set<String>?> = repository.observeLockedItems()
        .map { items -> items.map { it.id }.toSet() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null,
        )

    val uiState = combine(
        selectedMediaId,
        timelineMetadata,
        sequenceOverride,
        includeLocked,
        lockedItemIds,
    ) { id, metadata, sequence, allowed, lockedIds ->
        DetailRequest(id, metadata, sequence, allowed, lockedIds)
    }.flatMapLatest { request ->
        val id = request.id
        val lockedIds = request.lockedIds
        if (id == null) {
            flowOf(DetailUiState())
        } else if (lockedIds == null) {
            // An empty initial set must not be interpreted as proof that no item is locked.
            flowOf(DetailUiState(isLoading = true))
        } else if (id in lockedIds && !request.includeLocked) {
            // Do not turn a locked entity into a placeholder or keep its previous viewer state.
            flowOf(DetailUiState(isLoading = false))
        } else {
            val ids = request.sequence
                .ifEmpty { request.metadata.map { it.id } }
                .filter { request.includeLocked || it !in lockedIds }
                .distinct()
            val currentIndex = ids.indexOf(id)
            val windowIds = viewerWindow(ids, id)
            val previousId = if (currentIndex > 0) ids[currentIndex - 1] else null
            val nextId = if (currentIndex >= 0 && currentIndex < ids.lastIndex) {
                ids[currentIndex + 1]
            } else {
                null
            }

            // Only five Room observations are needed at most. The metadata stream supplies the
            // complete ordered sequence; full image entities are loaded just around the viewer.
            combine(
                windowIds.map { mediaId ->
                    repository.observeMediaItemWithAccess(mediaId, request.includeLocked)
                },
            ) { values ->
                val loaded = values.mapNotNull { it }
                val byId = loaded.associateBy { it.id }
                val metadataById = request.metadata.associateBy { it.id }
                fun placeholder(mediaId: String): MediaItem =
                    (metadataById[mediaId] ?: TimelineMetadata(mediaId, 0L, 0L))
                        .toPlaceholderMedia()
                DetailUiState(
                    item = byId[id] ?: placeholder(id),
                    items = windowIds.map { mediaId -> byId[mediaId] ?: placeholder(mediaId) },
                    previousId = previousId,
                    nextId = nextId,
                    totalItems = ids.size,
                    currentIndex = currentIndex,
                    isLoading = byId[id] == null,
                )
            }
        }
    }.catch { error ->
        emit(
            DetailUiState(
                isLoading = false,
                errorMessage = error.localizedMessage
                    ?: "Unable to read the local photo index.",
            ),
        )
    }.combine(networkMonitor.isOnline) { state, online ->
        state.copy(isOnline = online)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DetailUiState(),
    )

    fun load(mediaId: String, sequence: List<String>? = null, includeLocked: Boolean = false) {
        this.includeLocked.value = includeLocked
        if (sequence != null) sequenceOverride.value = sequence
        if (selectedMediaId.value != mediaId) selectedMediaId.value = mediaId
    }

    fun setVisibleItems(items: List<MediaItem>) {
        tdlibController.setVisibleItems(
            items.filter {
                !it.isPlaceholder && it.trashedAt == 0L && (includeLocked.value || !it.isLocked)
            }.distinctBy { it.id }.map { item ->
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
}
