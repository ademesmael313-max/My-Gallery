package com.mygallery.backup

import com.mygallery.core.people.FaceIndexingController
import com.mygallery.core.people.FaceModelController
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
interface FaceModule {
    @Binds
    @Singleton
    fun bindFaceIndexingController(implementation: FaceIndexingManager): FaceIndexingController

    @Binds
    @Singleton
    fun bindFaceModelController(implementation: FaceModelStore): FaceModelController
}
