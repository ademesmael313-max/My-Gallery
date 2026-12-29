@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)

package com.mygallery.feature.ui.library

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.ContextCompat
import com.mygallery.core.backup.BackupItem
import com.mygallery.core.backup.BackupState
import com.mygallery.core.domain.GalleryAlbum
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.SearchFilter
import com.mygallery.core.domain.isTimeCapsuleHidden
import com.mygallery.core.domain.isTrashRecoveryAvailable
import com.mygallery.feature.ui.detail.rememberAnimationsEnabled
import com.mygallery.core.domain.trashExpiresAt
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.MediaImage
import com.mygallery.feature.ui.detail.DetailScreen
import com.mygallery.feature.ui.navigation.GalleryTab

/** Real Phase 5 destinations; Photos keeps its original paging and shared-element timeline. */
@Composable
fun Phase5TabScreen(
    tab: GalleryTab,
    sharedTransitionScope: SharedTransitionScope,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var viewerId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewerInitial by remember { mutableStateOf<MediaItem?>(null) }
    var viewerSequence by remember { mutableStateOf<List<String>>(emptyList()) }
    var storyItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var storyIndex by rememberSaveable { mutableStateOf(0) }
    var storyVisible by remember { mutableStateOf(false) }

    fun open(item: MediaItem, sequence: List<MediaItem>) {
        if (item.trashedAt != 0L || isTimeCapsuleHidden(item.capsuleUntil) ||
            item.isLocked && !state.unlocked
        ) return
        viewerInitial = item
        viewerSequence = sequence.ifEmpty { listOf(item) }.map { it.id }
        viewerId = item.id
    }

    fun openStory(items: List<MediaItem>, index: Int) {
        val visible = items.filter {
            it.trashedAt == 0L && !isTimeCapsuleHidden(it.capsuleUntil) &&
                (state.unlocked || !it.isLocked)
        }
        if (visible.isEmpty()) return
        val requestedId = items.getOrNull(index)?.id
        storyItems = visible
        storyIndex = requestedId?.let { id ->
            visible.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        } ?: 0
        storyVisible = true
    }

    val lockedViewerId = viewerId?.takeIf { id -> state.lockedItems.any { it.id == id } }
    val capsuleIds = (state.capsuleItems + state.lockedItems)
        .filter { isTimeCapsuleHidden(it.capsuleUntil) }.map { it.id }.toSet()
    val trashedIds = (state.trashedItems + state.lockedItems.filter { it.trashedAt > 0L })
        .map { it.id }.toSet()
    val accessibleSequence = viewerSequence.filter { id ->
        id !in capsuleIds && id !in trashedIds &&
            (state.unlocked || state.lockedItems.none { it.id == id })
    }
    val resolvedStoryItems = remember(
        state.items,
        state.onThisDay,
        state.memories,
        state.favorites,
        state.lockedItems,
        state.trashedItems,
        state.capsuleItems,
        storyItems,
    ) {
        val currentById = (state.items + state.onThisDay + state.memories + state.favorites +
            state.lockedItems + state.trashedItems + state.capsuleItems).associateBy { it.id }
        storyItems.map { currentById[it.id] ?: it }
    }
    LaunchedEffect(lockedViewerId, state.unlocked) {
        if (lockedViewerId != null && !state.unlocked) {
            viewerId = null
            viewerInitial = null
            viewerSequence = emptyList()
        }
    }
    LaunchedEffect(viewerId, capsuleIds, trashedIds) {
        val currentViewerId = viewerId
        if (currentViewerId != null && (currentViewerId in capsuleIds || currentViewerId in trashedIds)) {
            viewerId = null
            viewerInitial = null
            viewerSequence = emptyList()
        }
    }
    LaunchedEffect(
        storyVisible,
        resolvedStoryItems,
        state.lockedItems,
        state.trashedItems,
        state.capsuleItems,
        state.unlocked,
    ) {
        if (storyVisible) {
            val hiddenIds = trashedIds + capsuleIds +
                if (state.unlocked) emptySet<String>() else state.lockedItems.map { it.id }.toSet()
            val hidden = resolvedStoryItems.any { item ->
                item.id in hiddenIds || item.trashedAt != 0L ||
                    isTimeCapsuleHidden(item.capsuleUntil) || item.isLocked && !state.unlocked
            }
            if (hidden) {
                storyVisible = false
                storyItems = emptyList()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val contentDownloadsEnabled = viewerId == null && !storyVisible
        if (state.cleanerActive) {
            CleanerReviewScreen(state, viewModel)
        } else {
            when (tab) {
                GalleryTab.SEARCH -> SearchContent(state, viewModel, ::open, contentDownloadsEnabled)
                GalleryTab.PEOPLE -> PeopleScreen(sharedTransitionScope = sharedTransitionScope)
                GalleryTab.ALBUMS -> AlbumsContent(
                    state,
                    viewModel,
                    ::open,
                    ::openStory,
                    contentDownloadsEnabled,
                )
                GalleryTab.LIBRARY -> LibraryContent(
                    state,
                    viewModel,
                    ::open,
                    downloadsEnabled = contentDownloadsEnabled,
                )
                GalleryTab.PHOTOS -> Unit
            }
        }
        val id = viewerId
        if (id != null && (lockedViewerId == null || state.unlocked)) {
            DetailScreen(
                mediaId = id,
                initialItem = viewerInitial,
                viewerSequence = accessibleSequence,
                includeLocked = state.unlocked,
                sharedTransitionScope = sharedTransitionScope,
                onDismiss = { viewerId = null },
                onCurrentMediaChanged = { viewerId = it },
                onCurrentItemChanged = { viewerInitial = it },
                onEdit = viewModel::startEdit,
            )
        }
        if (storyVisible && resolvedStoryItems.isNotEmpty()) {
            MemoryStoryViewer(
                items = resolvedStoryItems,
                startIndex = storyIndex,
                onDismiss = {
                    storyVisible = false
                    storyItems = emptyList()
                },
                onVisibleItemsChanged = viewModel::setVisibleItems,
                downloadsEnabled = true,
            )
        }
        state.editingItem?.let { item ->
            com.mygallery.feature.ui.detail.EditorDialog(
                item = item,
                onDismiss = viewModel::closeEditor,
                onSave = viewModel::saveEdit,
                onPrepare = { viewModel.prepareForEdit(item) },
                saving = state.busy,
            )
        }
    }
}

@Composable
private fun SearchContent(
    state: LibraryUiState,
    viewModel: LibraryViewModel,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    downloadsEnabled: Boolean,
) {
    var query by rememberSaveable { mutableStateOf(state.searchQuery) }
    var date by rememberSaveable { mutableStateOf(state.searchDate) }
    var month by rememberSaveable { mutableStateOf(state.searchMonth) }
    var filterId by rememberSaveable { mutableStateOf(state.searchFilter.id) }
    val selectedFilter = SearchFilter.fromId(filterId)
    val animationsEnabled = rememberAnimationsEnabled()
    LaunchedEffect(state.searchQuery, state.searchDate, state.searchMonth, state.searchFilter) {
        query = state.searchQuery
        date = state.searchDate
        month = state.searchMonth
        filterId = state.searchFilter.id
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Smart search", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Search captions, file names, on-device labels and OCR by date or month. " +
                "Results stay available offline and locked photos remain excluded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Caption, file name, label or OCR text") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            OutlinedTextField(
                value = date,
                onValueChange = { date = it },
                label = { Text("Date yyyy-MM-dd") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = month,
                onValueChange = { month = it },
                label = { Text("Month yyyy-MM") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
        }
        SearchFilterChips(
            selected = selectedFilter,
            onSelect = { filter ->
                filterId = filter.id
                viewModel.search(query, date, month, filter)
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { viewModel.search(query, date, month, selectedFilter) },
                modifier = Modifier.weight(1f),
            ) { Text("Search on-device") }
            TextButton(onClick = viewModel::clearSearch) { Text("Clear") }
        }
        state.message?.let { Message(it) }
        if (state.selectedIds.isNotEmpty()) {
            LibrarySelectionActions(
                state = state,
                viewModel = viewModel,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        AnimatedContent(
            targetState = state.searchRequested,
            modifier = Modifier.fillMaxWidth().weight(1f),
            transitionSpec = {
                val enterDuration = if (animationsEnabled) 350 else 0
                val exitDuration = if (animationsEnabled) 250 else 0
                (slideInVertically(animationSpec = tween(enterDuration)) { it / 4 } +
                    fadeIn(animationSpec = tween(enterDuration))) togetherWith
                    (slideOutVertically(animationSpec = tween(exitDuration)) { -it / 4 } +
                        fadeOut(animationSpec = tween(exitDuration)))
            },
            label = "search-bar-to-results",
        ) { requested ->
            if (requested) {
                PhotoGrid(
                    items = state.visibleSearchResults,
                    modifier = Modifier.fillMaxSize(),
                    selectedIds = state.selectedIds,
                    onOpen = { item, _ -> onOpen(item, state.visibleSearchResults) },
                    onSelectionChanged = viewModel::toggleSelection,
                    onVisibleItemsChanged = viewModel::setVisibleItems,
                    downloadsEnabled = downloadsEnabled,
                )
            } else {
                RecentSearchPanel(
                    recentSearches = state.recentSearches,
                    suggestions = state.suggestedSearches,
                    onSearch = { request -> viewModel.search(request) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun AlbumsContent(
    state: LibraryUiState,
    viewModel: LibraryViewModel,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    onPlayStory: (List<MediaItem>, Int) -> Unit,
    downloadsEnabled: Boolean,
) {
    var newAlbumTitle by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item {
            Text("Memories & albums", style = MaterialTheme.typography.headlineSmall)
            Text(
                "On this day and this month's auto-playing pan/zoom reel exclude locked and trashed photos.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        if (state.selectedIds.isNotEmpty()) {
            item {
                LibrarySelectionActions(
                    state = state,
                    viewModel = viewModel,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            item {
                OutlinedTextField(
                    value = newAlbumTitle,
                    onValueChange = { newAlbumTitle = it },
                    label = { Text("New album title") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Button(
                    onClick = {
                        viewModel.createAlbum(newAlbumTitle, state.selectedIds)
                        newAlbumTitle = ""
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                ) { Text("Create album from ${state.selectedIds.size} selected photo(s)") }
            }
        }
        if (state.onThisDay.isNotEmpty()) {
            item { SectionTitle("On this day") }
            item {
                MemoryStoryReel(
                    items = state.onThisDay,
                    onPlay = onPlayStory,
                    onVisibleItemsChanged = viewModel::setVisibleItems,
                    downloadsEnabled = downloadsEnabled,
                    active = downloadsEnabled,
                    selectedIds = state.selectedIds,
                    onSelectionChanged = viewModel::toggleSelection,
                )
            }
        }
        if (state.memories.isNotEmpty()) {
            item { SectionTitle("Monthly memories") }
            item {
                MemoryStoryReel(
                    items = state.memories,
                    onPlay = onPlayStory,
                    onVisibleItemsChanged = viewModel::setVisibleItems,
                    downloadsEnabled = downloadsEnabled,
                    active = downloadsEnabled,
                )
            }
        }
        item { SectionTitle("Albums") }
        if (state.albums.isEmpty()) item { EmptyText("No albums or caption hashtags yet.") }
        items(state.albums, key = { it.id }) { album ->
            AlbumCard(
                album = album,
                allItems = state.items,
                selectedIds = state.selectedIds,
                onOpen = onOpen,
                onSelectionChanged = viewModel::toggleSelection,
                onAddSelected = viewModel::addSelectedToAlbum,
                onRemoveSelected = viewModel::removeSelectedFromAlbum,
                onVisibleItemsChanged = viewModel::setVisibleItems,
                downloadsEnabled = downloadsEnabled,
            )
        }
        item { SectionTitle("Favorites") }
        if (state.favorites.isEmpty()) item { EmptyText("Mark a photo as a favorite from the Library tab.") }
        item {
            PhotoStrip(
                state.favorites,
                state.selectedIds,
                onOpen,
                viewModel::toggleSelection,
                onVisibleItemsChanged = viewModel::setVisibleItems,
                downloadsEnabled = downloadsEnabled,
            )
        }
    }
}

@Composable
private fun AlbumCard(
    album: GalleryAlbum,
    allItems: List<MediaItem>,
    selectedIds: Set<String>,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    onSelectionChanged: (String) -> Unit,
    onAddSelected: (String) -> Unit,
    onRemoveSelected: (String) -> Unit,
    onVisibleItemsChanged: (List<MediaItem>) -> Unit,
    downloadsEnabled: Boolean,
) {
    val albumItems = allItems.filter { it.id in album.itemIds.toSet() }
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    album.title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text("${album.itemIds.size} photo(s)", style = MaterialTheme.typography.bodySmall)
            }
            if (album.automatic) Text("Automatic caption hashtag album", style = MaterialTheme.typography.labelSmall)
            if (album.id.startsWith("custom:") && selectedIds.isNotEmpty()) {
                Row {
                    TextButton(onClick = { onAddSelected(album.id) }) { Text("Add selected") }
                    TextButton(onClick = { onRemoveSelected(album.id) }) { Text("Remove selected") }
                }
            }
            if (albumItems.isNotEmpty()) {
                PhotoStrip(
                    albumItems,
                    selectedIds,
                    onOpen,
                    onSelectionChanged,
                    onVisibleItemsChanged = onVisibleItemsChanged,
                    downloadsEnabled = downloadsEnabled,
                )
            }
        }
    }
}

@Composable
internal fun PhotoStrip(
    items: List<MediaItem>,
    selectedIds: Set<String>,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    onSelectionChanged: (String) -> Unit,
    onVisibleItemsChanged: (List<MediaItem>) -> Unit = {},
    downloadsEnabled: Boolean = true,
) {
    val listState = rememberLazyListState()
    val visibleIndexes = listState.layoutInfo.visibleItemsInfo.map { it.index }
    LaunchedEffect(visibleIndexes, items, downloadsEnabled) {
        if (downloadsEnabled) {
            onVisibleItemsChanged(visibleIndexes.sorted().mapNotNull { items.getOrNull(it) })
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        items(items, key = { it.id }) { item ->
            PhotoTile(
                item = item,
                selected = item.id in selectedIds,
                onOpen = { onOpen(item, items) },
                onSelectionChanged = onSelectionChanged,
                modifier = Modifier.width(132.dp).padding(end = 8.dp),
            )
        }
    }
}

@Composable
internal fun PhotoGrid(
    items: List<MediaItem>,
    modifier: Modifier = Modifier,
    selectedIds: Set<String>,
    onOpen: (MediaItem, List<MediaItem>) -> Unit,
    onSelectionChanged: (String) -> Unit,
    onVisibleItemsChanged: (List<MediaItem>) -> Unit = {},
    downloadsEnabled: Boolean = true,
    selectionEnabled: Boolean = true,
) {
    val listState = rememberLazyGridState()
    val visibleIndexes = listState.layoutInfo.visibleItemsInfo.map { it.index }
    LaunchedEffect(visibleIndexes, items, downloadsEnabled) {
        if (downloadsEnabled) {
            onVisibleItemsChanged(visibleIndexes.sorted().mapNotNull { items.getOrNull(it) })
        }
    }
    LazyVerticalGrid(
        state = listState,
        columns = GridCells.Fixed(3),
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        gridItems(items, key = { it.id }) { item ->
            PhotoTile(
                item = item,
                selected = item.id in selectedIds,
                onOpen = { onOpen(item, items) },
                onSelectionChanged = onSelectionChanged,
                selectionEnabled = selectionEnabled,
            )
        }
    }
}

@Composable
private fun PhotoTile(
    item: MediaItem,
    selected: Boolean,
    onOpen: () -> Unit,
    onSelectionChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectionEnabled: Boolean = true,
) {
    Box(modifier = modifier.aspectRatio(1f)) {
        MediaImage(
            item = item,
            modifier = Modifier.fillMaxSize().clickable(onClick = onOpen),
            showCloudStatus = true,
        )
        if (selectionEnabled) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onSelectionChanged(item.id) },
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
        if (item.isFavorite) {
            Text(
                "♥",
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
                color = androidx.compose.ui.graphics.Color.White,
            )
        }
    }
}

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
}

@Composable
internal fun EmptyText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
internal fun Message(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
}
