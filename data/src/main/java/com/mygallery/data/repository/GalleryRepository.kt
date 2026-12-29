package com.mygallery.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.toMediaItem
import com.mygallery.core.domain.MediaItem
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

interface GalleryRepository {
    fun observeMediaItems(): Flow<PagingData<MediaItem>>

    fun observeMediaItem(id: String): Flow<MediaItem?>
}

@Singleton
class RoomGalleryRepository @Inject constructor(
    private val dao: MediaDao,
) : GalleryRepository {
    override fun observeMediaItems(): Flow<PagingData<MediaItem>> =
        Pager(
            config = PagingConfig(
                pageSize = 80,
                initialLoadSize = 160,
                prefetchDistance = 40,
                enablePlaceholders = false,
            ),
            pagingSourceFactory = dao::observePagedItems,
        ).flow.map { pagingData ->
            pagingData.map { entity -> entity.toMediaItem() }
        }

    override fun observeMediaItem(id: String): Flow<MediaItem?> =
        dao.observeItem(id).map { entity -> entity?.toMediaItem() }
}
