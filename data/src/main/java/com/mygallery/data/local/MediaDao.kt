package com.mygallery.data.local

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.tdlib.isLegacyNumericRemoteUniqueIdentity
import com.mygallery.core.tdlib.isDownloadableRemoteId
import com.mygallery.core.tdlib.isPersistentRemoteFileIdentity
import com.mygallery.core.tdlib.isValidRemoteId
import com.mygallery.core.tdlib.isValidRemoteUniqueId
import com.mygallery.core.tdlib.isVerifiedRemoteIdRotation
import com.mygallery.core.tdlib.isVerifiedRemoteIdRotationForNativeFile
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import com.mygallery.core.tdlib.isValidTdlibMessageId
import com.mygallery.core.tdlib.parseRequestedCursors
import kotlinx.coroutines.flow.Flow

private fun MediaItemEntity.isProtectedLocalRow(): Boolean =
    isLocalCopy || id.startsWith("local:") || id.startsWith("portable:")

/**
 * Reject ownership collisions when an existing row's persistent identity changes. Ordinary sync
 * may legitimately contain repeated files; unchanged rows are skipped, while a rotation or native/
 * stable-ID refresh must not transfer an identity to another row or worsen ambiguity.
 */
private suspend fun MediaDao.requireNoIdentityCollisions(
    item: MediaItemEntity,
    previous: MediaItemEntity?,
) {
    if (previous == null) return
    val fullRemoteChanged = previous.remoteFileId != item.remoteFileId
    val thumbnailRemoteChanged = previous.thumbnailRemoteFileId != item.thumbnailRemoteFileId
    val fullNativeChanged = previous.tdlibFileId != item.tdlibFileId
    val thumbnailNativeChanged = previous.thumbnailFileId != item.thumbnailFileId
    val fullUniqueChanged = previous.remoteUniqueId != item.remoteUniqueId
    val thumbnailUniqueChanged = previous.thumbnailRemoteUniqueId != item.thumbnailRemoteUniqueId
    val identityChanged = previous.id != item.id || previous.chatId != item.chatId ||
        previous.messageId != item.messageId || fullNativeChanged || thumbnailNativeChanged ||
        fullUniqueChanged || thumbnailUniqueChanged || fullRemoteChanged || thumbnailRemoteChanged
    if (!identityChanged) return
    val remoteAssignmentChanged =
        fullRemoteChanged && item.remoteFileId.isNotEmpty() ||
            thumbnailRemoteChanged && item.thumbnailRemoteFileId.isNotEmpty()
    val nativeIdentityChanged = fullNativeChanged || thumbnailNativeChanged
    val uniqueIdentityChanged = fullUniqueChanged || thumbnailUniqueChanged

    fun requireSingleOwner(description: String, matches: List<MediaItemEntity>) {
        require(matches.all { it.id == item.id }) {
            "The $description identity collides with another gallery row."
        }
    }

    if (remoteAssignmentChanged || uniqueIdentityChanged) {
        require(
            item.remoteFileId.isEmpty() || item.thumbnailRemoteFileId.isEmpty() ||
                item.remoteFileId != item.thumbnailRemoteFileId ||
                item.remoteUniqueId == item.thumbnailRemoteUniqueId,
        ) { "Full and thumbnail remote IDs claim different persistent identities." }
    }
    if (nativeIdentityChanged || uniqueIdentityChanged) {
        require(
            item.tdlibFileId <= 0 || item.thumbnailFileId <= 0 ||
                item.tdlibFileId != item.thumbnailFileId ||
                item.remoteUniqueId == item.thumbnailRemoteUniqueId,
        ) { "Full and thumbnail native IDs claim different persistent identities." }
    }

    if (remoteAssignmentChanged) {
        if (item.remoteFileId.isNotEmpty()) {
            requireSingleOwner(
                "remote file",
                itemsByRemoteFileId(item.remoteFileId) +
                    itemsByThumbnailRemoteFileId(item.remoteFileId),
            )
        }
        if (item.thumbnailRemoteFileId.isNotEmpty()) {
            requireSingleOwner(
                "thumbnail remote file",
                itemsByRemoteFileId(item.thumbnailRemoteFileId) +
                    itemsByThumbnailRemoteFileId(item.thumbnailRemoteFileId),
            )
        }
    }
    if (remoteAssignmentChanged || fullNativeChanged) {
        if (item.tdlibFileId > 0) {
            requireSingleOwner(
                "numeric file",
                itemsByFileId(item.tdlibFileId) + itemsByThumbnailFileId(item.tdlibFileId),
            )
        }
    }
    if (remoteAssignmentChanged || thumbnailNativeChanged) {
        if (item.thumbnailFileId > 0) {
            requireSingleOwner(
                "thumbnail numeric file",
                itemsByFileId(item.thumbnailFileId) + itemsByThumbnailFileId(item.thumbnailFileId),
            )
        }
    }
    if (remoteAssignmentChanged || fullUniqueChanged) {
        if (item.remoteUniqueId.isNotEmpty()) {
            requireSingleOwner(
                "persistent unique",
                itemsByRemoteUniqueId(item.remoteUniqueId) +
                    itemsByThumbnailRemoteUniqueId(item.remoteUniqueId),
            )
        }
    }
    if (remoteAssignmentChanged || thumbnailUniqueChanged) {
        if (item.thumbnailRemoteUniqueId.isNotEmpty()) {
            requireSingleOwner(
                "thumbnail persistent unique",
                itemsByRemoteUniqueId(item.thumbnailRemoteUniqueId) +
                    itemsByThumbnailRemoteUniqueId(item.thumbnailRemoteUniqueId),
            )
        }
    }
}

internal fun MediaItemEntity.requireLocalCopyShape() {
    require(
        isLocalCopy && (id.startsWith("local:") || id.startsWith("portable:")) &&
            !isPersistentTdlibMessageId(messageId),
    ) { "A local copy needs a local ID and a non-channel message identity." }
}

internal fun MediaItemEntity.requirePortableRestoreShape() {
    requireLocalCopyShape()
    require(
        id.startsWith("portable:") && chatId == 0L && messageId < 0L &&
            tdlibFileId == 0 && thumbnailFileId == 0,
    ) { "A portable restore must be a local row without native channel file identities." }
}

private fun MediaItemEntity.requireChannelRowIdentity(previous: MediaItemEntity?) {
    require(!isProtectedLocalRow()) { "A local or portable row cannot be updated by channel reconciliation." }
    require(chatId != 0L && isPersistentTdlibMessageId(messageId)) {
        "A channel write requires a persistent chat and server message identity."
    }
    require(previous == null || previous.id == id && previous.chatId == chatId &&
        previous.messageId == messageId
    ) {
        "The channel message would replace a cached row with a different stable ID."
    }
}

private fun MediaItemEntity.hasPersistentChannelIdentity(): Boolean {
    val thumbnailAbsent = thumbnailFileId == 0 && thumbnailRemoteFileId.isEmpty() &&
        thumbnailRemoteUniqueId.isEmpty()
    return isPersistentRemoteFileIdentity(tdlibFileId, remoteFileId, remoteUniqueId) &&
        (thumbnailAbsent || isPersistentRemoteFileIdentity(
            thumbnailFileId,
            thumbnailRemoteFileId,
            thumbnailRemoteUniqueId,
        ))
}

private fun MediaItemEntity.hasCompleteChannelIdentity(): Boolean {
    val thumbnailAbsent = thumbnailFileId == 0 && thumbnailRemoteFileId.isEmpty() &&
        thumbnailRemoteUniqueId.isEmpty()
    return tdlibFileId > 0 && (thumbnailFileId > 0 || thumbnailAbsent) &&
        hasPersistentChannelIdentity() && isDownloadableRemoteId(remoteFileId) &&
        (thumbnailAbsent || isDownloadableRemoteId(thumbnailRemoteFileId))
}

/**
 * Returns the only remotely verified download identifier for a backup, or null when the evidence
 * is absent, malformed, or ambiguous. Blank remote IDs are not evidence and can be filled by a
 * later verified channel refresh.
 */
internal fun verifiedBackupRemoteId(
    backup: BackupItemEntity,
    candidates: List<MediaItemEntity>,
): String? {
    if (!isValidRemoteUniqueId(backup.remoteUniqueId) ||
        !isPersistentTdlibMessageId(backup.remoteMessageId)
    ) return null
    val matching = candidates.filter { candidate ->
        !candidate.isProtectedLocalRow() && candidate.chatId != 0L &&
            isPersistentTdlibMessageId(candidate.messageId) &&
            candidate.remoteUniqueId == backup.remoteUniqueId &&
            candidate.messageId == backup.remoteMessageId
    }
    // Backup rows have no chat ID. If another matching row is still blank, choosing a different
    // row's remote.id would guess which channel message owns the backup. Require complete evidence
    // from every match; an unrelated row does not participate in this decision.
    if (matching.isEmpty() || matching.any { it.remoteFileId.isEmpty() }) return null
    if (matching.any {
            !isPersistentRemoteFileIdentity(
                it.tdlibFileId,
                it.remoteFileId,
                it.remoteUniqueId,
            ) || !isDownloadableRemoteId(it.remoteFileId)
        }
    ) return null
    return matching.map { it.remoteFileId }.distinct().singleOrNull()
}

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
    @Query("SELECT id, message_id, taken_at, kind, duration FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC, message_id DESC")
    fun observeTimelineMetadata(): Flow<List<TimelineMetadataEntity>>

    /** Cloud state updates independently of the timeline's date grouping. */
    @Query(
        "SELECT id, message_id, taken_at, kind, duration, local_path, download_state, remote_file_id, remote_id, tdlib_file_id, " +
            "thumbnail_path, thumbnail_remote_file_id, thumbnail_remote_id, thumbnail_file_id, thumbnail_download_state " +
            "FROM media_items WHERE is_locked = 0 AND trashed_at = 0 AND (capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4) AS INTEGER))) ORDER BY taken_at DESC, message_id DESC",
    )
    fun observeCloudMetadata(): Flow<List<CloudMetadataEntity>>

    /** Discovery opts into miniature bytes; the regular timeline stream stays lightweight. */
    @Query(
        "SELECT id, message_id, taken_at, kind, duration, local_path, download_state, remote_file_id, remote_id, tdlib_file_id, " +
            "thumbnail_path, thumbnail_remote_file_id, thumbnail_remote_id, thumbnail_file_id, thumbnail_download_state, minithumbnail " +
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
            "local_path LIKE :pattern OR remote_file_id LIKE :pattern OR remote_id LIKE :pattern OR id LIKE :pattern OR " +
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
            "local_path LIKE :pattern OR remote_file_id LIKE :pattern OR remote_id LIKE :pattern OR id LIKE :pattern OR " +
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
    suspend fun insertLocalItemRow(item: MediaItemEntity)

    suspend fun insertLocalItem(item: MediaItemEntity) {
        item.requireLocalCopyShape()
        insertLocalItemRow(item)
    }

    /** Import is transactional; an existing identical deterministic restore is idempotent. */
    @Transaction
    suspend fun importPortableItems(items: List<MediaItemEntity>) {
        require(items.map { it.id }.toSet().size == items.size) {
            "A portable import contains duplicate row IDs."
        }
        require(items.map { it.messageId }.toSet().size == items.size) {
            "A portable import contains duplicate local message IDs."
        }
        items.forEach { item ->
            item.requirePortableRestoreShape()
            val existing = itemById(item.id)
            if (existing == null) {
                insertLocalItem(item)
            } else {
                existing.requirePortableRestoreShape()
                require(existing.isSamePortableRestore(item)) {
                    "A different portable item already uses this ID."
                }
            }
        }
    }

    @Query("SELECT * FROM media_items WHERE chat_id = :chatId")
    suspend fun itemsForChat(chatId: Long): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE chat_id = :chatId AND message_id = :messageId")
    suspend fun findMessages(chatId: Long, messageId: Long): List<MediaItemEntity>

    suspend fun findMessage(chatId: Long, messageId: Long): MediaItemEntity? {
        val matches = findMessages(chatId, messageId)
        require(matches.size <= 1) { "The channel message identity is ambiguous." }
        return matches.singleOrNull()
    }

    suspend fun itemByFileId(fileId: Int): MediaItemEntity? {
        val matches = itemsByFileId(fileId)
        require(matches.size <= 1) { "The numeric file ID is ambiguous." }
        return matches.singleOrNull()
    }

    suspend fun itemByRemoteUniqueId(remoteUniqueId: String): MediaItemEntity? {
        val matches = itemsByRemoteUniqueId(remoteUniqueId)
        require(matches.size <= 1) { "The remote unique ID is ambiguous." }
        return matches.singleOrNull()
    }

    suspend fun itemByRemoteFileId(remoteFileId: String): MediaItemEntity? {
        val matches = itemsByRemoteFileId(remoteFileId)
        require(matches.size <= 1) { "The remote file ID is ambiguous." }
        return matches.singleOrNull()
    }

    suspend fun itemByThumbnailFileId(fileId: Int): MediaItemEntity? {
        val matches = itemsByThumbnailFileId(fileId)
        require(matches.size <= 1) { "The thumbnail numeric file ID is ambiguous." }
        return matches.singleOrNull()
    }

    suspend fun itemByThumbnailRemoteUniqueId(remoteUniqueId: String): MediaItemEntity? {
        val matches = itemsByThumbnailRemoteUniqueId(remoteUniqueId)
        require(matches.size <= 1) { "The thumbnail remote unique ID is ambiguous." }
        return matches.singleOrNull()
    }

    suspend fun itemByThumbnailRemoteFileId(remoteFileId: String): MediaItemEntity? {
        val matches = itemsByThumbnailRemoteFileId(remoteFileId)
        require(matches.size <= 1) { "The thumbnail remote file ID is ambiguous." }
        return matches.singleOrNull()
    }

    /** List forms let identity checks reject ambiguous rows instead of choosing an arbitrary one. */
    @Query("SELECT * FROM media_items WHERE tdlib_file_id = :fileId")
    suspend fun itemsByFileId(fileId: Int): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE remote_file_id = :remoteUniqueId")
    suspend fun itemsByRemoteUniqueId(remoteUniqueId: String): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE remote_id = :remoteFileId")
    suspend fun itemsByRemoteFileId(remoteFileId: String): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE thumbnail_file_id = :fileId")
    suspend fun itemsByThumbnailFileId(fileId: Int): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE thumbnail_remote_file_id = :remoteUniqueId")
    suspend fun itemsByThumbnailRemoteUniqueId(remoteUniqueId: String): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE thumbnail_remote_id = :remoteFileId")
    suspend fun itemsByThumbnailRemoteFileId(remoteFileId: String): List<MediaItemEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMediaItem(item: MediaItemEntity)

    @Update
    suspend fun updateMediaItem(item: MediaItemEntity): Int

    /** Update in place when possible; never use REPLACE on a row with related local data. */
    suspend fun upsertMediaItem(item: MediaItemEntity) {
        require(!item.isProtectedLocalRow()) { "Local copies must use insertLocalItem." }
        require(item.chatId != 0L && isPersistentTdlibMessageId(item.messageId)) {
            "A channel upsert requires a persistent chat and server message identity."
        }
        require(item.hasCompleteChannelIdentity()) {
            "A channel upsert requires complete persistent gallery identities."
        }
        val existing = itemById(item.id)
        if (existing != null) {
            require(
                existing.chatId == item.chatId && existing.messageId == item.messageId &&
                    !existing.isProtectedLocalRow(),
            ) { "A different local item already uses this channel identity." }
            val exactRow = existing.id == item.id && existing.chatId == item.chatId &&
                existing.messageId == item.messageId
            fun verifiedRemoteIdUpdate(
                cachedRemoteId: String,
                cachedUniqueId: String,
                incomingRemoteId: String,
                incomingUniqueId: String,
            ): Boolean {
                // Full channel rows require a nonblank ID below; a blank thumbnail is a valid
                // omitted variant and retains the existing clear-state behavior.
                if (cachedRemoteId == incomingRemoteId || incomingRemoteId.isEmpty()) return true
                if (cachedRemoteId.isEmpty() && incomingRemoteId.isNotEmpty()) {
                    return exactRow && isValidRemoteUniqueId(cachedUniqueId) &&
                        cachedUniqueId == incomingUniqueId && isValidRemoteId(incomingRemoteId)
                }
                return isVerifiedRemoteIdRotation(
                    cachedRemoteId,
                    cachedUniqueId,
                    incomingRemoteId,
                    incomingUniqueId,
                    exactRow,
                )
            }
            require(
                verifiedRemoteIdUpdate(
                    existing.remoteFileId,
                    existing.remoteUniqueId,
                    item.remoteFileId,
                    item.remoteUniqueId,
                ),
            ) { "The full-file remote identity changed without stable row verification." }
            require(
                verifiedRemoteIdUpdate(
                    existing.thumbnailRemoteFileId,
                    existing.thumbnailRemoteUniqueId,
                    item.thumbnailRemoteFileId,
                    item.thumbnailRemoteUniqueId,
                ),
            ) { "The thumbnail remote identity changed without stable row verification." }
            requireNoIdentityCollisions(item, existing)
            require(updateMediaItem(item) == 1) {
                "The channel item could not be updated without replacing it."
            }
            return
        }
        insertMediaItem(item)
        val inserted = itemById(item.id)
        require(
            inserted != null && inserted.chatId == item.chatId && inserted.messageId == item.messageId &&
                !inserted.isProtectedLocalRow(),
        ) { "A different local item already uses this channel identity." }
    }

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

    /** Stable row ID plus both remote identities prevents a reused native ID updating another row. */
    @Query(
        "UPDATE media_items SET local_path = :path, download_state = :state, " +
            "remote_file_id = :remoteUniqueId, remote_id = :remoteFileId, " +
            "tdlib_file_id = CASE WHEN :fileId > 0 THEN :fileId ELSE tdlib_file_id END, " +
            "width = CASE WHEN :width > 0 THEN :width ELSE width END, " +
            "height = CASE WHEN :height > 0 THEN :height ELSE height END " +
            "WHERE id = :itemId AND remote_file_id = :remoteUniqueId " +
            "AND (remote_id = '' OR remote_id = :remoteFileId) " +
            "AND tdlib_file_id IN (0, :fileId) AND :fileId > 0 " +
            "AND NOT (tdlib_file_id = 0 AND remote_id = '' " +
            "AND remote_file_id GLOB '[0-9]*' AND remote_file_id NOT GLOB '*[^0-9]*' " +
            "AND remote_file_id GLOB '*[1-9]*') " +
            "AND ((chat_id = 0 AND message_id = 0) OR " +
            "(chat_id != 0 AND message_id > 0 AND message_id % 1048576 = 0 " +
            "AND message_id <= 2251799813685248)) " +
            "AND is_local_copy = 0 AND id NOT LIKE 'local:%' AND id NOT LIKE 'portable:%' " +
            "AND NOT EXISTS (SELECT 1 FROM media_items " +
            "WHERE id != :itemId AND (tdlib_file_id = :fileId OR thumbnail_file_id = :fileId OR " +
            "remote_file_id = :remoteUniqueId OR thumbnail_remote_file_id = :remoteUniqueId OR " +
            "remote_id = :remoteFileId OR thumbnail_remote_id = :remoteFileId))",
    )
    suspend fun updateDownloadForIdentity(
        itemId: String,
        remoteUniqueId: String,
        remoteFileId: String,
        fileId: Int,
        path: String?,
        state: DownloadState,
        width: Int,
        height: Int,
    ): Int

    @Query("UPDATE media_items SET local_path = NULL, download_state = 'NOT_DOWNLOADED' WHERE local_path = :path")
    suspend fun clearLocalPath(path: String)

    @Query("UPDATE media_items SET thumbnail_path = NULL, thumbnail_download_state = 'NOT_DOWNLOADED' WHERE thumbnail_path = :path")
    suspend fun clearThumbnailPath(path: String)

    @Transaction
    suspend fun clearCachePaths(path: String) {
        clearLocalPath(path)
        clearThumbnailPath(path)
    }

    @Query(
        "UPDATE media_items SET download_state = :state " +
            "WHERE id = :itemId AND remote_file_id = :remoteUniqueId " +
            "AND (remote_id = '' OR remote_id = :remoteFileId) AND tdlib_file_id = :fileId " +
            "AND :fileId > 0 AND ((chat_id = 0 AND message_id = 0) OR " +
            "(chat_id != 0 AND message_id > 0 AND message_id % 1048576 = 0 " +
            "AND message_id <= 2251799813685248)) " +
            "AND is_local_copy = 0 AND id NOT LIKE 'local:%' AND id NOT LIKE 'portable:%'",
    )
    suspend fun markDownloadFailedForIdentity(
        itemId: String,
        remoteUniqueId: String,
        remoteFileId: String,
        fileId: Int,
        state: DownloadState,
    ): Int

    @Query(
        "UPDATE media_items SET thumbnail_path = :path, thumbnail_download_state = :state, " +
            "thumbnail_remote_file_id = :remoteUniqueId, thumbnail_remote_id = :remoteFileId, " +
            "thumbnail_file_id = CASE WHEN :fileId > 0 THEN :fileId ELSE thumbnail_file_id END, " +
            "thumbnail_width = CASE WHEN :width > 0 THEN :width ELSE thumbnail_width END, " +
            "thumbnail_height = CASE WHEN :height > 0 THEN :height ELSE thumbnail_height END " +
            "WHERE id = :itemId AND thumbnail_remote_file_id = :remoteUniqueId " +
            "AND (thumbnail_remote_id = '' OR thumbnail_remote_id = :remoteFileId) " +
            "AND thumbnail_file_id IN (0, :fileId) AND :fileId > 0 " +
            "AND NOT (thumbnail_file_id = 0 AND thumbnail_remote_id = '' " +
            "AND thumbnail_remote_file_id GLOB '[0-9]*' " +
            "AND thumbnail_remote_file_id NOT GLOB '*[^0-9]*' " +
            "AND thumbnail_remote_file_id GLOB '*[1-9]*') " +
            "AND ((chat_id = 0 AND message_id = 0) OR " +
            "(chat_id != 0 AND message_id > 0 AND message_id % 1048576 = 0 " +
            "AND message_id <= 2251799813685248)) " +
            "AND is_local_copy = 0 AND id NOT LIKE 'local:%' AND id NOT LIKE 'portable:%' " +
            "AND NOT EXISTS (SELECT 1 FROM media_items " +
            "WHERE id != :itemId AND (tdlib_file_id = :fileId OR thumbnail_file_id = :fileId OR " +
            "remote_file_id = :remoteUniqueId OR thumbnail_remote_file_id = :remoteUniqueId OR " +
            "remote_id = :remoteFileId OR thumbnail_remote_id = :remoteFileId))",
    )
    suspend fun updateThumbnailDownloadForIdentity(
        itemId: String,
        remoteUniqueId: String,
        remoteFileId: String,
        fileId: Int,
        path: String?,
        state: DownloadState,
        width: Int,
        height: Int,
    ): Int

    @Query(
        "UPDATE media_items SET thumbnail_download_state = :state " +
            "WHERE id = :itemId AND thumbnail_remote_file_id = :remoteUniqueId " +
            "AND (thumbnail_remote_id = '' OR thumbnail_remote_id = :remoteFileId) " +
            "AND thumbnail_file_id = :fileId AND :fileId > 0 " +
            "AND ((chat_id = 0 AND message_id = 0) OR " +
            "(chat_id != 0 AND message_id > 0 AND message_id % 1048576 = 0 " +
            "AND message_id <= 2251799813685248)) " +
            "AND is_local_copy = 0 AND id NOT LIKE 'local:%' AND id NOT LIKE 'portable:%'",
    )
    suspend fun markThumbnailDownloadFailedForIdentity(
        itemId: String,
        remoteUniqueId: String,
        remoteFileId: String,
        fileId: Int,
        state: DownloadState,
    ): Int

    /**
     * Applies both variants of one file update atomically. Any identity mismatch or zero-row
     * update throws, which makes Room roll back the other variant as well.
     */
    @Transaction
    suspend fun applyDownloadForIdentity(
        fullUpdate: MediaDownloadUpdate?,
        thumbnailUpdate: MediaDownloadUpdate?,
        expectedRow: MediaItemEntity? = null,
    ): Boolean {
        val updates = listOfNotNull(fullUpdate, thumbnailUpdate)
        require(updates.isNotEmpty()) { "A file update must contain a gallery variant." }
        val first = updates.first()
        require(updates.all {
            it.itemId == first.itemId && it.remoteUniqueId == first.remoteUniqueId &&
                it.remoteFileId == first.remoteFileId && it.fileId == first.fileId
        }) { "Full and thumbnail updates must describe the same file identity." }
        require(updates.all {
            isPersistentRemoteFileIdentity(it.fileId, it.remoteFileId, it.remoteUniqueId) &&
                isDownloadableRemoteId(it.remoteFileId)
        }) { "A gallery download update requires a complete, downloadable remote identity." }
        var current = itemById(first.itemId) ?: error("The gallery row is missing.")
        require(
            current.chatId == 0L && current.messageId == 0L ||
                current.chatId != 0L && isPersistentTdlibMessageId(current.messageId),
        ) { "A partial channel identity cannot be updated by a file response." }
        require(!current.isProtectedLocalRow()) {
            "A protected local row cannot be updated by a file response."
        }

        // The expected row is captured before TDLib I/O. A changed nonblank remote.id is
        // reconciled only for the exact row/chat/message snapshot or for the same native file ID
        // and stable unique_id. The subsequent strict SQL predicates remain unchanged.
        val exactExpectedRow = expectedRow != null &&
            current.id == expectedRow.id && current.chatId == expectedRow.chatId &&
            current.messageId == expectedRow.messageId &&
            current.tdlibFileId == expectedRow.tdlibFileId &&
            current.remoteUniqueId == expectedRow.remoteUniqueId &&
            current.remoteFileId == expectedRow.remoteFileId &&
            current.thumbnailFileId == expectedRow.thumbnailFileId &&
            current.thumbnailRemoteUniqueId == expectedRow.thumbnailRemoteUniqueId &&
            current.thumbnailRemoteFileId == expectedRow.thumbnailRemoteFileId &&
            current.chatId != 0L && isPersistentTdlibMessageId(current.messageId)
        fun rotationVerified(
            cachedRemoteFileId: String,
            cachedRemoteUniqueId: String,
            cachedNativeFileId: Int,
            update: MediaDownloadUpdate,
        ): Boolean {
            val nativeRotationVerified = isVerifiedRemoteIdRotationForNativeFile(
                requestedNativeFileId = cachedNativeFileId,
                downloadedNativeFileId = update.fileId,
                cachedRemoteFileId = cachedRemoteFileId,
                cachedRemoteUniqueId = cachedRemoteUniqueId,
                observedRemoteFileId = update.remoteFileId,
                observedRemoteUniqueId = update.remoteUniqueId,
            )
            return nativeRotationVerified || isVerifiedRemoteIdRotation(
                cachedRemoteFileId,
                cachedRemoteUniqueId,
                update.remoteFileId,
                update.remoteUniqueId,
                exactExpectedRow,
            )
        }
        // Blank cached IDs retain the existing backfill predicates below. Only a known nonblank
        // ID takes the verified rotation branch.
        val fullRemoteIdUpdate = fullUpdate?.takeIf {
            current.remoteFileId.isNotEmpty() && current.remoteFileId != it.remoteFileId
        }
        val thumbnailRemoteIdUpdate = thumbnailUpdate?.takeIf {
            current.thumbnailRemoteFileId.isNotEmpty() &&
                current.thumbnailRemoteFileId != it.remoteFileId
        }
        if (fullRemoteIdUpdate != null || thumbnailRemoteIdUpdate != null) {
            fullRemoteIdUpdate?.let { update ->
                require(
                    rotationVerified(
                        current.remoteFileId,
                        current.remoteUniqueId,
                        current.tdlibFileId,
                        update,
                    ),
                ) {
                    "The full-file remote identity changed without stable identity verification."
                }
            }
            thumbnailRemoteIdUpdate?.let { update ->
                require(
                    rotationVerified(
                        current.thumbnailRemoteFileId,
                        current.thumbnailRemoteUniqueId,
                        current.thumbnailFileId,
                        update,
                    ),
                ) {
                    "The thumbnail remote identity changed without stable identity verification."
                }
            }
            val reconciled = current.copy(
                tdlibFileId = if (fullRemoteIdUpdate != null) {
                    fullRemoteIdUpdate.fileId
                } else {
                    current.tdlibFileId
                },
                remoteFileId = if (fullRemoteIdUpdate != null) {
                    fullRemoteIdUpdate.remoteFileId
                } else {
                    current.remoteFileId
                },
                thumbnailFileId = if (thumbnailRemoteIdUpdate != null) {
                    thumbnailRemoteIdUpdate.fileId
                } else {
                    current.thumbnailFileId
                },
                thumbnailRemoteFileId = if (thumbnailRemoteIdUpdate != null) {
                    thumbnailRemoteIdUpdate.remoteFileId
                } else {
                    current.thumbnailRemoteFileId
                },
            )
            requireNoIdentityCollisions(reconciled, current)
            require(updateMediaItem(reconciled) == 1) {
                "The verified gallery identity could not be reconciled."
            }
            current = reconciled
        }
        fullUpdate?.let { update ->
            require(
                current.remoteUniqueId == update.remoteUniqueId &&
                    (current.remoteFileId.isEmpty() || current.remoteFileId == update.remoteFileId) &&
                    (current.tdlibFileId == 0 || current.tdlibFileId == update.fileId) &&
                    !(current.remoteFileId.isEmpty() &&
                        isLegacyNumericRemoteUniqueIdentity(current.tdlibFileId, current.remoteUniqueId)) &&
                    isValidRemoteUniqueId(current.remoteUniqueId) &&
                    (current.remoteFileId.isEmpty() || isValidRemoteId(current.remoteFileId)),
            ) { "The cached full-file identity is not resolvable or has changed." }
        }
        thumbnailUpdate?.let { update ->
            require(
                current.thumbnailRemoteUniqueId == update.remoteUniqueId &&
                    (current.thumbnailRemoteFileId.isEmpty() ||
                        current.thumbnailRemoteFileId == update.remoteFileId) &&
                    (current.thumbnailFileId == 0 || current.thumbnailFileId == update.fileId) &&
                    !(current.thumbnailRemoteFileId.isEmpty() &&
                        isLegacyNumericRemoteUniqueIdentity(
                            current.thumbnailFileId,
                            current.thumbnailRemoteUniqueId,
                        )) &&
                    isValidRemoteUniqueId(current.thumbnailRemoteUniqueId) &&
                    (current.thumbnailRemoteFileId.isEmpty() ||
                        isValidRemoteId(current.thumbnailRemoteFileId)),
            ) { "The cached thumbnail identity is not resolvable or has changed." }
        }

        var applied = false
        fullUpdate?.let { update ->
            check(
                updateDownloadForIdentity(
                    itemId = update.itemId,
                    remoteUniqueId = update.remoteUniqueId,
                    remoteFileId = update.remoteFileId,
                    fileId = update.fileId,
                    path = update.path,
                    state = update.state,
                    width = update.width,
                    height = update.height,
                ) == 1,
            ) { "The full file identity changed before it could be applied." }
            applied = true
        }
        thumbnailUpdate?.let { update ->
            check(
                updateThumbnailDownloadForIdentity(
                    itemId = update.itemId,
                    remoteUniqueId = update.remoteUniqueId,
                    remoteFileId = update.remoteFileId,
                    fileId = update.fileId,
                    path = update.path,
                    state = update.state,
                    width = update.width,
                    height = update.height,
                ) == 1,
            ) { "The thumbnail identity changed before it could be applied." }
            applied = true
        }
        return applied
    }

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

    @Query(
        "SELECT * FROM backup_items WHERE remote_id = '' AND remote_file_id != '' " +
            "AND remote_message_id > 0",
    )
    suspend fun backupsAwaitingRemoteIdBackfill(): List<BackupItemEntity>

    @Query(
        "SELECT * FROM media_items WHERE remote_file_id = :remoteUniqueId " +
            "AND message_id = :remoteMessageId AND chat_id != 0 " +
            "AND message_id > 0 AND message_id % 1048576 = 0 AND message_id <= 2251799813685248 " +
            "AND is_local_copy = 0 AND id NOT LIKE 'local:%' AND id NOT LIKE 'portable:%'",
    )
    suspend fun syncedRowsForBackupBackfill(
        remoteUniqueId: String,
        remoteMessageId: Long,
    ): List<MediaItemEntity>

    @Query(
        "UPDATE backup_items SET remote_id = :remoteFileId WHERE id = :backupId " +
            "AND remote_id = '' AND remote_file_id = :remoteUniqueId " +
            "AND remote_message_id = :remoteMessageId",
    )
    suspend fun backfillBackupRemoteId(
        backupId: String,
        remoteUniqueId: String,
        remoteMessageId: Long,
        remoteFileId: String,
    ): Int

    /**
     * Fills only a verified remote.id from a synced channel row. The backup stores no chat ID,
     * so both the stable unique ID and persistent message ID must agree, and all matches must
     * agree on one distinct nonblank remote.id. Local/portable rows never participate in the
     * backfill. Validation stays in Kotlin: SQLite's text comparison must not accidentally
     * accept surrounding whitespace or another malformed opaque identifier.
     */
    @Transaction
    suspend fun backfillBackupRemoteIds(): Int {
        var updated = 0
        for (backup in backupsAwaitingRemoteIdBackfill()) {
            val remoteFileId = verifiedBackupRemoteId(
                backup,
                syncedRowsForBackupBackfill(backup.remoteUniqueId, backup.remoteMessageId),
            ) ?: continue
            updated += backfillBackupRemoteId(
                backupId = backup.id,
                remoteUniqueId = backup.remoteUniqueId,
                remoteMessageId = backup.remoteMessageId,
                remoteFileId = remoteFileId,
            )
        }
        return updated
    }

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

    @Query("SELECT * FROM channel_reconciliation_pass WHERE chat_id = :chatId")
    suspend fun reconciliationPass(chatId: Long): ChannelReconciliationPassEntity?

    /** Invalidate a pass before a live write can make its observation snapshot stale. */
    @Query(
        "UPDATE channel_reconciliation_pass SET status = 'DIRTY', " +
            "error = 'Channel changed during reconciliation', updated_at = :updatedAt " +
            "WHERE chat_id = :chatId AND status IN ('RUNNING', 'ERROR')",
    )
    suspend fun markReconciliationDirty(chatId: Long, updatedAt: Long): Int

    @Query("SELECT * FROM channel_reconciliation_cursor WHERE chat_id = :chatId")
    suspend fun reconciliationCursors(chatId: Long): List<ChannelReconciliationCursorEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceReconciliationPass(state: ChannelReconciliationPassEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceReconciliationCursor(state: ChannelReconciliationCursorEntity)

    /** Resume only the exact saved state; a concurrent dirty invalidation wins. */
    @Transaction
    suspend fun resumeReconciliation(
        chatId: Long,
        passId: String,
        expectedStatus: String,
        expectedUpdatedAt: Long,
    ): ChannelReconciliationPassEntity {
        require(chatId != 0L)
        val current = reconciliationPass(chatId) ?: error("Reconciliation pass is missing.")
        require(
            current.passId == passId && current.updatedAt == expectedUpdatedAt &&
                current.status == expectedStatus && current.status in setOf("RUNNING", "ERROR"),
        ) { "The reconciliation pass changed before it could be resumed." }
        val resumed = current.copy(
            status = "RUNNING",
            error = "",
            updatedAt = System.currentTimeMillis(),
        )
        replaceReconciliationPass(resumed)
        return resumed
    }

    /** Persist an attempted cursor before network I/O so an interrupted page cannot be skipped. */
    @Transaction
    suspend fun recordReconciliationRequest(
        chatId: Long,
        passId: String,
        filter: String,
        expectedNextFromMessageId: Long,
        expectedRequestedCursors: String,
        requestedCursors: String,
    ) {
        require(chatId != 0L && isValidTdlibMessageId(expectedNextFromMessageId))
        parseRequestedCursors(expectedRequestedCursors)
        parseRequestedCursors(requestedCursors)
        val pass = reconciliationPass(chatId) ?: error("Reconciliation pass is missing.")
        require(pass.passId == passId && pass.status == "RUNNING")
        val cursor = reconciliationCursors(chatId).firstOrNull { it.filter == filter }
            ?: error("Reconciliation cursor is missing.")
        require(cursor.passId == passId && !cursor.complete)
        require(
            cursor.nextFromMessageId == expectedNextFromMessageId &&
                cursor.requestedCursors == expectedRequestedCursors,
        ) { "Reconciliation cursor changed before the request was recorded." }
        replaceReconciliationCursor(
            cursor.copy(
                requestedCursors = requestedCursors,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertReconciledMessage(message: ChannelReconciledMessageEntity)

    @Query("UPDATE channel_reconciled_messages SET is_media = 1 WHERE pass_id = :passId AND chat_id = :chatId AND message_id = :messageId")
    suspend fun markReconciledMessageMedia(passId: String, chatId: Long, messageId: Long)

    @Query("DELETE FROM channel_reconciled_messages WHERE pass_id = :passId")
    suspend fun deleteReconciledMessages(passId: String)

    @Query("DELETE FROM channel_reconciliation_cursor WHERE chat_id = :chatId")
    suspend fun deleteReconciliationCursors(chatId: Long)

    @Query("DELETE FROM channel_reconciliation_pass")
    suspend fun clearReconciliationPasses()

    @Query("DELETE FROM channel_reconciliation_cursor")
    suspend fun clearAllReconciliationCursors()

    @Query("DELETE FROM channel_reconciled_messages")
    suspend fun clearAllReconciledMessages()

    /** Starts a fresh snapshot only when no unfinished pass exists. */
    @Transaction
    suspend fun startReconciliation(chatId: Long, passId: String, filters: List<String>) {
        require(chatId != 0L && passId.isNotBlank())
        require(
            filters.isNotEmpty() && filters.size == filters.toSet().size &&
                filters.all { it.isNotBlank() },
        )
        reconciliationPass(chatId)?.let { deleteReconciledMessages(it.passId) }
        deleteReconciliationCursors(chatId)
        replaceReconciliationPass(
            ChannelReconciliationPassEntity(
                chatId = chatId,
                passId = passId,
                status = "RUNNING",
                updatedAt = System.currentTimeMillis(),
            ),
        )
        filters.forEach { filter ->
            replaceReconciliationCursor(
                ChannelReconciliationCursorEntity(
                    chatId = chatId,
                    filter = filter,
                    passId = passId,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    /** Indexes one page, its observed IDs, and its cursor in one transaction. */
    @Transaction
    suspend fun saveReconciliationPage(
        chatId: Long,
        passId: String,
        filter: String,
        requestedFromMessageId: Long,
        items: List<MediaItemEntity>,
        seenMessages: List<ChannelReconciledMessageEntity>,
        nextCursor: Long,
        complete: Boolean,
        requestedCursors: String,
    ) {
        require(chatId != 0L && isValidTdlibMessageId(requestedFromMessageId))
        require(nextCursor == 0L || isPersistentTdlibMessageId(nextCursor))
        parseRequestedCursors(requestedCursors)
        val pass = reconciliationPass(chatId) ?: error("Reconciliation pass is missing.")
        require(pass.passId == passId && pass.status == "RUNNING")
        require(seenMessages.all { it.passId == passId && it.chatId == chatId })
        require(seenMessages.all { isPersistentTdlibMessageId(it.messageId) })
        require(seenMessages.size == seenMessages.map { it.messageId }.toSet().size)
        require(items.all { it.hasCompleteChannelIdentity() })
        require(items.map { it.messageId }.toSet().size == items.size) {
            "A reconciliation page contains duplicate message IDs."
        }
        require((nextCursor == 0L) == complete)
        val observedMediaIds = seenMessages.filter { it.isMedia }.map { it.messageId }.toSet()
        require(items.all { it.chatId == chatId && it.messageId in observedMediaIds })
        val cursor = reconciliationCursors(chatId).firstOrNull { it.filter == filter }
            ?: error("Reconciliation cursor is missing.")
        parseRequestedCursors(cursor.requestedCursors)
        require(cursor.passId == passId && cursor.nextFromMessageId == requestedFromMessageId)
        require(cursor.requestedCursors == requestedCursors) {
            "Reconciliation cursor changed while the page was being committed."
        }
        val previous = itemsForChat(chatId).associateBy { it.messageId }
        items.mapNotNull {
            val prior = previous[it.messageId]
            if (prior?.isProtectedLocalRow() == true) return@mapNotNull null
            it.requireChannelRowIdentity(prior)
            it.withPreservedDownload(prior, clearFailedDownloadStates = true)
        }.forEach { upsertMediaItem(it) }
        seenMessages.forEach { seen ->
            insertReconciledMessage(seen)
            // If concurrent edits produce both observations, retain media evidence and let a
            // later complete pass make the final decision; never delete on ambiguous evidence.
            if (seen.isMedia) markReconciledMessageMedia(passId, chatId, seen.messageId)
        }
        replaceReconciliationCursor(
            cursor.copy(
                nextFromMessageId = nextCursor,
                complete = complete,
                requestedCursors = requestedCursors,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * Deletes only database rows after both filters have completed without an error. Local trash,
     * lock, favorite, and active-capsule decisions are retained until an explicit user action;
     * local edited copies are never channel reconciliation candidates.
     */
    @Transaction
    suspend fun finalizeReconciliation(
        chatId: Long,
        passId: String,
        filters: List<String>,
        confirmedRemovalMessageIds: List<Long>,
        expectedPassUpdatedAt: Long,
    ) {
        require(chatId != 0L)
        require(filters.isNotEmpty() && filters.size == filters.toSet().size)
        require(
            confirmedRemovalMessageIds.size == confirmedRemovalMessageIds.toSet().size &&
                confirmedRemovalMessageIds.all(::isPersistentTdlibMessageId),
        )
        val pass = reconciliationPass(chatId) ?: error("Reconciliation pass is missing.")
        require(
            pass.passId == passId && pass.status == "RUNNING" && pass.error.isEmpty() &&
                pass.updatedAt == expectedPassUpdatedAt,
        )
        val cursors = reconciliationCursors(chatId)
        require(cursors.size == filters.size && cursors.all {
            it.passId == passId && it.complete && it.nextFromMessageId == 0L && it.filter in filters
        })
        require(cursors.map { it.filter }.toSet() == filters.toSet())
        cursors.forEach { parseRequestedCursors(it.requestedCursors) }
        // The controller verifies every candidate with getMessage before finalization. Restrict
        // deletion to that explicit set so a row inserted or changed after the candidate query is
        // retained for a later pass rather than removed by an stale allowlist.
        confirmedRemovalMessageIds.chunked(500).forEach { messageIds ->
            deleteMissingChannelMedia(chatId, passId, messageIds)
        }
        replaceReconciliationPass(
            pass.copy(status = "COMPLETE", error = "", updatedAt = System.currentTimeMillis()),
        )
        deleteReconciledMessages(passId)
        deleteReconciliationCursors(chatId)
    }

    /** Rows which would be removed if their current remote state is confirmed missing/non-media. */
    @Query(
        "SELECT * FROM media_items WHERE chat_id = :chatId AND is_local_copy = 0 " +
            "AND message_id > 0 AND message_id % 1048576 = 0 " +
            "AND message_id <= 2251799813685248 " +
            "AND id NOT LIKE 'local:%' AND id NOT LIKE 'portable:%' " +
            "AND trashed_at = 0 AND is_locked = 0 AND is_favorite = 0 " +
            "AND capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + " +
            "CAST(substr(strftime('%f', 'now'), 4) AS INTEGER)) " +
            "AND message_id NOT IN (SELECT message_id FROM channel_reconciled_messages " +
            "WHERE pass_id = :passId AND chat_id = :chatId AND is_media = 1)",
    )
    suspend fun reconciliationDeletionCandidates(chatId: Long, passId: String): List<MediaItemEntity>

    /** Adds a fresh getMessage observation without changing the pass's paging cursors. */
    @Transaction
    suspend fun recordReconciliationObservation(
        chatId: Long,
        passId: String,
        messageId: Long,
        item: MediaItemEntity?,
        isMedia: Boolean,
    ) {
        require(chatId != 0L)
        val pass = reconciliationPass(chatId) ?: error("Reconciliation pass is missing.")
        require(pass.passId == passId && pass.status == "RUNNING")
        require(isPersistentTdlibMessageId(messageId) && (item == null || isMedia))
        require(
            item == null || item.chatId == chatId && item.messageId == messageId,
        ) { "The observed message identity does not match its row." }
        require(item == null || item.hasCompleteChannelIdentity()) {
            "An observed gallery row requires complete persistent identities."
        }
        insertReconciledMessage(
            ChannelReconciledMessageEntity(
                passId = passId,
                chatId = chatId,
                messageId = messageId,
                isMedia = isMedia,
            ),
        )
        if (isMedia) markReconciledMessageMedia(passId, chatId, messageId)
        if (item != null) {
            val previous = findMessage(chatId, messageId)
            if (previous?.isProtectedLocalRow() != true) {
                item.requireChannelRowIdentity(previous)
                upsertMediaItem(
                    item.withPreservedDownload(
                        previous,
                        clearFailedDownloadStates = true,
                    ),
                )
            }
        }
    }

    @Query(
        "DELETE FROM media_items WHERE chat_id = :chatId AND is_local_copy = 0 " +
            "AND message_id > 0 AND message_id % 1048576 = 0 " +
            "AND message_id <= 2251799813685248 " +
            "AND id NOT LIKE 'local:%' AND id NOT LIKE 'portable:%' " +
            "AND trashed_at = 0 AND is_locked = 0 AND is_favorite = 0 " +
            "AND message_id IN (:messageIds) " +
            "AND capsule_until <= (CAST(strftime('%s', 'now') AS INTEGER) * 1000 + " +
            "CAST(substr(strftime('%f', 'now'), 4) AS INTEGER)) " +
            "AND message_id NOT IN (SELECT message_id FROM channel_reconciled_messages " +
            "WHERE pass_id = :passId AND chat_id = :chatId AND is_media = 1) " +
            "AND EXISTS (SELECT 1 FROM channel_reconciled_messages verified " +
            "WHERE verified.pass_id = :passId AND verified.chat_id = :chatId " +
            "AND verified.message_id = media_items.message_id AND verified.is_media = 0)",
    )
    suspend fun deleteMissingChannelMedia(chatId: Long, passId: String, messageIds: List<Long>)

    /** Refreshes native IDs while preserving independent local files and user state. */
    @Transaction
    suspend fun refreshMessage(
        chatId: Long,
        messageId: Long,
        item: MediaItemEntity,
        preserveMissingIdentity: Boolean = true,
        expectedRowMissing: Boolean = false,
        expectedRowItemId: String? = null,
        expectedRowFullFileId: Int? = null,
        expectedRowFullRemoteUniqueId: String? = null,
        expectedRowThumbnailFileId: Int? = null,
        expectedRowThumbnailRemoteUniqueId: String? = null,
        expectedRowFullRemoteFileId: String? = null,
        expectedRowThumbnailRemoteFileId: String? = null,
        expectedRowSnapshot: MediaItemEntity? = null,
    ): MediaItemEntity {
        require(chatId != 0L && isPersistentTdlibMessageId(messageId))
        require(item.chatId == chatId && item.messageId == messageId) {
            "The refreshed message identity does not match its row."
        }
        require(item.hasCompleteChannelIdentity()) {
            "A channel refresh requires complete persistent gallery identities."
        }
        val previous = findMessage(chatId, messageId)
        if (previous?.isProtectedLocalRow() == true) {
            throw IllegalStateException("A local or portable row cannot be refreshed by channel reconciliation.")
        }
        // The caller captured this identity before getMessage. Recheck it in the same transaction
        // so a concurrent refresh cannot be overwritten by a stale response. A partial snapshot
        // is invalid: nullable zero/blank values are real identities, not optional guards.
        require(
            previous.matchesExpectedRowSnapshot(
                expectedRowMissing = expectedRowMissing,
                expectedRowItemId = expectedRowItemId,
                expectedRowFullFileId = expectedRowFullFileId,
                expectedRowFullRemoteUniqueId = expectedRowFullRemoteUniqueId,
                expectedRowThumbnailFileId = expectedRowThumbnailFileId,
                expectedRowThumbnailRemoteUniqueId = expectedRowThumbnailRemoteUniqueId,
                expectedRowFullRemoteFileId = expectedRowFullRemoteFileId,
                expectedRowThumbnailRemoteFileId = expectedRowThumbnailRemoteFileId,
                expectedRowSnapshot = expectedRowSnapshot,
            ),
        ) { "The cached row changed before its download refresh could be applied." }
        item.requireChannelRowIdentity(previous)
        val pass = reconciliationPass(chatId)
        when {
            previous == null || pass?.status == "ERROR" -> {
                // A new row was not necessarily present in the active observation snapshot.
                // Error-state refreshes also cannot be trusted as part of the saved snapshot.
                markReconciliationDirty(chatId, System.currentTimeMillis())
            }
            pass?.status == "RUNNING" -> {
                // A pre-download refresh can change the remote identity of an existing row. Keep
                // that row as observed media so finalization cannot delete it using stale evidence.
                insertReconciledMessage(
                    ChannelReconciledMessageEntity(
                        passId = pass.passId,
                        chatId = chatId,
                        messageId = messageId,
                        isMedia = true,
                    ),
                )
                markReconciledMessageMedia(pass.passId, chatId, messageId)
            }
        }
        val merged = item.withPreservedDownload(
            previous,
            clearFailedDownloadStates = true,
            preserveMissingIdentity = preserveMissingIdentity,
        )
        upsertMediaItem(merged)
        return merged
    }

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
        require(chatId != 0L && filter.isNotBlank())
        require(nextCursor == null || isPersistentTdlibMessageId(nextCursor))
        require(items.all {
            it.chatId == chatId && isPersistentTdlibMessageId(it.messageId) &&
                it.hasCompleteChannelIdentity()
        }) { "A batch gallery update requires complete persistent identities." }
        require(items.map { it.messageId }.toSet().size == items.size) {
            "A batch gallery update contains duplicate message IDs."
        }
        markReconciliationDirty(chatId, System.currentTimeMillis())
        val previous = itemsForChat(chatId).associateBy { it.messageId }
        items.mapNotNull {
            val prior = previous[it.messageId]
            if (prior?.isProtectedLocalRow() == true) return@mapNotNull null
            it.requireChannelRowIdentity(prior)
            it.withPreservedDownload(prior)
        }.forEach { upsertMediaItem(it) }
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
    suspend fun saveLiveMessage(chatId: Long, messageId: Long, item: MediaItemEntity?): Boolean {
        require(chatId != 0L && isPersistentTdlibMessageId(messageId))
        require(item == null || item.chatId == chatId && item.messageId == messageId) {
            "The live message identity does not match its row."
        }
        val invalidatedPass = markReconciliationDirty(chatId, System.currentTimeMillis()) > 0
        // A non-media edit or delete update is not permission to remove a row. The next complete
        // reconciliation pass owns that cleanup and protects local-only edited copies.
        if (item == null) return invalidatedPass
        require(item.hasCompleteChannelIdentity()) {
            "A live gallery update requires complete persistent identities."
        }
        val previous = findMessage(chatId, messageId)
        if (previous?.isProtectedLocalRow() == true) return invalidatedPass
        item.requireChannelRowIdentity(previous)
        upsertMediaItem(
            item.withPreservedDownload(
                previous,
                clearFailedDownloadStates = true,
            ),
        )
        return invalidatedPass
    }

    @Transaction
    suspend fun clearCache() {
        clearMedia()
        clearSyncStates()
        clearReconciliationPasses()
        clearAllReconciliationCursors()
        clearAllReconciledMessages()
        clearBackups()
        clearSearchHistory()
    }
}
