package com.mygallery.tdlib

import com.mygallery.core.tdlib.TdlibController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
interface TdlibModule {
    @Binds
    @Singleton
    fun bindTdlibController(implementation: AndroidTdlibController): TdlibController
}
