package com.mygallery.feature.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.vector.ImageVector
import com.mygallery.feature.R

enum class GalleryTab(
    val labelRes: Int,
    val icon: ImageVector,
) {
    PHOTOS(R.string.tab_photos, Icons.Filled.PhotoLibrary),
    SEARCH(R.string.tab_search, Icons.Filled.Search),
    PEOPLE(R.string.tab_people, Icons.Filled.Person),
    ALBUMS(R.string.tab_albums, Icons.Filled.Collections),
    LIBRARY(R.string.tab_library, Icons.Filled.Folder),
    ;

    val route: Any
        get() = when (this) {
            PHOTOS -> PhotosRoute
            SEARCH -> SearchRoute
            PEOPLE -> PeopleRoute
            ALBUMS -> AlbumsRoute
            LIBRARY -> LibraryRoute
        }

    companion object {
        fun fromRoute(route: String?): GalleryTab? {
            val destination = route?.substringAfterLast('.')?.substringBefore('?')
            return when (destination) {
                "PhotosRoute", "photos" -> PHOTOS
                "SearchRoute", "search" -> SEARCH
                "PeopleRoute", "people" -> PEOPLE
                "AlbumsRoute", "albums" -> ALBUMS
                "LibraryRoute", "library" -> LIBRARY
                else -> null
            }
        }
    }
}
