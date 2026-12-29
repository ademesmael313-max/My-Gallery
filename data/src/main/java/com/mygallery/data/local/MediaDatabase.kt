package com.mygallery.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        MediaItemEntity::class,
        ChannelSyncStateEntity::class,
        BackupItemEntity::class,
        SearchHistoryEntity::class,
        PersonEntity::class,
        FaceEntity::class,
        FaceCorrectionEntity::class,
        FaceIndexStateEntity::class,
    ],
    version = 7,
    exportSchema = true,
)
@TypeConverters(MediaTypeConverters::class)
abstract class MediaDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
    abstract fun peopleDao(): PeopleDao
}
