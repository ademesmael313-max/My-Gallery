@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.mygallery.feature.ui.discovery

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mygallery.core.domain.ColorFamily
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.yearRiverBuckets
import com.mygallery.core.timeline.toPlaceholderMedia
import com.mygallery.feature.R
import com.mygallery.feature.ui.components.MediaImage
import com.mygallery.feature.ui.detail.DetailScreen
import com.mygallery.feature.ui.gallery.GalleryViewModel
import java.time.YearMonth

/** Main-app discovery surface for visual timeline, color, and ambient browsing. */
@Composable
fun DiscoverScreen(
    sharedTransitionScope: SharedTransitionScope,
    viewModel: GalleryViewModel,
    onDiveIntoMonth: (YearMonth) -> Unit,
    onOpenAmbient: () -> Unit,
    colorViewModel: ColorSearchViewModel = hiltViewModel(),
) {
    val metadata by viewModel.timelineMetadata.collectAsStateWithLifecycle()
    val colorState by colorViewModel.uiState.collectAsStateWithLifecycle()
    val colorItems by colorViewModel.items.collectAsStateWithLifecycle()
    val items = remember(metadata) { metadata.map { it.toPlaceholderMedia() } }
    val buckets = remember(items) { yearRiverBuckets(items) }
    LaunchedEffect(colorItems) {
        colorViewModel.sampleColors(colorItems)
    }

    var viewerId by rememberSaveable { mutableStateOf<String?>(null) }
    var viewerInitialItem by remember { mutableStateOf<MediaItem?>(null) }
    var viewerSequence by remember { mutableStateOf<List<String>>(emptyList()) }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text(stringResource(R.string.discover_title)) })
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .padding(innerPadding)
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = stringResource(R.string.year_river_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(R.string.year_river_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (buckets.isEmpty()) {
                            Text(
                                text = stringResource(R.string.year_river_empty),
                                modifier = Modifier.padding(vertical = 16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            YearRiver(
                                buckets = buckets,
                                onSelect = { onDiveIntoMonth(it.yearMonth) },
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }

                Button(
                    onClick = onOpenAmbient,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                    )
                    Text(
                        text = stringResource(R.string.ambient_frame_open),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.color_search_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.color_search_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    lazyItems(ColorFamily.entries, key = { it.name }) { family ->
                        val selected = colorState.selectedFamily == family
                        Column(
                            modifier = Modifier
                                .width(52.dp)
                                .clickable {
                                    colorViewModel.selectColor(if (selected) null else family)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(
                                        Color(
                                            red = family.red / 255f,
                                            green = family.green / 255f,
                                            blue = family.blue / 255f,
                                        ),
                                        CircleShape,
                                    )
                                    .border(
                                        width = if (selected) 3.dp else 1.dp,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                        shape = CircleShape,
                                    ),
                            )
                            Text(
                                text = family.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (colorState.isSampling) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(
                            R.string.color_search_progress,
                            colorState.sampledCount,
                            colorState.totalCount,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                val selectedFamily = colorState.selectedFamily
                if (selectedFamily == null) {
                    Text(
                        text = stringResource(R.string.color_search_prompt),
                        modifier = Modifier.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (colorState.results.isEmpty() && !colorState.isSampling) {
                    Text(
                        text = stringResource(R.string.color_search_empty),
                        modifier = Modifier.padding(vertical = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        gridItems(colorState.results, key = { it.id }) { item ->
                            Box(modifier = Modifier.aspectRatio(1f)) {
                                MediaImage(
                                    item = item,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable {
                                            viewerInitialItem = item
                                            viewerSequence = colorState.results.map { it.id }
                                            viewerId = item.id
                                        },
                                    contentDescription = stringResource(R.string.photo_thumbnail),
                                    showCloudStatus = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        val id = viewerId
        if (id != null) {
            DetailScreen(
                mediaId = id,
                initialItem = viewerInitialItem,
                viewerSequence = viewerSequence,
                sharedTransitionScope = sharedTransitionScope,
                sharedElementEnabled = false,
                sharedElementVisible = false,
                onDismiss = {
                    viewerId = null
                    viewerInitialItem = null
                    viewerSequence = emptyList()
                },
                onCurrentMediaChanged = { viewerId = it },
            )
        }
    }
}
