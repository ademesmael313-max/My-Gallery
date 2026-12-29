package com.mygallery.feature.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object GalleryRoute

@Serializable
data object PhotosRoute

@Serializable
data object SearchRoute

@Serializable
data object PeopleRoute

@Serializable
data object AlbumsRoute

@Serializable
data object LibraryRoute

@Serializable
data object DiscoverRoute

@Serializable
data class MonthRoute(val yearMonth: String)

@Serializable
data object AmbientRoute

@Serializable
data object LoginRoute
