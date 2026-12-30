package com.mygallery.data.repository

import android.content.Context
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.mygallery.core.domain.DeletionConfirmation
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.RecentSearch
import com.mygallery.core.domain.requireFutureCapsuleDate
import com.mygallery.core.domain.TRASH_RECOVERY_MILLIS
import com.mygallery.core.domain.SearchFilter
import com.mygallery.core.domain.SearchRequest
import com.mygallery.core.domain.TimelineMetadata
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.PeopleDao
import com.mygallery.data.local.SearchHistoryEntity
import com.mygallery.data.local.toRecentSearch
import com.mygallery.data.local.isAppOwnedEditedCopy
import com.mygallery.data.local.isAppOwnedPortableRestore
import com.mygallery.data.local.toEntity
import com.mygallery.data.local.toMediaItem
import com.mygallery.data.local.toTimelineMetadata
import com.mygallery.data.local.toCloudTimelineMetadata
import com.mygallery.data.local.toDiscoveryTimelineMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private const val RECENT_SEARCH_LIMIT = 8

interface GalleryRepository {
    fun observeMediaItems(): Flow<PagingData<MediaItem>>

    fun observeTimelineMetadata(): Flow<List<TimelineMetadata>> =
        kotlinx.coroutines.flow.emptyFlow()

    /** Cloud state is separate from date grouping so downloads do not rebuild timeline rows. */
    fun observeCloudMetadata(): Flow<List<TimelineMetadata>> =
        kotlinx.coroutines.flow.emptyFlow()

    /** Optional discovery projection; regular gallery consumers do not load miniature bytes. */
    fun observeDiscoveryMetadata(): Flow<List<TimelineMetadata>> =
        kotlinx.coroutines.flow.emptyFlow()

    fun observeMediaItem(id: String): Flow<MediaItem?>

    /** Detail access is explicitly gated by the caller's biometric-unlocked state. */
    fun observeMediaItemWithAccess(id: String, includeLocked: Boolean): Flow<MediaItem?> =
        observeMediaItem(id)

    fun observeLibraryItems(): Flow<List<MediaItem>>
    fun observeCapsuleItems(): Flow<List<MediaItem>>
    fun observeFavoriteItems(): Flow<List<MediaItem>>
    fun observeLockedItems(): Flow<List<MediaItem>>
    fun observeTrashedItems(): Flow<List<MediaItem>>
    fun searchMedia(query: String, fromTime: Long = 0L, toTime: Long = 0L): Flow<List<MediaItem>>

    fun searchMediaWithFilter(
        query: String,
        fromTime: Long = 0L,
        toTime: Long = 0L,
        filter: SearchFilter = SearchFilter.ALL,
    ): Flow<List<MediaItem>> = searchMedia(query, fromTime, toTime)

    /** Adds an ANDed people filter while retaining the existing caption/label/OCR filters. */
    fun searchMediaWithPeople(
        query: String,
        personIds: List<String>,
        fromTime: Long = 0L,
        toTime: Long = 0L,
        filter: SearchFilter = SearchFilter.ALL,
    ): Flow<List<MediaItem>> = searchMediaWithFilter(query, fromTime, toTime, filter)

    fun observeRecentSearches(): Flow<List<RecentSearch>> =
        kotlinx.coroutines.flow.emptyFlow()

    suspend fun saveRecentSearch(request: SearchRequest) {}
    suspend fun clearRecentSearches() {}

    suspend fun itemsByIds(ids: List<String>): List<MediaItem>
    suspend fun itemsForPortableExport(): List<MediaItem>
    suspend fun itemsForStorage(): List<MediaItem>
    suspend fun importPortableItems(items: List<MediaItem>)
    suspend fun setFavorite(id: String, favorite: Boolean)
    suspend fun setLocked(id: String, locked: Boolean)
    suspend fun setCapsuleUntil(id: String, capsuleUntil: Long)
    suspend fun clearCacheFile(path: String)
    suspend fun moveToTrash(id: String, trashedAt: Long = System.currentTimeMillis())
    suspend fun restoreFromTrash(id: String)
    suspend fun saveLocalCopy(item: MediaItem)
    suspend fun deletePermanently(item: MediaItem, confirmationGranted: Boolean = false)
}

@Singleton
class RoomGalleryRepository @Inject constructor(
    private val dao: MediaDao,
    private val peopleDao: PeopleDao,
    @ApplicationContext private val context: Context,
    capsuleVisibilityRefresher: CapsuleVisibilityRefresher,
) : GalleryRepository {
    init {
        capsuleVisibilityRefresher.start()
    }

    override fun observeMediaItems(): Flow<PagingData<MediaItem>> =
        Pager(
            config = PagingConfig(
                pageSize = 80,
                initialLoadSize = 160,
                prefetchDistance = 40,
                enablePlaceholders = true,
                // A scrub jump should reload near its landing page, not walk every page.
                jumpThreshold = 240,
                maxSize = 500,
            ),
            pagingSourceFactory = dao::observePagedItems,
        ).flow.map { pagingData ->
            pagingData.map { entity -> entity.toMediaItem() }
        }

    override fun observeTimelineMetadata(): Flow<List<TimelineMetadata>> =
        dao.observeTimelineMetadata().map { entities -> entities.map { it.toTimelineMetadata() } }
            .distinctUntilChanged()

    override fun observeCloudMetadata(): Flow<List<TimelineMetadata>> =
        dao.observeCloudMetadata().map { entities ->
            entities.map { it.toCloudTimelineMetadata() }
        }.distinctUntilChanged()

    override fun observeDiscoveryMetadata(): Flow<List<TimelineMetadata>> =
        dao.observeDiscoveryMetadata().map { entities ->
            entities.map { it.toDiscoveryTimelineMetadata() }
        }
            .distinctUntilChanged()

    override fun observeMediaItem(id: String): Flow<MediaItem?> =
        dao.observeItemWithAccess(id, includeLocked = false).map { entity -> entity?.toMediaItem() }

    override fun observeMediaItemWithAccess(id: String, includeLocked: Boolean): Flow<MediaItem?> =
        dao.observeItemWithAccess(id, includeLocked).map { entity -> entity?.toMediaItem() }

    override fun observeLibraryItems(): Flow<List<MediaItem>> =
        dao.observeLibraryItems().map { entities -> entities.map { it.toMediaItem() } }

    override fun observeCapsuleItems(): Flow<List<MediaItem>> =
        dao.observeCapsuleItems().map { entities -> entities.map { it.toMediaItem() } }

    override fun observeFavoriteItems(): Flow<List<MediaItem>> =
        dao.observeFavoriteItems().map { entities -> entities.map { it.toMediaItem() } }

    override fun observeLockedItems(): Flow<List<MediaItem>> =
        dao.observeLockedItems().map { entities -> entities.map { it.toMediaItem() } }

    override fun observeTrashedItems(): Flow<List<MediaItem>> =
        dao.observeTrashedItems().map { entities -> entities.map { it.toMediaItem() } }

    override fun searchMedia(
        query: String,
        fromTime: Long,
        toTime: Long,
    ): Flow<List<MediaItem>> {
        val trimmed = query.trim()
        return dao.searchMedia(
            query = trimmed,
            pattern = if (trimmed.isEmpty()) "%%" else "%$trimmed%",
            fromTime = fromTime,
            toTime = toTime,
        ).map { entities -> entities.map { it.toMediaItem() } }
    }

    override fun searchMediaWithFilter(
        query: String,
        fromTime: Long,
        toTime: Long,
        filter: SearchFilter,
    ): Flow<List<MediaItem>> {
        val trimmed = query.trim()
        return dao.searchMediaWithFilter(
            query = trimmed,
            pattern = if (trimmed.isEmpty()) "%%" else "%$trimmed%",
            fromTime = fromTime,
            toTime = toTime,
            filter = filter.id,
        ).map { entities -> entities.map { it.toMediaItem() } }
    }

    override fun searchMediaWithPeople(
        query: String,
        personIds: List<String>,
        fromTime: Long,
        toTime: Long,
        filter: SearchFilter,
    ): Flow<List<MediaItem>> {
        val trimmed = query.trim()
        val results = dao.searchMediaWithFilter(
            query = trimmed,
            pattern = if (trimmed.isEmpty()) "%%" else "%$trimmed%",
            fromTime = fromTime,
            toTime = toTime,
            filter = filter.id,
        )
        if (personIds.isEmpty()) {
            return results.map { entities -> entities.map { it.toMediaItem() } }
        }
        val wantedPeople = personIds.toSet()
        val allowedMedia = combine(peopleDao.facesFlow(), peopleDao.peopleFlow()) { faces, visiblePeople ->
            val visiblePersonIds = visiblePeople.map { it.id }.toSet()
            if (wantedPeople.any { it !in visiblePersonIds }) {
                emptySet<String>()
            } else {
                faces.filter { it.personId in wantedPeople }
                    .groupBy { it.mediaId }
                    .filterValues { grouped ->
                        wantedPeople.all { personId -> grouped.any { it.personId == personId } }
                    }
                    .keys.toSet()
            }
        }
        return combine(results, allowedMedia) { entities, allowedIds ->
            entities.filter { it.id in allowedIds }.map { it.toMediaItem() }
        }
    }

    override fun observeRecentSearches(): Flow<List<RecentSearch>> =
        dao.observeRecentSearches(RECENT_SEARCH_LIMIT).map { entities ->
            entities.map { it.toRecentSearch() }
        }

    override suspend fun saveRecentSearch(request: SearchRequest) {
        val normalized = request.normalized()
        dao.saveRecentSearch(
            SearchHistoryEntity(
                query = normalized.query,
                date = normalized.date,
                month = normalized.month,
                category = normalized.filter.id,
                createdAt = System.currentTimeMillis(),
            ),
            RECENT_SEARCH_LIMIT,
        )
    }

    override suspend fun clearRecentSearches() = dao.clearSearchHistory()

    override suspend fun itemsByIds(ids: List<String>): List<MediaItem> {
        val distinct = ids.distinct()
        if (distinct.isEmpty()) return emptyList()
        return dao.itemsByIds(distinct).map { it.toMediaItem() }
    }

    override suspend fun itemsForPortableExport(): List<MediaItem> =
        dao.itemsForPortableExport().map { it.toMediaItem() }

    override suspend fun itemsForStorage(): List<MediaItem> =
        dao.itemsForStorage().map { it.toMediaItem() }

    override suspend fun importPortableItems(items: List<MediaItem>) {
        dao.importPortableItems(items.map { it.toEntity() })
    }

    override suspend fun setFavorite(id: String, favorite: Boolean) = dao.setFavorite(id, favorite)

    override suspend fun setLocked(id: String, locked: Boolean) = dao.setLocked(id, locked)

    override suspend fun setCapsuleUntil(id: String, capsuleUntil: Long) {
        if (capsuleUntil > 0L) requireFutureCapsuleDate(capsuleUntil, System.currentTimeMillis())
        require(capsuleUntil >= 0L) { "Capsule date cannot be negative." }
        if (dao.setCapsuleUntil(id, capsuleUntil) == 0) {
            throw IllegalStateException("The photo is unavailable or already trashed.")
        }
    }

    override suspend fun clearCacheFile(path: String) {
        dao.clearCachePaths(path)
    }

    override suspend fun moveToTrash(id: String, trashedAt: Long) {
        // Do not restart the recovery clock when an already-trashed row is touched again.
        dao.moveToTrash(id, trashedAt)
    }

    override suspend fun restoreFromTrash(id: String) {
        val oldestAllowed = System.currentTimeMillis() - TRASH_RECOVERY_MILLIS
        if (dao.restoreFromTrash(id, oldestAllowed) == 0) {
            throw IllegalStateException("The 30-day trash recovery period has elapsed.")
        }
    }

    override suspend fun saveLocalCopy(item: MediaItem) = dao.insertLocalItem(item.toEntity())

    override suspend fun deletePermanently(item: MediaItem, confirmationGranted: Boolean) {
        DeletionConfirmation.requireConfirmed(confirmationGranted)
        // Never delete a TDLib cache file as a side effect of a database row deletion. Only
        // app-owned editor copies and verified portable-restore files are safe deletion targets.
        if (item.isLocalCopy) {
            item.localPath?.let { path ->
                if (!isAppOwnedEditedCopy(context, path) && !isAppOwnedPortableRestore(context, path)) {
                    throw IllegalStateException("The local path is not an app-owned local copy.")
                }
                val file = File(path)
                if (file.exists() && !file.delete()) {
                    throw IllegalStateException("The local edited copy could not be deleted.")
                }
            }
        }
        dao.deleteItem(item.id)
    }
}
