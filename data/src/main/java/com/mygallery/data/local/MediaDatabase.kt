package com.mygallery.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        MediaItemEntity::class,
        ChannelSyncStateEntity::class,
        ChannelReconciliationPassEntity::class,
        ChannelReconciliationCursorEntity::class,
        ChannelReconciledMessageEntity::class,
        LegacyMediaItemDuplicateEntity::class,
        BackupItemEntity::class,
        SearchHistoryEntity::class,
        PersonEntity::class,
        FaceEntity::class,
        FaceCorrectionEntity::class,
        FaceIndexStateEntity::class,
    ],
    version = 12,
    exportSchema = true,
)
@TypeConverters(MediaTypeConverters::class)
abstract class MediaDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
    abstract fun peopleDao(): PeopleDao
}
