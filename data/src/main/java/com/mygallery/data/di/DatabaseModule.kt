package com.mygallery.data.di

import android.content.Context
import androidx.room.Room
import com.mygallery.data.local.MIGRATION_1_2
import com.mygallery.data.local.MIGRATION_2_3
import com.mygallery.data.local.MIGRATION_3_4
import com.mygallery.data.local.MIGRATION_4_5
import com.mygallery.data.local.MIGRATION_5_6
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.MediaDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): MediaDatabase =
        Room.databaseBuilder(context, MediaDatabase::class.java, "gallery.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
            .build()

    @Provides
    fun provideMediaDao(database: MediaDatabase): MediaDao = database.mediaDao()
}
