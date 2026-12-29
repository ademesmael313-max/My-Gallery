package com.mygallery.feature.ui.gallery

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mygallery.core.domain.MediaItem

/**
 * Selection is owned above the tab navigator so the navigation surface can display its actions
 * without taking ownership of the grid's lazy-list or viewer state.
 */
@Stable
class GallerySelectionState {
    var active by mutableStateOf(false)
        private set

    /** Whether a drag should add to or remove from the current selection. */
    var add by mutableStateOf(true)
        private set

    private val selectedIds = mutableStateMapOf<String, Boolean>()

    val selectedCount: Int
        get() = selectedIds.size

    /** Immutable snapshot for actions launched from the navigation toolbar. */
    val selectedItemIds: Set<String>
        get() = selectedIds.keys.toSet()

    fun isSelected(id: String): Boolean = selectedIds.containsKey(id)

    fun setSelected(id: String, selected: Boolean) {
        if (selected) selectedIds[id] = true else selectedIds.remove(id)
    }

    fun toggleFromLongPress(item: MediaItem) {
        // Placeholders, locked rows, and trash are not shareable/downloadable gallery media.
        if (item.isPlaceholder || item.isLocked || item.trashedAt != 0L) return
        add = !isSelected(item.id)
        setSelected(item.id, add)
        active = true
    }

    fun toggle(id: String) {
        setSelected(id, !isSelected(id))
        active = true
    }

    /** Clears the current items but keeps the toolbar open for another selection. */
    fun clearSelection() {
        selectedIds.clear()
    }

    /** Leaves selection mode and resets the next drag to additive behavior. */
    fun finish() {
        selectedIds.clear()
        active = false
        add = true
    }
}
