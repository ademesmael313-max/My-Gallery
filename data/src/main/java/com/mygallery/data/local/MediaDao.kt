package com.mygallery.data.local

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.mygallery.core.domain.DownloadState
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {
    @Query("SELECT * FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC, message_id DESC")
    fun observePagedItems(): PagingSource<Int, MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id AND is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER)))")
    fun observeItem(id: String): Flow<MediaItemEntity?>

    @Query(
        "SELECT * FROM media_items WHERE id = :id AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) " +
            "AND (:includeLocked = 1 OR is_locked = 0)",
    )
    fun observeItemWithAccess(id: String, includeLocked: Boolean): Flow<MediaItemEntity?>

    /** Lightweight dates and stable IDs let the timeline address unloaded Paging placeholders. */
    @Query("SELECT id, message_id, taken_at, kind FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC, message_id DESC")
    fun observeTimelineMetadata(): Flow<List<TimelineMetadataEntity>>

    /** Cloud state updates independently of the timeline's date grouping. */
    @Query(
        "SELECT id, message_id, taken_at, kind, local_path, download_state, remote_file_id, tdlib_file_id, " +
            "thumbnail_path, thumbnail_remote_file_id, thumbnail_file_id, thumbnail_download_state " +
            "FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC, message_id DESC",
    )
    fun observeCloudMetadata(): Flow<List<CloudMetadataEntity>>

    /** Discovery opts into miniature bytes; the regular timeline stream stays lightweight. */
    @Query(
        "SELECT id, message_id, taken_at, kind, local_path, download_state, remote_file_id, tdlib_file_id, " +
            "thumbnail_path, thumbnail_remote_file_id, thumbnail_file_id, thumbnail_download_state, minithumbnail " +
            "FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC, message_id DESC",
    )
    fun observeDiscoveryMetadata(): Flow<List<DiscoveryMetadataEntity>>

    @Query("SELECT * FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC, message_id DESC")
    fun observeLibraryItems(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE is_favorite = 1 AND is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC")
    fun observeFavoriteItems(): Flow<List<MediaItemEntity>>

    /** Explicit capsule review only; locked rows are filtered by the unlocked UI state. */
    @Query("SELECT * FROM media_items WHERE trashed_at = 0 AND capsule_until > (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER)) ORDER BY capsule_until ASC")
    fun observeCapsuleItems(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE is_locked = 1 ORDER BY taken_at DESC")
    fun observeLockedItems(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE trashed_at > 0 AND is_locked = 0 ORDER BY trashed_at DESC")
    fun observeTrashedItems(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE trashed_at > 0 ORDER BY trashed_at DESC")
    suspend fun trashedItems(): List<MediaItemEntity>

    @Query(
        "SELECT * FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) " +
            "AND (:query = '' OR caption LIKE :pattern OR file_name LIKE :pattern OR " +
            "local_path LIKE :pattern OR remote_file_id LIKE :pattern OR id LIKE :pattern OR " +
            "CAST(tdlib_file_id AS TEXT) LIKE :pattern OR CAST(message_id AS TEXT) LIKE :pattern OR " +
            "smart_labels LIKE :pattern OR smart_text LIKE :pattern) " +
            "AND (:fromTime = 0 OR taken_at >= :fromTime) " +
            "AND (:toTime = 0 OR taken_at <= :toTime) " +
            "ORDER BY taken_at DESC, message_id DESC",
    )
    fun searchMedia(
        query: String,
        pattern: String,
        fromTime: Long,
        toTime: Long,
    ): Flow<List<MediaItemEntity>>

    @Query(
        "SELECT * FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) " +
            "AND (:fromTime = 0 OR taken_at >= :fromTime) " +
            "AND (:toTime = 0 OR taken_at <= :toTime) " +
            "AND (" +
            "(:filter = 'all' AND (:query = '' OR caption LIKE :pattern OR file_name LIKE :pattern OR " +
            "local_path LIKE :pattern OR remote_file_id LIKE :pattern OR id LIKE :pattern OR " +
            "CAST(tdlib_file_id AS TEXT) LIKE :pattern OR CAST(message_id AS TEXT) LIKE :pattern OR " +
            "smart_labels LIKE :pattern OR smart_text LIKE :pattern)) OR " +
            "(:filter = 'caption' AND caption != '' AND (:query = '' OR caption LIKE :pattern)) OR " +
            "(:filter = 'file' AND file_name != '' AND (:query = '' OR file_name LIKE :pattern)) OR " +
            "(:filter = 'labels' AND smart_labels != '' AND (:query = '' OR smart_labels LIKE :pattern)) OR " +
            "(:filter = 'ocr' AND smart_text != '' AND (:query = '' OR smart_text LIKE :pattern)) OR " +
            "(:filter = 'favorites' AND is_favorite = 1 AND (:query = '' OR caption LIKE :pattern OR " +
            "file_name LIKE :pattern OR smart_labels LIKE :pattern OR smart_text LIKE :pattern))" +
            ") ORDER BY taken_at DESC, message_id DESC",
    )
    fun searchMediaWithFilter(
        query: String,
        pattern: String,
        fromTime: Long,
        toTime: Long,
        filter: String,
    ): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM search_history ORDER BY created_at DESC, id DESC LIMIT :limit")
    fun observeRecentSearches(limit: Int): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSearchHistory(item: SearchHistoryEntity)

    @Query(
        "DELETE FROM search_history WHERE query = :query AND date = :date " +
            "AND month = :month AND category = :category",
    )
    suspend fun deleteRecentSearch(
        query: String,
        date: String,
        month: String,
        category: String,
    )

    @Query("SELECT id FROM search_history ORDER BY created_at DESC, id DESC")
    suspend fun recentSearchIds(): List<Long>

    @Query("DELETE FROM search_history WHERE id = :id")
    suspend fun deleteSearchHistory(id: Long)

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()

    @Transaction
    suspend fun saveRecentSearch(item: SearchHistoryEntity, limit: Int) {
        deleteRecentSearch(item.query, item.date, item.month, item.category)
        insertSearchHistory(item.copy(id = 0L))
        for (id in recentSearchIds().drop(limit)) {
            deleteSearchHistory(id)
        }
    }

    @Query("SELECT * FROM media_items WHERE id IN (:ids) AND is_locked = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER)))")
    suspend fun itemsByIds(ids: List<String>): List<MediaItemEntity>

    /** Explicit export includes capsules, but never locked or trashed rows. */
    @Query("SELECT * FROM media_items WHERE trashed_at = 0 AND is_locked = 0 ORDER BY taken_at DESC")
    suspend fun itemsForPortableExport(): List<MediaItemEntity>

    /** Storage accounting includes every non-trashed row, including locked and capsule-hidden rows. */
    @Query("SELECT * FROM media_items WHERE trashed_at = 0 ORDER BY taken_at DESC")
    suspend fun itemsForStorage(): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id")
    suspend fun itemById(id: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE smart_status = 'PENDING' AND local_path IS NOT NULL ORDER BY taken_at DESC LIMIT :limit")
    suspend fun pendingSmartItems(limit: Int): List<MediaItemEntity>

    /** Recover process-death rows before selecting candidates; never exceed the attempt cap. */
    @Query(
        "UPDATE media_items SET " +
            "smart_status = CASE WHEN smart_attempts < :maxAttempts THEN 'PENDING' ELSE 'SKIPPED' END, " +
            "smart_next_attempt_at = 0, " +
            "smart_error = CASE WHEN smart_attempts >= :maxAttempts THEN " +
            "'Interrupted after final indexing attempt' ELSE smart_error END " +
            "WHERE smart_status = 'INDEXING'",
    )
    suspend fun recoverInterruptedSmartIndexes(maxAttempts: Int)

    /** Candidates are filtered by the durable retry policy in SmartIndexer. */
    @Query(
        "SELECT * FROM media_items WHERE local_path IS NOT NULL AND (" +
            "smart_status = 'INDEXING' OR " +
            "(smart_status IN ('PENDING', 'FAILED') AND smart_attempts < :maxAttempts)) " +
            "ORDER BY smart_next_attempt_at ASC, smart_indexed_at ASC, taken_at DESC, id ASC LIMIT :limit",
    )
    suspend fun smartIndexCandidates(limit: Int, maxAttempts: Int): List<MediaItemEntity>

    @Query(
        "SELECT EXISTS(SELECT 1 FROM media_items WHERE local_path IS NOT NULL AND (" +
            "smart_status = 'INDEXING' OR " +
            "(smart_status IN ('PENDING', 'FAILED') AND smart_attempts < :maxAttempts)))",
    )
    suspend fun hasSmartIndexWork(maxAttempts: Int): Boolean

    @Query("UPDATE media_items SET smart_status = :status, smart_labels = :labels, smart_text = :text, smart_indexed_at = :indexedAt WHERE id = :id")
    suspend fun updateSmartIndex(
        id: String,
        status: String,
        labels: String,
        text: String,
        indexedAt: Long,
    )

    @Query(
        "UPDATE media_items SET smart_status = 'INDEXING', smart_attempts = smart_attempts + 1, " +
            "smart_next_attempt_at = 0, smart_error = '' WHERE id = :id",
    )
    suspend fun markSmartIndexRunning(id: String)

    @Query(
        "UPDATE media_items SET smart_status = 'INDEXED', smart_labels = :labels, " +
            "smart_text = :text, smart_indexed_at = :indexedAt, smart_next_attempt_at = 0, " +
            "smart_error = '' WHERE id = :id",
    )
    suspend fun completeSmartIndex(
        id: String,
        labels: String,
        text: String,
        indexedAt: Long,
    )

    @Query(
        "UPDATE media_items SET smart_status = :status, smart_labels = :labels, " +
            "smart_text = :text, smart_indexed_at = :indexedAt, " +
            "smart_next_attempt_at = :nextAttemptAt, smart_error = :error WHERE id = :id",
    )
    suspend fun updateSmartIndexFailure(
        id: String,
        status: String,
        labels: String,
        text: String,
        indexedAt: Long,
        nextAttemptAt: Long,
        error: String,
    )

    @Query(
        "UPDATE media_items SET smart_status = 'PENDING', smart_attempts = 0, " +
            "smart_next_attempt_at = 0, smart_error = '' WHERE id = :id",
    )
    suspend fun markSmartIndexPending(id: String)

    @Query("UPDATE media_items SET is_favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query("UPDATE media_items SET is_locked = :locked WHERE id = :id")
    suspend fun setLocked(id: String, locked: Boolean)

    @Query("UPDATE media_items SET capsule_until = :capsuleUntil WHERE id = :id AND trashed_at = 0")
    suspend fun setCapsuleUntil(id: String, capsuleUntil: Long): Int

    /** Invalidates time-based observers when a capsule expires without changing its value. */
    @Query("UPDATE media_items SET capsule_until = capsule_until WHERE capsule_until > 0 AND capsule_until <= :now")
    suspend fun touchDueCapsules(now: Long): Int

    @Query("UPDATE media_items SET trashed_at = :trashedAt WHERE id = :id AND trashed_at = 0")
    suspend fun moveToTrash(id: String, trashedAt: Long): Int

    /** Restore only while the strict 30-day recovery interval is still open. */
    @Query("UPDATE media_items SET trashed_at = 0 WHERE id = :id AND trashed_at > :oldestRestoreTime")
    suspend fun restoreFromTrash(id: String, oldestRestoreTime: Long): Int

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteItem(id: String)

    /** Editor copies are new rows; replacement could silently overwrite the source or another copy. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalItem(item: MediaItemEntity)

    /** Import is transactional; an existing identical deterministic restore is idempotent. */
    @Transaction
    suspend fun importPortableItems(items: List<MediaItemEntity>) {
        items.forEach { item ->
            val existing = itemById(item.id)
            if (existing == null) {
                insertLocalItem(item)
            } else {
                require(existing.isSamePortableRestore(item)) {
                    "A different portable item already uses this ID."
                }
            }
        }
    }

    @Query("SELECT * FROM media_items WHERE chat_id = :chatId")
    suspend fun itemsForChat(chatId: Long): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE chat_id = :chatId AND message_id = :messageId LIMIT 1")
    suspend fun findMessage(chatId: Long, messageId: Long): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE tdlib_file_id = :fileId LIMIT 1")
    suspend fun itemByFileId(fileId: Int): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE remote_file_id = :remoteId LIMIT 1")
    suspend fun itemByRemoteFileId(remoteId: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE thumbnail_file_id = :fileId LIMIT 1")
    suspend fun itemByThumbnailFileId(fileId: Int): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE thumbnail_remote_file_id = :remoteId LIMIT 1")
    suspend fun itemByThumbnailRemoteFileId(remoteId: String): MediaItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceAll(items: List<MediaItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replace(item: MediaItemEntity)

    @Query("SELECT COUNT(*) FROM media_items")
    suspend fun count(): Int

    @Query("DELETE FROM media_items WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun deleteMessage(chatId: Long, messageId: Long)

    @Query("DELETE FROM media_items WHERE chat_id = :chatId AND message_id IN (:messageIds)")
    suspend fun deleteMessages(chatId: Long, messageIds: List<Long>)

    @Query("DELETE FROM media_items")
    suspend fun clearMedia()

    @Query(
        "UPDATE media_items SET edit_date = :editDate " +
            "WHERE chat_id = :chatId AND message_id = :messageId",
    )
    suspend fun updateEditDate(chatId: Long, messageId: Long, editDate: Long)

    @Query(
        "UPDATE media_items SET local_path = :path, download_state = :state, " +
            "width = CASE WHEN :width > 0 THEN :width ELSE width END, " +
            "height = CASE WHEN :height > 0 THEN :height ELSE height END " +
            "WHERE tdlib_file_id = :fileId",
    )
    suspend fun updateDownload(
        fileId: Int,
        path: String?,
        state: DownloadState,
        width: Int,
        height: Int,
    )

    @Query(
        "UPDATE media_items SET local_path = :path, download_state = :state, " +
            "width = CASE WHEN :width > 0 THEN :width ELSE width END, " +
            "height = CASE WHEN :height > 0 THEN :height ELSE height END " +
            "WHERE remote_file_id = :remoteId",
    )
    suspend fun updateDownloadByRemoteId(
        remoteId: String,
        path: String?,
        state: DownloadState,
        width: Int,
        height: Int,
    )

    @Query("UPDATE media_items SET local_path = NULL, download_state = 'NOT_DOWNLOADED' WHERE local_path = :path")
    suspend fun clearLocalPath(path: String)

    @Query("UPDATE media_items SET thumbnail_path = NULL, thumbnail_download_state = 'NOT_DOWNLOADED' WHERE thumbnail_path = :path")
    suspend fun clearThumbnailPath(path: String)

    @Transaction
    suspend fun clearCachePaths(path: String) {
        clearLocalPath(path)
        clearThumbnailPath(path)
    }

    @Query("UPDATE media_items SET download_state = :state WHERE tdlib_file_id = :fileId")
    suspend fun markDownloadFailed(fileId: Int, state: DownloadState)

    @Query(
        "UPDATE media_items SET thumbnail_path = :path, thumbnail_download_state = :state, " +
            "thumbnail_width = CASE WHEN :width > 0 THEN :width ELSE thumbnail_width END, " +
            "thumbnail_height = CASE WHEN :height > 0 THEN :height ELSE thumbnail_height END " +
            "WHERE thumbnail_file_id = :fileId",
    )
    suspend fun updateThumbnailDownload(
        fileId: Int,
        path: String?,
        state: DownloadState,
        width: Int,
        height: Int,
    )

    @Query(
        "UPDATE media_items SET thumbnail_path = :path, thumbnail_download_state = :state, " +
            "thumbnail_width = CASE WHEN :width > 0 THEN :width ELSE thumbnail_width END, " +
            "thumbnail_height = CASE WHEN :height > 0 THEN :height ELSE thumbnail_height END " +
            "WHERE thumbnail_remote_file_id = :remoteId",
    )
    suspend fun updateThumbnailDownloadByRemoteId(
        remoteId: String,
        path: String?,
        state: DownloadState,
        width: Int,
        height: Int,
    )

    @Query("UPDATE media_items SET thumbnail_download_state = :state WHERE thumbnail_file_id = :fileId")
    suspend fun markThumbnailDownloadFailed(fileId: Int, state: DownloadState)

    @Query("SELECT * FROM backup_items ORDER BY updated_at DESC")
    fun observeBackups(): Flow<List<BackupItemEntity>>

    @Query("SELECT * FROM backup_items WHERE id = :id")
    suspend fun backupById(id: String): BackupItemEntity?

    @Query("SELECT * FROM backup_items WHERE source_uri = :uri LIMIT 1")
    suspend fun backupBySourceUri(uri: String): BackupItemEntity?

    @Query("SELECT * FROM backup_items WHERE content_hash = :hash AND state = 'VERIFIED' AND id != :excludeId LIMIT 1")
    suspend fun verifiedBackupByHash(hash: String, excludeId: String): BackupItemEntity?

    @Query("SELECT * FROM backup_items WHERE content_hash = :hash AND id != :excludeId AND state != 'FAILED' ORDER BY created_at, id")
    suspend fun activeBackupsByHash(hash: String, excludeId: String): List<BackupItemEntity>

    @Query("SELECT * FROM backup_items WHERE state IN ('PENDING', 'UPLOADING', 'RETRY') ORDER BY created_at, id LIMIT :limit")
    suspend fun pendingBackups(limit: Int): List<BackupItemEntity>

    @Query("SELECT * FROM backup_items WHERE state = 'RECONCILE' ORDER BY created_at, id LIMIT :limit")
    suspend fun reconciliationBackups(limit: Int): List<BackupItemEntity>

    @Query("UPDATE backup_items SET state = 'RECONCILE', error_message = :message, updated_at = :updatedAt WHERE state = 'UPLOADING'")
    suspend fun markUploadingForReconciliation(message: String, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceBackup(item: BackupItemEntity)

    @Query("SELECT * FROM channel_sync_state WHERE filter = :filter")
    suspend fun syncState(filter: String): ChannelSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceSyncState(state: ChannelSyncStateEntity)

    @Query("DELETE FROM channel_sync_state")
    suspend fun clearSyncStates()

    @Query("DELETE FROM backup_items")
    suspend fun clearBackups()

    /** Atomically indexes a successful page and advances only its own resumable cursor. */
    @Transaction
    suspend fun saveBatch(
        chatId: Long,
        items: List<MediaItemEntity>,
        filter: String,
        nextCursor: Long?,
        complete: Boolean,
    ) {
        val previous = itemsForChat(chatId).associateBy { it.messageId }
        replaceAll(items.map { it.withPreservedDownload(previous[it.messageId]) })
        if (nextCursor != null) {
            replaceSyncState(
                ChannelSyncStateEntity(
                    filter = filter,
                    nextFromMessageId = nextCursor,
                    status = if (complete) "COMPLETE" else "SYNCING",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    /** Inserts a live message, updates edited metadata, or removes a no-longer-media message. */
    @Transaction
    suspend fun saveLiveMessage(chatId: Long, messageId: Long, item: MediaItemEntity?) {
        if (item == null) {
            deleteMessage(chatId, messageId)
            return
        }
        replace(item.withPreservedDownload(findMessage(chatId, messageId)))
    }

    @Transaction
    suspend fun clearCache() {
        clearMedia()
        clearSyncStates()
        clearBackups()
        clearSearchHistory()
    }
}
