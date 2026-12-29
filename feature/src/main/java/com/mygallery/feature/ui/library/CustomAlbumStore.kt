package com.mygallery.feature.ui.library

import android.content.Context
import com.mygallery.core.domain.GalleryAlbum
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import java.util.UUID

/**
 * Local, non-Telegram album metadata. IDs and member lists use commas because media IDs never
 * contain commas; titles remain ordinary SharedPreferences strings and are not parsed as data.
 *
 * The preference write is committed before the snapshot is published. Besides surviving process
 * death, the flow lets every open album screen observe create/add/remove operations immediately.
 */
@Singleton
class CustomAlbumStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences("custom-gallery-albums", Context.MODE_PRIVATE)
    private val mutableAlbums = MutableStateFlow(readAlbums())
    val albumsFlow: StateFlow<List<GalleryAlbum>> = mutableAlbums.asStateFlow()

    /** Returns a fresh snapshot for callers that need to build a derived album list. */
    @Synchronized
    fun albums(): List<GalleryAlbum> = readAlbums()

    @Synchronized
    fun create(title: String, itemIds: Set<String>): GalleryAlbum {
        val cleanTitle = title.trim().ifEmpty { "Untitled album" }
        val id = "custom:${UUID.randomUUID()}"
        val albumIds = preferences.getString(KEY_ALBUM_IDS, "").orEmpty()
            .split(',')
            .filter { it.isNotBlank() } + id
        val saved = preferences.edit()
            .putString(titleKey(id), cleanTitle)
            .putString(membersKey(id), itemIds.joinToString(","))
            .putString(KEY_ALBUM_IDS, albumIds.joinToString(","))
            .commit()
        check(saved) { "Album changes could not be saved on this device." }
        publish()
        return GalleryAlbum(id, cleanTitle, itemIds.toList())
    }

    @Synchronized
    fun add(albumId: String, itemIds: Set<String>) {
        if (!albumId.startsWith("custom:") || itemIds.isEmpty()) return
        val existing = preferences.getString(membersKey(albumId), "").orEmpty()
            .split(',').filter { it.isNotBlank() }.toSet()
        val saved = preferences.edit()
            .putString(membersKey(albumId), (existing + itemIds).joinToString(","))
            .commit()
        check(saved) { "Album changes could not be saved on this device." }
        publish()
    }

    @Synchronized
    fun remove(albumId: String, itemIds: Set<String>) {
        if (!albumId.startsWith("custom:") || itemIds.isEmpty()) return
        val existing = preferences.getString(membersKey(albumId), "").orEmpty()
            .split(',').filter { it.isNotBlank() }.toSet()
        val saved = preferences.edit()
            .putString(membersKey(albumId), (existing - itemIds).joinToString(","))
            .commit()
        check(saved) { "Album changes could not be saved on this device." }
        publish()
    }

    /** Merges verified portable custom albums without overwriting a local album with the same ID. */
    @Synchronized
    fun restoreAlbums(albums: List<GalleryAlbum>) {
        val merged = readAlbums().associateBy { it.id }.toMutableMap()
        albums.filter { it.id.startsWith("custom:") && !it.id.contains(',') }.forEach { incoming ->
            val clean = incoming.copy(itemIds = incoming.itemIds.filter { it.isNotBlank() }.distinct())
            val current = merged[clean.id]
            merged[clean.id] = if (current == null) {
                clean
            } else {
                current.copy(itemIds = (current.itemIds + clean.itemIds).distinct())
            }
        }
        if (merged.isEmpty()) return
        val editor = preferences.edit().putString(KEY_ALBUM_IDS, merged.keys.sorted().joinToString(","))
        merged.values.forEach { album ->
            editor.putString(titleKey(album.id), album.title)
                .putString(membersKey(album.id), album.itemIds.joinToString(","))
        }
        check(editor.commit()) { "Restored albums could not be saved on this device." }
        publish()
    }

    /** Restores an exact snapshot after a failed multi-step portable import. */
    @Synchronized
    fun restoreSnapshot(albums: List<GalleryAlbum>) {
        val desired = albums.associateBy { it.id }
        val current = readAlbums()
        val editor = preferences.edit().putString(KEY_ALBUM_IDS, desired.keys.sorted().joinToString(","))
        current.filter { it.id !in desired }.forEach { album ->
            editor.remove(titleKey(album.id)).remove(membersKey(album.id))
        }
        desired.values.forEach { album ->
            editor.putString(titleKey(album.id), album.title)
                .putString(membersKey(album.id), album.itemIds.joinToString(","))
        }
        check(editor.commit()) { "The previous album snapshot could not be restored." }
        publish()
    }

    private fun publish() {
        mutableAlbums.value = readAlbums()
    }

    private fun readAlbums(): List<GalleryAlbum> = preferences.getString(KEY_ALBUM_IDS, "").orEmpty()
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

    private fun titleKey(id: String) = "title:$id"
    private fun membersKey(id: String) = "members:$id"

    private companion object {
        const val KEY_ALBUM_IDS = "album_ids"
    }
}
