package com.mygallery.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.toMediaItem
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.TimelineMetadata
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import javax.inject.Inject
import javax.inject.Singleton

interface GalleryRepository {
    fun observeMediaItems(): Flow<PagingData<MediaItem>>

    fun observeTimelineMetadata(): Flow<List<TimelineMetadata>> =
        kotlinx.coroutines.flow.emptyFlow()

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
        dao.observeTimelineMetadata().map { entities ->
            entities.map { TimelineMetadata(it.id, it.messageId, it.takenAt) }
        }.distinctUntilChanged()

    override fun observeMediaItem(id: String): Flow<MediaItem?> =
        dao.observeItem(id).map { entity -> entity?.toMediaItem() }
}
