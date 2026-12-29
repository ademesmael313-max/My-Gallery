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
    @Query("SELECT * FROM media_items ORDER BY taken_at DESC, message_id DESC")
    fun observePagedItems(): PagingSource<Int, MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id")
    fun observeItem(id: String): Flow<MediaItemEntity?>

    /** Lightweight dates and stable IDs let the timeline address unloaded Paging placeholders. */
    @Query("SELECT id, message_id, taken_at FROM media_items ORDER BY taken_at DESC, message_id DESC")
    fun observeTimelineMetadata(): Flow<List<TimelineMetadataEntity>>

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

    @Query("SELECT * FROM channel_sync_state WHERE filter = :filter")
    suspend fun syncState(filter: String): ChannelSyncStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceSyncState(state: ChannelSyncStateEntity)

    @Query("DELETE FROM channel_sync_state")
    suspend fun clearSyncStates()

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
    }
}
