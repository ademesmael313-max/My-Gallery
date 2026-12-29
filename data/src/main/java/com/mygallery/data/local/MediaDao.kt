package com.mygallery.data.local

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mygallery.core.domain.DownloadState
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {
    @Query("SELECT * FROM media_items ORDER BY taken_at DESC, message_id DESC")
    fun observePagedItems(): PagingSource<Int, MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id")
    fun observeItem(id: String): Flow<MediaItemEntity?>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(items: List<MediaItemEntity>)

    @Query("SELECT COUNT(*) FROM media_items")
    suspend fun count(): Int

    @Query(
        "UPDATE media_items SET local_path = :path, download_state = :state WHERE id = :id",
    )
    suspend fun updateDownload(
        id: String,
        path: String?,
        state: DownloadState,
    )
}
