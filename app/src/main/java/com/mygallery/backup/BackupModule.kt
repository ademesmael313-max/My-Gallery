package com.mygallery.backup

import com.mygallery.core.backup.BackupController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
interface BackupModule {
    @Binds
    @Singleton
    fun bindBackupController(implementation: BackupManager): BackupController
}
