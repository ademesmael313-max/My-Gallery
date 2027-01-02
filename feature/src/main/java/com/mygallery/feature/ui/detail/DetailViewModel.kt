package com.mygallery.feature.ui.detail

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.TimelineMetadata
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.domain.isTimeCapsuleHidden
import com.mygallery.core.domain.isVideoActionAllowed
import com.mygallery.core.network.NetworkMonitor
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibFileRange
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.core.timeline.toPlaceholderMedia
import com.mygallery.core.viewer.viewerWindow
import com.mygallery.data.repository.GalleryRepository
import com.mygallery.feature.ui.library.MediaFileActions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    /** Monotonically increasing revision used to ignore stale optimistic favorite emissions. */
    val favoriteRevision: Long = 0L,
    /** A separate action error must not replace the full-screen photo with a loading error. */
    val favoriteSaveError: Boolean = false,
    /** Ids with an optimistic write still in flight; used to reject stale Room emissions. */
    val favoritePendingIds: Set<String> = emptySet(),
)

private data class ItemAccessIds(
    val locked: Set<String>,
    val capsules: Set<String>,
    val trashed: Set<String>,
)

private data class DetailRequest(
    val id: String?,
    val metadata: List<TimelineMetadata>,
    val sequence: List<String>,
    val includeLocked: Boolean,
    /** Null until Room has supplied the complete access snapshot. */
    val accessIds: ItemAccessIds?,
)

private data class FavoriteOverride(
    val value: Boolean,
    val revision: Long,
    val pending: Boolean,
    /** Room has already emitted this value while the write was still running. */
    val roomConfirmed: Boolean = false,
)

private data class FavoriteWrite(
    val id: String,
    val value: Boolean,
    val revision: Long,
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val repository: GalleryRepository,
    private val networkMonitor: NetworkMonitor,
    private val tdlibController: TdlibController,
    private val fileActions: MediaFileActions,
) : ViewModel() {
    private val selectedMediaId = MutableStateFlow<String?>(null)
    private val videoActionMessages = MutableStateFlow<String?>(null)
    val videoActionMessage: StateFlow<String?> = videoActionMessages
    private val sequenceOverride = MutableStateFlow<List<String>>(emptyList())
    private val includeLocked = MutableStateFlow(false)

    private val timelineMetadata = repository.observeTimelineMetadata()
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val itemAccessIds: StateFlow<ItemAccessIds?> = combine(
        repository.observeLockedItems(),
        repository.observeCapsuleItems(),
        repository.observeTrashedItems(),
    ) { lockedItems, capsuleItems, trashedItems ->
        ItemAccessIds(
            locked = lockedItems.map { it.id }.toSet(),
            capsules = capsuleItems.filter { isTimeCapsuleHidden(it.capsuleUntil) }
                .map { it.id }.toSet(),
            trashed = (trashedItems + lockedItems.filter { it.trashedAt > 0L })
                .map { it.id }.toSet(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null,
    )

    private val roomUiState = combine(
        selectedMediaId,
        timelineMetadata,
        sequenceOverride,
        includeLocked,
        itemAccessIds,
    ) { id, metadata, sequence, allowed, accessIds ->
        DetailRequest(id, metadata, sequence, allowed, accessIds)
    }.flatMapLatest { request ->
        val id = request.id
        val accessIds = request.accessIds
        if (id == null) {
            flowOf(DetailUiState())
        } else if (accessIds == null) {
            // An empty initial set must not be interpreted as proof that no item is hidden.
            flowOf(DetailUiState(isLoading = true))
        } else if (id in accessIds.capsules || id in accessIds.trashed ||
            id in accessIds.locked && !request.includeLocked
        ) {
            // Do not turn a hidden entity into a placeholder or keep its previous viewer state.
            flowOf(DetailUiState(isLoading = false))
        } else {
            val ids = request.sequence
                .ifEmpty { request.metadata.map { it.id } }
                .filter {
                    it !in accessIds.capsules && it !in accessIds.trashed &&
                        (request.includeLocked || it !in accessIds.locked)
                }
                .distinct()
            val currentIndex = ids.indexOf(id)
            if (currentIndex < 0 && request.sequence.isNotEmpty()) {
                return@flatMapLatest flowOf(DetailUiState(isLoading = false))
            }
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
    }.onEach { room ->
        onRoomFavorites(room)
    }.combine(networkMonitor.isOnline) { state, online ->
        state.copy(isOnline = online)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DetailUiState(),
    )

    private val favoriteOverrides = MutableStateFlow<Map<String, FavoriteOverride>>(emptyMap())
    private val favoriteRevision = MutableStateFlow(0L)
    private val favoriteSaveError = MutableStateFlow(false)
    private val favoriteWrites = Channel<FavoriteWrite>(Channel.UNLIMITED)
    private val confirmedFavorites = mutableMapOf<String, Boolean>()

    /** Room remains authoritative; overrides only make a tap visible before its write finishes. */
    val uiState = combine(
        roomUiState,
        favoriteOverrides,
        favoriteRevision,
        favoriteSaveError,
    ) { room, overrides, revision, saveError ->
        fun withFavorite(item: MediaItem): MediaItem {
            val override = overrides[item.id] ?: return item
            return item.copy(isFavorite = override.value)
        }

        room.copy(
            item = room.item?.let { withFavorite(it) },
            items = room.items.map { withFavorite(it) },
            favoriteRevision = revision,
            favoriteSaveError = saveError,
            favoritePendingIds = overrides.filterValues { it.pending }.keys,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DetailUiState(),
    )

    private fun onRoomFavorites(room: DetailUiState) {
        val stored = (room.items + listOfNotNull(room.item))
            .filter { !it.isPlaceholder }
            .associate { it.id to it.isFavorite }

        // A pending override wins over an older Room emission. A settled override waits for
        // its matching value (or a newer value after Room has confirmed it) before Room resumes.
        favoriteOverrides.update { overrides ->
            overrides.mapNotNull { (id, override) ->
                val roomValue = stored[id] ?: return@mapNotNull id to override
                when {
                    roomValue == override.value && override.pending &&
                        !override.roomConfirmed -> id to override.copy(roomConfirmed = true)
                    roomValue == override.value && !override.pending -> null
                    !override.pending && override.roomConfirmed -> null
                    else -> id to override
                }
            }.toMap()
        }
        stored.forEach { (id, value) ->
            val override = favoriteOverrides.value[id]
            if (override == null || override.value == value) {
                confirmedFavorites[id] = value
            }
        }
    }

    private fun roomFavorite(id: String): Boolean? {
        val state = roomUiState.value
        return state.items.firstOrNull { it.id == id && !it.isPlaceholder }?.isFavorite
            ?: state.item?.takeIf { it.id == id && !it.isPlaceholder }?.isFavorite
    }

    init {
        // One ordered writer per DetailViewModel prevents rapid taps from reaching Room out of order.
        viewModelScope.launch {
            for (write in favoriteWrites) {
                try {
                    repository.setFavorite(write.id, write.value)
                    confirmedFavorites[write.id] = write.value
                    val roomHasTarget = roomFavorite(write.id) == write.value
                    favoriteOverrides.update { overrides ->
                        val current = overrides[write.id] ?: return@update overrides
                        if (current.revision != write.revision) {
                            overrides
                        } else if (current.roomConfirmed || roomHasTarget) {
                            overrides - write.id
                        } else {
                            overrides + (write.id to current.copy(pending = false))
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    val current = favoriteOverrides.value[write.id]
                    if (current?.revision == write.revision) {
                        // Restore the last confirmed value, not merely the inverse of this tap.
                        val restored = confirmedFavorites[write.id] ?: !write.value
                        val revision = favoriteRevision.value + 1L
                        favoriteOverrides.update { overrides ->
                            val latest = overrides[write.id] ?: return@update overrides
                            if (latest.revision != write.revision) {
                                overrides
                            } else {
                                overrides + (
                                    write.id to FavoriteOverride(
                                        value = restored,
                                        revision = revision,
                                        pending = false,
                                        roomConfirmed = roomFavorite(write.id) == restored,
                                    )
                                )
                            }
                        }
                        favoriteRevision.value = revision
                        favoriteSaveError.value = true
                    }
                }
            }
        }
    }

    /**
     * Applies the optimistic value synchronously and returns it with its revision for the heart.
     * The actual persistence still happens only through [GalleryRepository.setFavorite].
     */
    fun toggleFavorite(id: String, fallbackFavorite: Boolean? = null): FavoriteToggleResult {
        val current = favoriteOverrides.value[id]?.value
            ?: roomFavorite(id)
            ?: confirmedFavorites[id]
            ?: fallbackFavorite
            ?: return FavoriteToggleResult(false, favoriteRevision.value)
        val target = !current
        val revision = favoriteRevision.value + 1L
        favoriteOverrides.update {
            it + (id to FavoriteOverride(target, revision, pending = true))
        }
        favoriteRevision.value = revision
        favoriteSaveError.value = false
        favoriteWrites.trySend(FavoriteWrite(id, target, revision))
        return FavoriteToggleResult(target, revision)
    }

    fun load(mediaId: String, sequence: List<String>? = null, includeLocked: Boolean = false) {
        favoriteSaveError.value = false
        videoActionMessages.value = null
        this.includeLocked.value = includeLocked
        if (sequence != null) sequenceOverride.value = sequence
        if (selectedMediaId.value != mediaId) selectedMediaId.value = mediaId
    }

    suspend fun downloadVideo(
        item: MediaItem,
        onProgress: (Float) -> Unit,
    ): String? {
        requireActionableVideo(item)
        return tdlibController.downloadOriginalWithProgress(item, onProgress)
    }

    suspend fun downloadVideoRange(
        item: MediaItem,
        offset: Long,
        limit: Long,
        onProgress: (Float) -> Unit,
    ): TdlibFileRange? {
        requireActionableVideo(item)
        return tdlibController.downloadOriginalRange(item, offset, limit, onProgress)
    }

    fun cancelVideoDownload(item: MediaItem) {
        tdlibController.cancelPlayerDownload(item)
    }

    fun shareVideo(item: MediaItem, activity: Activity) = runVideoAction {
        requireActionableVideo(item)
        fileActions.shareVideo(item, activity)
    }

    fun saveVideo(item: MediaItem) = runVideoAction {
        requireActionableVideo(item)
        fileActions.saveVideo(item)
        videoActionMessages.value = "Video saved to Movies/MyGallery."
    }

    private fun requireActionableVideo(item: MediaItem) {
        require(item.kind == MediaKind.VIDEO) { "Only Telegram videos can use this action." }
        require(isVideoActionAllowed(item)) {
            "This video is not available for download or sharing."
        }
        val access = itemAccessIds.value
        require(access == null || item.id !in access.locked && item.id !in access.trashed &&
            item.id !in access.capsules
        ) { "This video is not available for download or sharing." }
    }

    private fun runVideoAction(block: suspend () -> Unit) {
        videoActionMessages.value = null
        viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                videoActionMessages.value = UserErrorMessage.from(
                    error,
                    "The video action could not be completed.",
                )
            }
        }
    }

    fun setVisibleItems(items: List<MediaItem>) {
        tdlibController.setVisibleItems(
            items.filter {
                !it.isPlaceholder && it.trashedAt == 0L && !isTimeCapsuleHidden(it.capsuleUntil) &&
                    (includeLocked.value || !it.isLocked)
            }.distinctBy { it.id }.map { item ->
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
}
