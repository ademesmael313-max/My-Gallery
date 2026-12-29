package com.mygallery.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [MediaItemEntity::class, ChannelSyncStateEntity::class],
    version = 3,
    exportSchema = true,
)
@TypeConverters(MediaTypeConverters::class)
abstract class MediaDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
}
