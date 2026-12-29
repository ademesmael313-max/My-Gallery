package com.mygallery.feature.ui.discovery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mygallery.core.domain.ColorFamily
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.RgbColor
import com.mygallery.core.domain.filterPhotosByColor
import com.mygallery.core.timeline.toPlaceholderMedia
import com.mygallery.data.repository.GalleryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class ColorSearchUiState(
    val results: List<MediaItem> = emptyList(),
    val selectedFamily: ColorFamily? = null,
    val sampledCount: Int = 0,
    val totalCount: Int = 0,
    val isSampling: Boolean = false,
)

/** Builds a bounded, on-demand thumbnail color index while retaining Paging for the main gallery. */
@HiltViewModel
class ColorSearchViewModel @Inject constructor(
    repository: GalleryRepository,
) : ViewModel() {
    private val selectedFamily = MutableStateFlow<ColorFamily?>(null)
    private val samples = MutableStateFlow<Map<String, RgbColor>>(emptyMap())
    private val isSampling = MutableStateFlow(false)
    private var samplingJob: Job? = null
    private var samplingGeneration = 0
    private var requestedIds: List<String> = emptyList()

    val items = repository.observeDiscoveryMetadata()
        .map { metadata -> metadata.map { it.toPlaceholderMedia() } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    val uiState = combine(items, samples, selectedFamily, isSampling) {
            items, samples, family, sampling ->
        ColorSearchUiState(
            results = family?.let { filterPhotosByColor(items, samples, it) }.orEmpty(),
            selectedFamily = family,
            sampledCount = items.count { it.id in samples },
            totalCount = items.size,
            isSampling = sampling,
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ColorSearchUiState(),
    )

    /** Starts or continues sampling. Repeated recompositions do not restart an active index. */
    fun sampleColors(items: List<MediaItem>) {
        val ids = items.map { it.id }
        if (ids == requestedIds && samplingJob?.isActive == true) return
        val needsSample = items.any { it.id !in samples.value }
        if (ids == requestedIds && !needsSample) return
        requestedIds = ids
        val generation = ++samplingGeneration
        samplingJob?.cancel()
        samplingJob = viewModelScope.launch {
            isSampling.value = true
            val updated = samples.value.toMutableMap()
            try {
                withContext(Dispatchers.IO) {
                    items.forEachIndexed { index, item ->
                        currentCoroutineContext().ensureActive()
                        if (item.id !in updated) {
                            samplePhotoColor(item)?.let { updated[item.id] = it }
                        }
                        // Publish inexpensive partial results without flooding composition.
                        if (index % 32 == 0) samples.value = updated.toMap()
                        if (index % 32 == 31) delay(1)
                    }
                }
                samples.value = updated.toMap()
            } finally {
                if (generation == samplingGeneration) {
                    isSampling.value = false
                    samplingJob = null
                }
            }
        }
    }

    fun selectColor(family: ColorFamily?) {
        selectedFamily.value = family
    }
}
