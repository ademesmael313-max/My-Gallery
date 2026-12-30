@file:OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)

package com.mygallery.feature.ui.navigation

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mygallery.feature.R
import com.mygallery.feature.ui.discovery.AmbientFrameScreen
import com.mygallery.feature.ui.discovery.DiscoverScreen
import com.mygallery.feature.ui.gallery.GalleryScreen
import com.mygallery.feature.ui.gallery.GallerySelectionState
import com.mygallery.feature.ui.gallery.GalleryViewModel
import com.mygallery.feature.ui.library.PeopleScreen
import com.mygallery.feature.ui.library.Phase5TabScreen
import java.time.YearMonth

private val NavigationRailBreakpoint = 600.dp

/**
 * Adaptive top-level gallery navigation. Each tab is a saved navigation back stack; switching
 * tabs restores that stack instead of recreating the destination with fresh state.
 */
@Composable
fun AdaptiveGalleryNavigation(
    sharedTransitionScope: SharedTransitionScope,
) {
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val selectedTab = GalleryTab.fromRoute(currentEntry?.destination?.route) ?: GalleryTab.PHOTOS
    val immersiveAmbient = currentEntry?.destination?.route?.substringAfterLast('.') == "AmbientRoute"
    val photosDestination = GalleryTab.fromRoute(currentEntry?.destination?.route) == GalleryTab.PHOTOS
    val selection = remember { GallerySelectionState() }
    val galleryViewModel: GalleryViewModel = hiltViewModel()
    val galleryUiState by galleryViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context.findGalleryActivity()
    var pendingDownloadIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val downloadPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) galleryViewModel.downloadSelected(pendingDownloadIds)
    }
    var navigationBarVisible by rememberSaveable { mutableStateOf(true) }

    fun requestDownload() {
        val ids = selection.selectedItemIds
        if (ids.isEmpty()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadIds = ids
            downloadPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            galleryViewModel.downloadSelected(ids)
        }
    }

    fun updateNavigationVisibility(delta: Float) {
        if (delta > 0f && navigationBarVisible) {
            navigationBarVisible = false
        } else if (delta < 0f && !navigationBarVisible) {
            navigationBarVisible = true
        }
    }

    val scrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.SideEffect) {
                    updateNavigationVisibility(available.y)
                }
                // The list keeps every scroll delta; only the navigation surface reacts.
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                updateNavigationVisibility(available.y)
                return Velocity.Zero
            }
        }
    }

    LaunchedEffect(selection.active, selectedTab) {
        navigationBarVisible = true
    }
    BackHandler(enabled = selection.active && photosDestination) {
        selection.finish()
    }

    fun selectTab(tab: GalleryTab) {
        navigationBarVisible = true
        // Selection is a Photos interaction, not a hidden mode on another destination.
        if (tab != GalleryTab.PHOTOS && selection.active) selection.finish()
        if (GalleryTab.fromRoute(navController.currentDestination?.route) == tab) return
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollConnection),
    ) {
        // A folded phone keeps the pill; an unfolded foldable or tablet gets the rail.
        val useRail = maxWidth >= NavigationRailBreakpoint && !immersiveAmbient
        val selectionToolbarVisible = selection.active && photosDestination
        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                GalleryNavigationRail(
                    selectedTab = selectedTab,
                    onSelectTab = ::selectTab,
                    modifier = Modifier.fillMaxHeight(),
                )
            }
            Scaffold(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                bottomBar = {
                    if (!immersiveAmbient && (!useRail || selectionToolbarVisible)) {
                        // The slot grows with the system font scale instead of clipping labels.
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding(),
                        ) {
                            AnimatedVisibility(
                                visible = navigationBarVisible || selectionToolbarVisible,
                                modifier = Modifier.align(Alignment.BottomCenter),
                                enter = slideInVertically { it } + fadeIn(),
                                exit = slideOutVertically { it } + fadeOut(),
                            ) {
                                ModernNavigationSurface(
                                    selectedTab = selectedTab,
                                    selection = selection,
                                    showSelection = selectionToolbarVisible,
                                    onSelectTab = ::selectTab,
                                    onShare = {
                                        activity?.let {
                                            galleryViewModel.shareSelected(
                                                it,
                                                selection.selectedItemIds,
                                            )
                                        }
                                    },
                                    onDownload = ::requestDownload,
                                    busy = galleryUiState.busy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                            }
                        }
                    }
                },
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .padding(innerPadding)
                        .then(
                            if (useRail && !selectionToolbarVisible) {
                                Modifier.navigationBarsPadding()
                            } else {
                                Modifier
                            }
                        )
                        .fillMaxSize(),
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = PhotosRoute,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        composable<PhotosRoute> {
                            GalleryScreen(
                                sharedTransitionScope = sharedTransitionScope,
                                viewModel = galleryViewModel,
                                selection = selection,
                                onDiscover = {
                                    selection.finish()
                                    navController.navigate(DiscoverRoute)
                                },
                            )
                        }
                        composable<DiscoverRoute> {
                            DiscoverScreen(
                                sharedTransitionScope = sharedTransitionScope,
                                viewModel = galleryViewModel,
                                onDiveIntoMonth = { month ->
                                    navController.navigate(MonthRoute(month.toString()))
                                },
                                onOpenAmbient = { navController.navigate(AmbientRoute) },
                            )
                        }
                        composable<MonthRoute> { backStackEntry ->
                            val month = runCatching {
                                YearMonth.parse(backStackEntry.arguments?.getString("yearMonth").orEmpty())
                            }.getOrNull()
                            GalleryScreen(
                                sharedTransitionScope = sharedTransitionScope,
                                viewModel = galleryViewModel,
                                selection = selection,
                                initialMonth = month,
                                onExitMonth = { navController.popBackStack() },
                            )
                        }
                        composable<AmbientRoute> {
                            AmbientFrameScreen(
                                sharedTransitionScope = sharedTransitionScope,
                                viewModel = galleryViewModel,
                                onDismiss = { navController.popBackStack() },
                            )
                        }
                        composable<SearchRoute> {
                            Phase5TabScreen(
                                tab = GalleryTab.SEARCH,
                                sharedTransitionScope = sharedTransitionScope,
                            )
                        }
                        composable<PeopleRoute> {
                            PeopleScreen(sharedTransitionScope = sharedTransitionScope)
                        }
                        composable<AlbumsRoute> {
                            Phase5TabScreen(
                                tab = GalleryTab.ALBUMS,
                                sharedTransitionScope = sharedTransitionScope,
                            )
                        }
                        composable<LibraryRoute> {
                            Phase5TabScreen(
                                tab = GalleryTab.LIBRARY,
                                sharedTransitionScope = sharedTransitionScope,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GalleryNavigationRail(
    selectedTab: GalleryTab,
    onSelectTab: (GalleryTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    NavigationRail(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        GalleryTab.entries.forEach { tab ->
            NavigationRailItem(
                selected = tab == selectedTab,
                onClick = { onSelectTab(tab) },
                icon = {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = stringResource(tab.labelRes),
                    )
                },
                label = { Text(stringResource(tab.labelRes)) },
            )
        }
        Spacer(modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ModernNavigationSurface(
    selectedTab: GalleryTab,
    selection: GallerySelectionState,
    showSelection: Boolean,
    onSelectTab: (GalleryTab) -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    busy: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(36.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shadowElevation = 12.dp,
    ) {
        AnimatedContent(
            targetState = showSelection,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                fadeIn(animationSpec = tween(180)) togetherWith
                    fadeOut(animationSpec = tween(120))
            },
            label = "gallery-navigation-mode",
        ) { selecting ->
            if (selecting) {
                SelectionActionToolbar(
                    selection = selection,
                    onShare = onShare,
                    onDownload = onDownload,
                    busy = busy,
                )
            } else {
                TabNavigationContent(
                    selectedTab = selectedTab,
                    onSelectTab = onSelectTab,
                )
            }
        }
    }
}

@Composable
private fun TabNavigationContent(
    selectedTab: GalleryTab,
    onSelectTab: (GalleryTab) -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp * LocalConfiguration.current.fontScale.coerceAtLeast(1f))
            .padding(horizontal = 8.dp),
    ) {
        val itemWidth = maxWidth / GalleryTab.entries.size
        val indicatorWidth = itemWidth * 0.58f
        val indicatorX by animateDpAsState(
            targetValue = itemWidth * selectedTab.ordinal + (itemWidth - indicatorWidth) / 2f,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "active-tab-indicator",
        )

        // One pill travels between destinations and changes color with the selection.
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset {
                    IntOffset(
                        x = with(density) { indicatorX.roundToPx() },
                        y = with(density) { ((maxHeight - 48.dp) / 2).roundToPx() },
                    )
                }
                .width(indicatorWidth)
                .height(48.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
        )
        Row(modifier = Modifier.fillMaxSize()) {
            GalleryTab.entries.forEach { tab ->
                val isSelected = tab == selectedTab
                val contentColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(180),
                    label = "tab-content-color",
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = { onSelectTab(tab) })
                        .semantics { selected = isSelected },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = contentColor,
                    )
                    Text(
                        text = stringResource(tab.labelRes),
                        modifier = Modifier.padding(top = 2.dp),
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionActionToolbar(
    selection: GallerySelectionState,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    busy: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp * LocalConfiguration.current.fontScale.coerceAtLeast(1f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.selection_selected, selection.selectedCount),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(
            onClick = onShare,
            enabled = selection.selectedCount > 0 && !busy,
        ) {
            Icon(
                imageVector = Icons.Default.Share,
                contentDescription = stringResource(R.string.selection_share),
            )
        }
        IconButton(
            onClick = onDownload,
            enabled = selection.selectedCount > 0 && !busy,
        ) {
            Icon(
                imageVector = Icons.Default.Download,
                contentDescription = stringResource(R.string.selection_download),
            )
        }
        TextButton(
            onClick = selection::clearSelection,
            enabled = selection.selectedCount > 0,
        ) {
            Text(stringResource(R.string.selection_clear))
        }
        IconButton(onClick = selection::finish) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = stringResource(R.string.selection_done),
            )
        }
    }
}

private tailrec fun Context.findGalleryActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findGalleryActivity()
    else -> null
}
