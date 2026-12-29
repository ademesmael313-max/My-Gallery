package com.mygallery.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object GalleryRoute

@Serializable
data class DetailRoute(
    val mediaId: String,
)
