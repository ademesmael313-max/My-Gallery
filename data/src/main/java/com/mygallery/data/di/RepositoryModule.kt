package com.mygallery.data.di

import com.mygallery.data.repository.GalleryRepository
import com.mygallery.data.repository.PeopleRepository
import com.mygallery.data.repository.RoomGalleryRepository
import com.mygallery.data.repository.RoomPeopleRepository
import com.mygallery.data.network.AndroidNetworkMonitor
import com.mygallery.core.network.NetworkMonitor
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
interface RepositoryModule {
    @Binds
    @Singleton
    fun bindGalleryRepository(implementation: RoomGalleryRepository): GalleryRepository

    @Binds
    @Singleton
    fun bindPeopleRepository(implementation: RoomPeopleRepository): PeopleRepository

    @Binds
    @Singleton
    fun bindNetworkMonitor(implementation: AndroidNetworkMonitor): NetworkMonitor
}
