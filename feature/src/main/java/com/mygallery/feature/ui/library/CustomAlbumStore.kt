package com.mygallery.feature.ui.library

import android.content.Context
import com.mygallery.core.domain.GalleryAlbum
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import java.util.UUID

/**
 * Local, non-Telegram album metadata. IDs and member lists use commas because media IDs never
 * contain commas; titles remain ordinary SharedPreferences strings and are not parsed as data.
 */
@Singleton
class CustomAlbumStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences("custom-gallery-albums", Context.MODE_PRIVATE)

    @Synchronized
    fun albums(): List<GalleryAlbum> = preferences.getString(KEY_ALBUM_IDS, "").orEmpty()
        .split(',')
        .filter { it.isNotBlank() }
        .map { id ->
            GalleryAlbum(
                id = id,
                title = preferences.getString(titleKey(id), "Untitled album") ?: "Untitled album",
                itemIds = preferences.getString(membersKey(id), "").orEmpty()
                    .split(',')
                    .filter { it.isNotBlank() },
            )
        }

    @Synchronized
    fun create(title: String, itemIds: Set<String>): GalleryAlbum {
        val cleanTitle = title.trim().ifEmpty { "Untitled album" }
        val id = "custom:${UUID.randomUUID()}"
        preferences.edit()
            .putString(titleKey(id), cleanTitle)
            .putString(membersKey(id), itemIds.joinToString(","))
            .putString(KEY_ALBUM_IDS, (preferences.getString(KEY_ALBUM_IDS, "").orEmpty()
                .split(',').filter { it.isNotBlank() } + id).joinToString(","))
            .apply()
        return GalleryAlbum(id, cleanTitle, itemIds.toList())
    }

    @Synchronized
    fun add(albumId: String, itemIds: Set<String>) {
        if (!albumId.startsWith("custom:")) return
        val existing = preferences.getString(membersKey(albumId), "").orEmpty()
            .split(',').filter { it.isNotBlank() }.toSet()
        preferences.edit().putString(membersKey(albumId), (existing + itemIds).joinToString(",")).apply()
    }

    @Synchronized
    fun remove(albumId: String, itemIds: Set<String>) {
        if (!albumId.startsWith("custom:")) return
        val existing = preferences.getString(membersKey(albumId), "").orEmpty()
            .split(',').filter { it.isNotBlank() }.toSet()
        preferences.edit().putString(membersKey(albumId), (existing - itemIds).joinToString(",")).apply()
    }

    private fun titleKey(id: String) = "title:$id"
    private fun membersKey(id: String) = "members:$id"

    private companion object {
        const val KEY_ALBUM_IDS = "album_ids"
    }
}
