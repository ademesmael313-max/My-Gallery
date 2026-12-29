package com.mygallery.feature.ui.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.mygallery.core.domain.BlurAssessment
import com.mygallery.core.domain.CleanerReview
import com.mygallery.core.domain.DuplicateGroup
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.assessBlur
import com.mygallery.core.domain.averagePerceptualHash
import com.mygallery.core.domain.findDuplicateGroups
import com.mygallery.core.domain.isVisibleNow
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.data.repository.GalleryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

data class CleanerCandidate(
    val item: MediaItem,
    val blur: BlurAssessment,
    val duplicate: Boolean,
)

data class CleanerAnalysis(
    val candidates: List<CleanerCandidate>,
    val duplicateGroups: List<DuplicateGroup>,
    val skippedCount: Int = 0,
) {
    val candidateIds: Set<String> get() = candidates.map { it.item.id }.toSet()
}

/** On-device duplicate/blur analysis. This class never permanently deletes a photo. */
@Singleton
class CleanerManager @Inject constructor(
    private val repository: GalleryRepository,
    private val tdlibController: TdlibController,
) {
    suspend fun analyze(items: List<MediaItem>): CleanerAnalysis = withContext(Dispatchers.IO) {
        val eligible = items.filter { it.kind == MediaKind.PHOTO && it.isVisibleNow() }
            .distinctBy { it.id }
        val analyzed = mutableListOf<Triple<MediaItem, Long, BlurAssessment>>()
        var skipped = 0
        eligible.forEach { item ->
            val file = sourceFile(item) ?: run {
                skipped++
                return@forEach
            }
            val sampled = decodeSampled(file) ?: run {
                skipped++
                return@forEach
            }
            try {
                val pixels = IntArray(sampled.width * sampled.height)
                sampled.getPixels(pixels, 0, sampled.width, 0, 0, sampled.width, sampled.height)
                analyzed += Triple(
                    item,
                    averagePerceptualHash(pixels, sampled.width, sampled.height),
                    assessBlur(pixels, sampled.width, sampled.height),
                )
            } finally {
                if (!sampled.isRecycled) sampled.recycle()
            }
        }
        val hashes = analyzed.associate { (item, hash, _) -> item.id to hash }
        val groups = findDuplicateGroups(analyzed.map { it.first }, hashes)
        val duplicateIds = groups.flatMap { it.itemIds }.toSet()
        val candidates = analyzed.filter { (_, _, blur) -> blur.likelyBlurred } +
            analyzed.filter { (item, _, _) -> item.id in duplicateIds }
        val distinctCandidates = candidates.distinctBy { it.first.id }.map { (item, _, blur) ->
            CleanerCandidate(item, blur, duplicate = item.id in duplicateIds)
        }.sortedBy { it.item.id }
        CleanerAnalysis(distinctCandidates, groups, skipped)
    }

    /**
     * Moves only explicit REMOVE decisions to Trash after a separate confirmation. A false flag,
     * an empty selection, or a stale candidate set performs no write.
     */
    suspend fun confirmCleaner(
        review: CleanerReview,
        confirmationGranted: Boolean,
        candidateIds: Set<String>,
    ): Int {
        if (!confirmationGranted) return 0
        val ids = review.removalIds(confirmationGranted = true)
        require(ids.isNotEmpty()) { "Confirm at least one photo to move to Trash." }
        require(ids.all { it in candidateIds }) { "The cleaner review is stale; analyze it again." }
        val current = repository.itemsByIds(ids)
        require(current.size == ids.size && current.all { it.isVisibleNow() && it.kind == MediaKind.PHOTO }) {
            "A reviewed photo is no longer visible; analyze it again."
        }
        val now = System.currentTimeMillis()
        current.forEach { item -> repository.moveToTrash(item.id, now) }
        return current.size
    }

    private suspend fun sourceFile(item: MediaItem): File? {
        item.localPath?.let { path ->
            val file = File(path)
            if (file.isFile && file.length() > 0L &&
                (item.byteCount == 0L || file.length() == item.byteCount)
            ) return file
        }
        val path = when {
            item.tdlibFileId > 0 -> tdlibController.downloadOriginal(item.tdlibFileId)
            item.remoteFileId.isNotBlank() -> tdlibController.downloadOriginalByRemoteId(item.remoteFileId)
            else -> null
        } ?: return null
        return File(path).takeIf { it.isFile && it.length() > 0L }
    }

    private fun decodeSampled(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        val largest = max(bounds.outWidth, bounds.outHeight)
        while (sampleSize <= 1_024 && largest / sampleSize > SAMPLE_DIMENSION) sampleSize *= 2
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        )
    }

    private companion object {
        const val SAMPLE_DIMENSION = 256
    }
}
