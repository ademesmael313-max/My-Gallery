package com.mygallery.feature.ui.library

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.core.backup.BackupController
import com.mygallery.core.backup.BackupSettings
import com.mygallery.core.backup.BackupSource
import com.mygallery.core.domain.DateRange
import com.mygallery.core.domain.DeletionConfirmation
import com.mygallery.core.domain.CleanerDecision
import com.mygallery.core.domain.CleanerReview
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.DuplicateGroup
import com.mygallery.core.domain.GalleryAlbum
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.Person
import com.mygallery.core.domain.PhotoEdit
import com.mygallery.core.domain.RecentSearch
import com.mygallery.core.domain.SearchFilter
import com.mygallery.core.domain.SearchRequest
import com.mygallery.core.domain.SearchSuggestion
import com.mygallery.core.domain.StorageInsights
import com.mygallery.core.domain.isTimeCapsuleHidden
import com.mygallery.core.domain.requireFutureCapsuleDate
import com.mygallery.core.domain.buildAlbums
import com.mygallery.core.domain.dayDateRange
import com.mygallery.core.domain.isNewEditedCopy
import com.mygallery.core.domain.isTrashRecoveryAvailable
import com.mygallery.core.domain.monthDateRange
import com.mygallery.core.domain.monthlyMemoryItems
import com.mygallery.core.domain.onThisDayItems
import com.mygallery.core.domain.parsePeopleQuery
import com.mygallery.core.domain.suggestedSearches as buildSuggestedSearches
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.tdlib.DOCUMENT_POSTING_PERMISSION_MESSAGE
import com.mygallery.core.tdlib.SavedMessagesArchive
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.VisibleMediaDownload
import com.mygallery.data.repository.GalleryRepository
import com.mygallery.data.repository.PeopleRepository
import com.mygallery.feature.ui.detail.PhotoEditor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.inject.Inject

private const val ONE_MEGABYTE = 1024L * 1024L

data class LibraryUiState(
    val items: List<MediaItem> = emptyList(),
    val favorites: List<MediaItem> = emptyList(),
    val lockedItems: List<MediaItem> = emptyList(),
    val trashedItems: List<MediaItem> = emptyList(),
    val albums: List<GalleryAlbum> = emptyList(),
    val onThisDay: List<MediaItem> = emptyList(),
    val memories: List<MediaItem> = emptyList(),
    val backups: List<com.mygallery.core.backup.BackupItem> = emptyList(),
    val backupSettings: BackupSettings = BackupSettings(),
    val unlocked: Boolean = false,
    val searchResults: List<MediaItem> = emptyList(),
    val searchQuery: String = "",
    val searchDate: String = "",
    val searchMonth: String = "",
    val searchFilter: SearchFilter = SearchFilter.ALL,
    val searchRequested: Boolean = false,
    val recentSearches: List<RecentSearch> = emptyList(),
    val suggestedSearches: List<SearchSuggestion> = emptyList(),
    val people: List<Person> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val busy: Boolean = false,
    val message: String? = null,
    val canPostDocuments: Boolean? = null,
    val editingItem: MediaItem? = null,
    val capsuleItems: List<MediaItem> = emptyList(),
    val cleanerActive: Boolean = false,
    val cleanerCandidates: List<CleanerCandidate> = emptyList(),
    val cleanerGroups: List<DuplicateGroup> = emptyList(),
    val cleanerReview: CleanerReview = CleanerReview(),
    val cleanerSkippedCount: Int = 0,
    val cleanerConfirmationVisible: Boolean = false,
    val portableArchives: List<SavedMessagesArchive> = emptyList(),
    val portableProgress: Int? = null,
    val storageInsights: StorageInsights? = null,
    val cacheLimitMegabytes: String = "",
)

/** Search is a snapshot, so reapply the current Room visibility decisions before displaying it. */
val LibraryUiState.visibleSearchResults: List<MediaItem>
    get() {
        val hiddenIds = (lockedItems + trashedItems).map { it.id }.toSet()
        val visibleIds = items.map { it.id }.toSet()
        val now = System.currentTimeMillis()
        return searchResults.filter { result ->
            result.id !in hiddenIds && !result.isLocked && result.trashedAt == 0L &&
                !isTimeCapsuleHidden(result.capsuleUntil, now) &&
                (visibleIds.isEmpty() || result.id in visibleIds)
        }
    }

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repository: GalleryRepository,
    private val peopleRepository: PeopleRepository,
    private val tdlibController: TdlibController,
    private val backupController: BackupController,
    private val photoEditor: PhotoEditor,
    private val fileActions: MediaFileActions,
    private val customAlbumStore: CustomAlbumStore,
    private val cleanerManager: CleanerManager,
    private val portableLibraryManager: PortableLibraryManager,
    @ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    private val mutableState = MutableStateFlow(LibraryUiState())
    private var searchJob: kotlinx.coroutines.Job? = null
    private var searchGeneration = 0L
    val uiState = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeLibraryItems().collect { items ->
                val now = System.currentTimeMillis()
                val calendar = Calendar.getInstance()
                val suggestions = withContext(Dispatchers.Default) {
                    buildSuggestedSearches(items)
                }
                mutableState.update { state ->
                    state.copy(
                        items = items,
                        albums = albumsFor(items),
                        onThisDay = onThisDayItems(items, now),
                        memories = monthlyMemoryItems(
                            items,
                            calendar.get(Calendar.YEAR),
                            calendar.get(Calendar.MONTH),
                        ),
                        suggestedSearches = suggestions,
                    )
                }
            }
        }
        viewModelScope.launch {
            peopleRepository.observePeople().collect { people ->
                mutableState.update { it.copy(people = people) }
            }
        }
        viewModelScope.launch {
            customAlbumStore.albumsFlow.collect { customAlbums ->
                mutableState.update { state ->
                    state.copy(albums = albumsFor(state.items, customAlbums))
                }
            }
        }
        viewModelScope.launch {
            repository.observeRecentSearches().collect { recent ->
                mutableState.update { it.copy(recentSearches = recent) }
            }
        }
        viewModelScope.launch {
            repository.observeFavoriteItems().collect { favorites ->
                mutableState.update { it.copy(favorites = favorites) }
            }
        }
        viewModelScope.launch {
            repository.observeCapsuleItems().collect { capsuleItems ->
                mutableState.update { it.copy(capsuleItems = capsuleItems) }
            }
        }
        viewModelScope.launch {
            repository.observeLockedItems().collect { lockedItems ->
                mutableState.update { it.copy(lockedItems = lockedItems) }
            }
        }
        viewModelScope.launch {
            repository.observeTrashedItems().collect { trashedItems ->
                mutableState.update { it.copy(trashedItems = trashedItems) }
            }
        }
        viewModelScope.launch {
            backupController.backups.collect { backups ->
                mutableState.update { it.copy(backups = backups) }
            }
        }
        viewModelScope.launch {
            backupController.settings.collect { settings ->
                mutableState.update { it.copy(backupSettings = settings) }
            }
        }
        refreshStorage()
    }

    private fun albumsFor(
        items: List<MediaItem>,
        customAlbums: List<GalleryAlbum> = customAlbumStore.albums(),
    ): List<GalleryAlbum> {
        val visibleIds = items.map { it.id }.toSet()
        return buildAlbums(items) + customAlbums.map { album ->
            // Keep the stored membership intact, but never expose a locked/trashed row while hidden.
            album.copy(itemIds = album.itemIds.filter { it in visibleIds })
        }
    }

    private fun selectionItems(state: LibraryUiState): List<MediaItem> =
        (state.items + state.favorites + state.lockedItems + state.trashedItems +
            state.visibleSearchResults + state.onThisDay + state.memories)
            .distinctBy { it.id }

    private fun visibleSelectionItems(state: LibraryUiState): List<MediaItem> {
        val now = System.currentTimeMillis()
        return selectionItems(state).filter { item ->
            item.trashedAt == 0L && !isTimeCapsuleHidden(item.capsuleUntil, now) &&
                (!item.isLocked || state.unlocked)
        }
    }

    fun createAlbum(title: String, itemIds: Set<String>) {
        val state = mutableState.value
        val selected = visibleSelectionItems(state)
            .filter { it.id in itemIds }
            .map { it.id }
            .toSet()
        if (selected.isEmpty()) {
            mutableState.update { it.copy(message = "Select at least one visible photo for the album.") }
            return
        }
        customAlbumStore.create(title, selected)
        mutableState.update { it.copy(albums = albumsFor(it.items), selectedIds = emptySet()) }
    }

    fun addSelectedToAlbum(albumId: String) {
        customAlbumStore.add(albumId, selectedItems().map { it.id }.toSet())
        mutableState.update { it.copy(albums = albumsFor(it.items)) }
    }

    fun removeFromAlbum(albumId: String, itemId: String) {
        customAlbumStore.remove(albumId, setOf(itemId))
        mutableState.update { it.copy(albums = albumsFor(it.items)) }
    }

    fun removeSelectedFromAlbum(albumId: String) {
        customAlbumStore.remove(albumId, selectedItems().map { it.id }.toSet())
        mutableState.update { it.copy(albums = albumsFor(it.items)) }
    }

    fun refreshChannelRights() {
        viewModelScope.launch {
            mutableState.update { it.copy(canPostDocuments = null) }
            val allowed = try {
                tdlibController.canPostDocuments()
            } catch (error: Exception) {
                null
            }
            mutableState.update { it.copy(canPostDocuments = allowed) }
        }
    }

    fun enqueueFolder(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true, message = null) }
            try {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                // Writing is needed only for the optional verified-cleanup action.
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
                val sources = withContext(Dispatchers.IO) { scanFolder(uri) }
                if (sources.isEmpty()) throw IllegalArgumentException("No photos were found in that folder.")
                val allowed = tdlibController.canPostDocuments()
                mutableState.update { it.copy(canPostDocuments = allowed) }
                if (!allowed) {
                    throw SecurityException(DOCUMENT_POSTING_PERMISSION_MESSAGE)
                }
                backupController.enqueue(sources)
                mutableState.update { it.copy(message = "Queued ${sources.size} photo(s) for backup.") }
            } catch (error: Exception) {
                mutableState.update { it.copy(message = UserErrorMessage.from(error, "Backup could not be started.")) }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    private fun scanFolder(treeUri: Uri): List<BackupSource> {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalArgumentException("The selected folder is not readable.")
        val result = mutableListOf<BackupSource>()
        val pending = java.util.ArrayDeque<DocumentFile>()
        val visited = mutableSetOf<String>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val directory = pending.removeFirst()
            if (!visited.add(directory.uri.toString())) continue
            for (file in directory.listFiles()) {
                when {
                    file.isDirectory -> pending.add(file)
                    file.isFile && isPhoto(file) -> result += BackupSource(
                        uri = file.uri.toString(),
                        displayName = file.name ?: file.uri.lastPathSegment.orEmpty(),
                    )
                }
            }
        }
        return result.distinctBy { it.uri }
    }

    private fun isPhoto(file: DocumentFile): Boolean =
        file.type?.startsWith("image/") == true ||
            file.name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
                ?.let { it in setOf("jpg", "jpeg", "png", "webp", "heic", "heif") } == true

    fun updateBackupSettings(settings: BackupSettings) = backupController.updateSettings(settings)

    fun pauseBackup() = runAction {
        backupController.pause()
    }

    fun resumeBackup() = runAction {
        backupController.resume()
    }

    fun setVisibleItems(items: List<MediaItem>) {
        tdlibController.setVisibleItems(
            items.filter {
                !it.isPlaceholder && it.trashedAt == 0L &&
                    !isTimeCapsuleHidden(it.capsuleUntil) &&
                    (mutableState.value.unlocked || !it.isLocked)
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

    fun retryBackup(id: String) = runAction {
        backupController.retry(id)
    }

    fun sendAgainBackup(id: String) = runAction {
        backupController.sendAgain(id)
    }

    fun freeUpSpace(id: String, confirmationGranted: Boolean = false) = runAction {
        DeletionConfirmation.requireConfirmed(confirmationGranted)
        backupController.freeUpSpace(id, confirmationGranted = true)
    }

    fun search(
        query: String,
        date: String,
        month: String,
        filter: SearchFilter = SearchFilter.ALL,
    ) {
        search(SearchRequest(query, date, month, filter))
    }

    fun search(request: SearchRequest) {
        val normalized = request.normalized()
        searchJob?.cancel()
        searchJob = null
        val generation = ++searchGeneration
        val range = try {
            searchDateRange(normalized)
        } catch (error: Exception) {
            mutableState.update {
                it.copy(
                    searchRequested = false,
                    searchQuery = normalized.query,
                    searchDate = normalized.date,
                    searchMonth = normalized.month,
                    searchFilter = normalized.filter,
                    searchResults = emptyList(),
                    selectedIds = emptySet(),
                    message = UserErrorMessage.from(error, "Search could not be completed."),
                )
            }
            return
        }
        mutableState.update { state ->
            state.copy(
                searchRequested = true,
                searchQuery = normalized.query,
                searchDate = normalized.date,
                searchMonth = normalized.month,
                searchFilter = normalized.filter,
                searchResults = emptyList(),
                selectedIds = emptySet(),
                message = null,
            )
        }
        val peopleQuery = parsePeopleQuery(normalized.query, mutableState.value.people)
        searchJob = viewModelScope.launch {
            if (searchGeneration != generation) return@launch
            if (normalized.query.isNotBlank() || normalized.date.isNotBlank() ||
                normalized.month.isNotBlank() || normalized.filter != SearchFilter.ALL
            ) {
                try {
                    repository.saveRecentSearch(normalized)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // A history write must not make the offline search itself unavailable.
                }
            }
            try {
                repository.searchMediaWithPeople(
                    query = peopleQuery.remainingQuery,
                    personIds = peopleQuery.personIds,
                    fromTime = range.fromTime,
                    toTime = range.toTime,
                    filter = normalized.filter,
                ).collect { results ->
                    if (searchGeneration == generation) {
                        mutableState.update { state ->
                            if (state.searchRequested) state.copy(searchResults = results) else state
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (searchGeneration == generation) {
                    mutableState.update {
                        it.copy(message = UserErrorMessage.from(error, "Search could not be completed."))
                    }
                }
            }
        }
    }

    fun clearSearch() {
        searchGeneration++
        searchJob?.cancel()
        searchJob = null
        mutableState.update { state ->
            state.copy(
                searchRequested = false,
                searchResults = emptyList(),
                searchQuery = "",
                searchDate = "",
                searchMonth = "",
                searchFilter = SearchFilter.ALL,
                selectedIds = emptySet(),
                message = null,
            )
        }
    }

    private fun searchDateRange(request: SearchRequest): DateRange = when {
        request.month.isNotBlank() -> parseMonth(request.month)
        request.date.isNotBlank() -> parseDay(request.date)
        else -> DateRange(0L, 0L)
    }

    private fun parseDay(value: String): DateRange {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        val date = parseStrict(format, value, "Use a date in yyyy-MM-dd format.")
        val calendar = Calendar.getInstance().apply { time = date }
        return dayDateRange(
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH),
        )
    }

    private fun parseMonth(value: String): DateRange {
        val format = SimpleDateFormat("yyyy-MM", Locale.US).apply { isLenient = false }
        val date: Date = parseStrict(format, value, "Use a month in yyyy-MM format.")
        val calendar = Calendar.getInstance().apply { time = date }
        return monthDateRange(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH))
    }

    private fun parseStrict(format: SimpleDateFormat, value: String, message: String): Date {
        val position = ParsePosition(0)
        val parsed = format.parse(value, position)
        if (parsed == null || position.index != value.length) throw IllegalArgumentException(message)
        return parsed
    }

    fun toggleSelection(id: String) {
        mutableState.update { state ->
            val alreadySelected = id in state.selectedIds
            val item = selectionItems(state).firstOrNull { it.id == id }
            if (!alreadySelected &&
                (item == null || item.trashedAt != 0L || isTimeCapsuleHidden(item.capsuleUntil) ||
                    item.isLocked && !state.unlocked)
            ) {
                return@update state
            }
            // Deselecting is always allowed, including a stale row hidden by a newer lock/trash update.
            state.copy(
                selectedIds = if (alreadySelected) state.selectedIds - id
                else state.selectedIds + id,
            )
        }
    }

    fun clearSelection() = mutableState.update { it.copy(selectedIds = emptySet()) }

    fun selectedItems(): List<MediaItem> {
        val state = mutableState.value
        val ids = state.selectedIds
        return visibleSelectionItems(state).filter { it.id in ids }
    }

    fun toggleFavorite(id: String) = runAction {
        val item = findItem(id) ?: return@runAction
        repository.setFavorite(id, !item.isFavorite)
    }

    fun moveToTrash(id: String) = runAction {
        val item = findItem(id) ?: return@runAction
        if (item.trashedAt != 0L) return@runAction
        repository.moveToTrash(id)
        mutableState.update { state -> state.copy(selectedIds = state.selectedIds - id) }
    }

    fun restoreFromTrash(id: String) = runAction {
        val item = findAnyItem(id) ?: return@runAction
        if (item.trashedAt == 0L) return@runAction
        if (item.isLocked && !mutableState.value.unlocked) {
            throw SecurityException("Unlock the locked folder before restoring this photo.")
        }
        if (!isTrashRecoveryAvailable(item.trashedAt)) {
            throw IllegalStateException("The 30-day trash recovery period has elapsed.")
        }
        repository.restoreFromTrash(id)
        mutableState.update { state -> state.copy(selectedIds = state.selectedIds - id) }
    }

    fun moveSelectedToTrash() = runAction {
        val ids = selectedItems().filter { it.trashedAt == 0L }.map { it.id }
        for (id in ids) repository.moveToTrash(id)
        mutableState.update { it.copy(selectedIds = emptySet()) }
    }

    fun lockItem(id: String) = runAction {
        val item = findItem(id) ?: return@runAction
        if (item.isLocked || item.trashedAt != 0L) return@runAction
        repository.setLocked(id, true)
        mutableState.update { state -> state.copy(selectedIds = state.selectedIds - id) }
    }

    fun removeFromLockedFolder(id: String) = runAction {
        val item = findAnyItem(id) ?: return@runAction
        if (!item.isLocked) return@runAction
        if (!mutableState.value.unlocked) {
            throw SecurityException("Unlock the locked folder before changing its lock.")
        }
        repository.setLocked(id, false)
    }

    /** Call only from BiometricPrompt's successful authentication callback. */
    fun unlockFolder() = mutableState.update { it.copy(unlocked = true) }

    fun lockFolder() {
        tdlibController.setVisibleItems(emptyList())
        mutableState.update { it.copy(unlocked = false, selectedIds = emptySet(), editingItem = null) }
    }

    fun startEdit(item: MediaItem) {
        val current = findItem(item.id)
        if (current == null || current.trashedAt != 0L) {
            mutableState.update { it.copy(message = "Unlock the folder and use a visible photo to edit.") }
            return
        }
        mutableState.update { it.copy(editingItem = current) }
    }

    fun prepareForEdit(item: MediaItem) = runAction {
        val current = findItem(item.id)
            ?: throw SecurityException("Unlock the folder before editing this photo.")
        if (current.trashedAt != 0L) throw IllegalStateException("Restore this photo before editing it.")
        val file = fileActions.prepare(current)
            ?: throw IllegalStateException("The original photo could not be downloaded.")
        mutableState.update { state ->
            state.copy(
                editingItem = state.editingItem?.takeIf { it.id == current.id }?.copy(
                    localPath = file.absolutePath,
                    downloadState = DownloadState.DOWNLOADED,
                ),
            )
        }
    }

    fun closeEditor() = mutableState.update { it.copy(editingItem = null) }

    fun saveEdit(edit: PhotoEdit) {
        val state = mutableState.value
        val item = state.editingItem ?: return
        if (state.busy) return
        if (findItem(item.id)?.trashedAt != 0L || item.isLocked && !state.unlocked) {
            mutableState.update { it.copy(message = "Unlock the folder and restore the photo before editing.") }
            return
        }
        mutableState.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                val copy = photoEditor.saveCopy(item, edit)
                if (!isNewEditedCopy(item, copy)) {
                    throw IllegalStateException("The edited copy must have a new ID and file.")
                }
                repository.saveLocalCopy(copy)
                mutableState.update { current ->
                    current.copy(
                        editingItem = null,
                        message = "Saved a new edited copy; the original is unchanged.",
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(message = UserErrorMessage.from(error, "The edit could not be saved."))
                }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    fun shareSelected(activity: Activity) = runAction {
        fileActions.share(selectedItems(), activity)
    }

    fun downloadSelected() = runAction {
        fileActions.download(selectedItems())
        mutableState.update { it.copy(message = "Downloaded the selected photo(s) to Pictures/MyGallery.") }
    }

    /** Deletes channel content only after confirmation and the full 30-day recovery window. */
    fun deletePermanently(ids: List<String>, confirmationGranted: Boolean = false) = runAction {
        DeletionConfirmation.requireConfirmed(confirmationGranted)
        val state = mutableState.value
        val items = (state.trashedItems + state.lockedItems)
            .filter { it.trashedAt > 0L && it.id in ids }
            .distinctBy { it.id }
        if (items.isEmpty()) return@runAction
        if (items.any { it.isLocked && !state.unlocked }) {
            mutableState.update { it.copy(message = "Unlock the locked folder before deleting this photo.") }
            return@runAction
        }
        val notReady = items.firstOrNull { !isTrashRecoveryAvailable(it.trashedAt) }
        if (notReady != null) {
            mutableState.update {
                it.copy(message = "This photo is still inside its 30-day recovery period.")
            }
            return@runAction
        }
        for (item in items) {
            try {
                if (!item.isLocalCopy) {
                    tdlibController.deleteChannelMessages(item.chatId, listOf(item.messageId))
                }
                repository.deletePermanently(item, confirmationGranted = true)
            } catch (error: Exception) {
                // Keep the trash row when remote deletion fails, so recovery is not lost.
                mutableState.update {
                    it.copy(
                        message = UserErrorMessage.from(
                            error,
                            "Channel deletion failed. The local record was kept.",
                        ),
                    )
                }
            }
        }
        mutableState.update { it.copy(selectedIds = emptySet()) }
    }

    fun startCleaner() {
        val items = mutableState.value.items
        if (items.isEmpty()) {
            mutableState.update { it.copy(message = "There are no visible photos to analyze.") }
            return
        }
        mutableState.update {
            it.copy(
                cleanerActive = true,
                cleanerCandidates = emptyList(),
                cleanerGroups = emptyList(),
                cleanerReview = CleanerReview(),
                cleanerSkippedCount = 0,
                cleanerConfirmationVisible = false,
            )
        }
        runAction {
            val analysis = cleanerManager.analyze(items)
            mutableState.update { state ->
                state.copy(
                    cleanerCandidates = analysis.candidates,
                    cleanerGroups = analysis.duplicateGroups,
                    cleanerSkippedCount = analysis.skippedCount,
                    message = if (analysis.candidates.isEmpty()) {
                        "No duplicate or likely blurred photos were found${if (analysis.skippedCount > 0) "; ${analysis.skippedCount} photo(s) could not be read" else ""}."
                    } else {
                        "Review ${analysis.candidates.size} photo(s). Swipes do not delete anything."
                    },
                )
            }
        }
    }

    fun setCleanerDecision(itemId: String, decision: CleanerDecision) {
        mutableState.update { state ->
            if (state.cleanerCandidates.none { it.item.id == itemId }) state else {
                state.copy(cleanerReview = state.cleanerReview.withDecision(itemId, decision))
            }
        }
    }

    fun requestCleanerConfirmation() {
        val state = mutableState.value
        if (state.cleanerReview.removalIds(confirmationGranted = true).isEmpty()) {
            mutableState.update { it.copy(message = "Swipe or choose Remove on at least one photo first.") }
            return
        }
        mutableState.update { it.copy(cleanerConfirmationVisible = true) }
    }

    fun confirmCleaner() = runAction {
        val state = mutableState.value
        if (!state.cleanerConfirmationVisible) return@runAction
        val count = cleanerManager.confirmCleaner(
            review = state.cleanerReview,
            confirmationGranted = true,
            candidateIds = state.cleanerCandidates.map { it.item.id }.toSet(),
        )
        mutableState.update {
            it.copy(
                cleanerConfirmationVisible = false,
                cleanerActive = false,
                cleanerCandidates = emptyList(),
                cleanerGroups = emptyList(),
                cleanerReview = CleanerReview(),
                message = "Moved $count photo(s) to Trash. Nothing was permanently deleted.",
            )
        }
    }

    fun cancelCleanerConfirmation() = mutableState.update { it.copy(cleanerConfirmationVisible = false) }

    fun closeCleaner() = mutableState.update {
        it.copy(
            cleanerActive = false,
            cleanerCandidates = emptyList(),
            cleanerGroups = emptyList(),
            cleanerReview = CleanerReview(),
            cleanerConfirmationVisible = false,
        )
    }

    fun setTimeCapsule(id: String, hideUntil: Long) = runAction {
        val item = findAnyItem(id)
            ?: throw IllegalStateException("The photo is no longer available.")
        if (item.trashedAt != 0L) throw IllegalStateException("Restore this photo before changing its capsule.")
        if (item.isLocked && !mutableState.value.unlocked) {
            throw SecurityException("Unlock the locked folder before changing its capsule.")
        }
        if (hideUntil > 0L) requireFutureCapsuleDate(hideUntil, System.currentTimeMillis())
        repository.setCapsuleUntil(id, hideUntil)
        mutableState.update {
            it.copy(
                selectedIds = it.selectedIds - id,
                message = if (hideUntil == 0L) "Time capsule removed." else "Photo hidden until the selected future date.",
            )
        }
    }

    fun clearTimeCapsule(id: String) = setTimeCapsule(id, 0L)

    fun exportPortable() = runAction {
        val result = portableLibraryManager.exportLibrary { progress ->
            mutableState.update { it.copy(portableProgress = progress) }
        }
        mutableState.update { state ->
            state.copy(
                portableProgress = null,
                portableArchives = (state.portableArchives + result.archive).distinctBy { it.messageId },
                message = "Exported ${result.photoCount} photo(s) as a verified ${result.archiveBytes}-byte archive to Saved Messages.",
            )
        }
    }

    fun refreshPortableArchives() = runAction {
        val archives = portableLibraryManager.listArchives()
        mutableState.update { it.copy(portableArchives = archives) }
    }

    fun restorePortable(archive: SavedMessagesArchive) = runAction {
        val result = portableLibraryManager.restoreArchive(archive)
        mutableState.update {
            it.copy(
                portableProgress = null,
                message = "Verified and restored ${result.photoCount} photo(s) and ${result.customAlbumCount} custom album(s).",
            )
        }
    }

    fun refreshStorage() {
        viewModelScope.launch {
            try {
                val insights = portableLibraryManager.storageInsights()
                val limit = portableLibraryManager.cacheLimitBytes()
                mutableState.update {
                    it.copy(
                        storageInsights = insights,
                        cacheLimitMegabytes = if (limit == 0L) "" else (limit / ONE_MEGABYTE).toString(),
                    )
                }
            } catch (error: Exception) {
                mutableState.update { it.copy(message = UserErrorMessage.from(error, "Storage insights are unavailable.")) }
            }
        }
    }

    fun setCacheLimit(megabytes: Long) {
        require(megabytes >= 0L && megabytes <= Long.MAX_VALUE / ONE_MEGABYTE) {
            "Enter a valid cache limit."
        }
        runAction {
            portableLibraryManager.setCacheLimitBytes(megabytes * ONE_MEGABYTE)
            refreshStorage()
            mutableState.update { it.copy(message = if (megabytes == 0L) "Cache limit disabled." else "Cache limit saved.") }
        }
    }

    fun enforceCacheLimit() = runAction {
        val result = portableLibraryManager.enforceCacheLimit()
        refreshStorage()
        mutableState.update {
            it.copy(
                message = if (result.overLimit) {
                    "The limit is still exceeded; no unsafe files were deleted."
                } else {
                    "Deleted ${result.deletedFiles} eligible cache file(s), freeing ${result.deletedBytes} bytes."
                },
            )
        }
    }

    private fun findAnyItem(id: String): MediaItem? = mutableState.value.let { state ->
        (selectionItems(state) + state.capsuleItems).firstOrNull { it.id == id }
    }

    private fun findItem(id: String): MediaItem? = mutableState.value.let { state ->
        findAnyItem(id)?.takeIf {
            !isTimeCapsuleHidden(it.capsuleUntil) && (!it.isLocked || state.unlocked)
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true, message = null) }
            try {
                block()
            } catch (error: Exception) {
                mutableState.update { it.copy(message = UserErrorMessage.from(error, "The action could not be completed.")) }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }
}
