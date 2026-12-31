package com.mygallery.core.domain

import com.mygallery.core.tdlib.isDownloadableRemoteId
import com.mygallery.core.tdlib.isPersistentRemoteFileIdentity
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import java.io.File
import java.nio.file.Files
import java.util.Calendar

/** A compact perceptual hash computed from an 8×8 luminance grid. */
fun averagePerceptualHash(pixels: IntArray, width: Int, height: Int): Long {
    require(width > 0 && height > 0 && width.toLong() * height.toLong() == pixels.size.toLong()) {
        "Pixel dimensions must match the pixel array."
    }
    val luminance = FloatArray(64)
    for (y in 0 until 8) {
        val sourceY = (y * height / 8).coerceAtMost(height - 1)
        for (x in 0 until 8) {
            val sourceX = (x * width / 8).coerceAtMost(width - 1)
            val pixel = pixels[sourceY * width + sourceX]
            val red = (pixel ushr 16) and 0xff
            val green = (pixel ushr 8) and 0xff
            val blue = pixel and 0xff
            luminance[y * 8 + x] = (0.2126f * red + 0.7152f * green + 0.0722f * blue) / 255f
        }
    }
    val average = luminance.average()
    var hash = 0L
    luminance.forEachIndexed { index, value ->
        if (value >= average) hash = hash or (1L shl index)
    }
    return hash
}

fun perceptualHashDistance(first: Long, second: Long): Int =
    java.lang.Long.bitCount(first xor second)

data class DuplicateGroup(
    val itemIds: List<String>,
    val maximumDistance: Int,
)

/**
 * Groups nearby perceptual hashes without making any deletion decision. The UI must ask for
 * confirmation before acting on a group. Active capsules and locked/trashed rows are excluded.
 */
fun findDuplicateGroups(
    items: List<MediaItem>,
    hashes: Map<String, Long>,
    maximumDistance: Int = 4,
    now: Long = System.currentTimeMillis(),
): List<DuplicateGroup> {
    require(maximumDistance in 0..64)
    val candidates = items.filter { item ->
        item.kind == MediaKind.PHOTO && !item.isLocked && item.trashedAt == 0L &&
            !isTimeCapsuleHidden(item.capsuleUntil, now) && hashes.containsKey(item.id)
    }.distinctBy { it.id }.sortedBy { it.id }
    if (candidates.size < 2) return emptyList()
    val parent = IntArray(candidates.size) { it }

    fun root(index: Int): Int {
        var current = index
        while (parent[current] != current) {
            parent[current] = parent[parent[current]]
            current = parent[current]
        }
        return current
    }

    fun union(first: Int, second: Int) {
        val firstRoot = root(first)
        val secondRoot = root(second)
        if (firstRoot != secondRoot) parent[secondRoot] = firstRoot
    }

    for (first in candidates.indices) {
        for (second in first + 1 until candidates.size) {
            val distance = perceptualHashDistance(
                hashes.getValue(candidates[first].id),
                hashes.getValue(candidates[second].id),
            )
            if (distance <= maximumDistance) union(first, second)
        }
    }
    return candidates.indices.groupBy { root(it) }.values
        .filter { it.size > 1 }
        .map { indices ->
            val ids = indices.map { candidates[it].id }.sorted()
            val distance = ids.indices.flatMap { first ->
                (first + 1 until ids.size).map { second ->
                    perceptualHashDistance(hashes.getValue(ids[first]), hashes.getValue(ids[second]))
                }
            }.maxOrNull() ?: 0
            DuplicateGroup(ids, distance)
        }
        .sortedBy { it.itemIds.first() }
}

data class BlurAssessment(
    val score: Float,
    val likelyBlurred: Boolean,
)

/** Variance of the signed Laplacian; small values indicate a blurry image. */
fun assessBlur(
    pixels: IntArray,
    width: Int,
    height: Int,
    threshold: Float = 100f,
): BlurAssessment {
    require(width > 0 && height > 0 && width.toLong() * height.toLong() == pixels.size.toLong())
    require(threshold.isFinite() && threshold >= 0f)
    if (width < 3 || height < 3) {
        return BlurAssessment(Float.POSITIVE_INFINITY, likelyBlurred = false)
    }
    val gray = FloatArray(width * height) { index ->
        val pixel = pixels[index]
        (((pixel ushr 16) and 0xff) * 0.2126f +
            ((pixel ushr 8) and 0xff) * 0.7152f +
            (pixel and 0xff) * 0.0722f)
    }
    val laplacian = FloatArray((width - 2) * (height - 2))
    if (laplacian.size < 2) {
        return BlurAssessment(Float.POSITIVE_INFINITY, likelyBlurred = false)
    }
    var outputIndex = 0
    for (y in 1 until height - 1) {
        for (x in 1 until width - 1) {
            val index = y * width + x
            laplacian[outputIndex++] = 4f * gray[index] - gray[index - 1] - gray[index + 1] -
                gray[index - width] - gray[index + width]
        }
    }
    val mean = laplacian.average()
    val variance = laplacian.sumOf { (it - mean) * (it - mean) } / laplacian.size
    return BlurAssessment(variance.toFloat(), variance < threshold)
}

fun isTimeCapsuleHidden(hideUntil: Long, now: Long = System.currentTimeMillis()): Boolean = hideUntil > now

fun MediaItem.isVisibleNow(now: Long = System.currentTimeMillis()): Boolean =
    !isLocked && trashedAt == 0L && !isTimeCapsuleHidden(capsuleUntil, now)

fun requireFutureCapsuleDate(hideUntil: Long, now: Long) {
    require(hideUntil > now) { "A time capsule must remain hidden until a future date." }
}

fun dueTimeCapsuleIds(capsules: Map<String, Long>, now: Long): List<String> =
    capsules.filterValues { it > 0L && it <= now }.keys.sorted()

data class StorageYearBucket(val year: Int, val count: Int, val bytes: Long)
data class StorageTypeBucket(val kind: MediaKind, val count: Int, val bytes: Long)

data class StorageInsights(
    val totalBytes: Long,
    val offlineCacheBytes: Long,
    val cacheLimitBytes: Long,
    val years: List<StorageYearBucket>,
    val types: List<StorageTypeBucket>,
) {
    /** Zero disables the limit; a positive limit is enforced by the explicit cache action. */
    val overLimit: Boolean get() = cacheLimitBytes > 0L && offlineCacheBytes > cacheLimitBytes
}

/**
 * Uses known content sizes for library totals and actual unique file sizes for offline cache.
 * Callers supply file sizes so this pure function never performs I/O on the UI thread. Locked
 * and capsule-hidden items still occupy storage and are therefore included; trashed rows are not.
 */
fun buildStorageInsights(
    items: List<MediaItem>,
    fileSizes: Map<String, Long>,
    cacheLimitBytes: Long,
    now: Long = System.currentTimeMillis(),
): StorageInsights {
    require(cacheLimitBytes >= 0L)
    val stored = items.filter { it.trashedAt == 0L }
    val years = stored.filter { it.takenAt > 0L }.groupBy {
        Calendar.getInstance().apply { timeInMillis = it.takenAt }.get(Calendar.YEAR)
    }.map { (year, bucket) ->
        StorageYearBucket(year, bucket.size, bucket.sumOf { item -> item.byteCount.coerceAtLeast(0L) })
    }.sortedByDescending { it.year }
    val types = stored.groupBy { it.kind }.map { (kind, bucket) ->
        StorageTypeBucket(kind, bucket.size, bucket.sumOf { it.byteCount.coerceAtLeast(0L) })
    }.sortedBy { it.kind.name }
    val offlinePaths = stored.flatMap { item ->
        listOfNotNull(item.localPath, item.thumbnailPath)
    }.distinct()
    val offlineBytes = offlinePaths.sumOf { path -> fileSizes[path]?.coerceAtLeast(0L) ?: 0L }
    return StorageInsights(
        totalBytes = stored.sumOf { it.byteCount.coerceAtLeast(0L) },
        offlineCacheBytes = offlineBytes,
        cacheLimitBytes = cacheLimitBytes,
        years = years,
        types = types,
    )
}

enum class CleanerDecision { PENDING, KEEP, REMOVE }

/** Review state is deliberately separate from persistence. No ID is removable without confirmation. */
data class CleanerReview(
    val decisions: Map<String, CleanerDecision> = emptyMap(),
) {
    fun withDecision(itemId: String, decision: CleanerDecision): CleanerReview = copy(
        decisions = decisions + (itemId to decision),
    )

    fun removalIds(confirmationGranted: Boolean): List<String> {
        if (!confirmationGranted) return emptyList()
        return decisions.filterValues { it == CleanerDecision.REMOVE }.keys.sorted()
    }
}

/**
 * A cache file is eligible for limit cleanup only when its complete persistent identity is
 * verified, it is a real file below TDLib's private files directory, and (when known) it has the
 * expected full-file size. The native ID is process-local, but it must still be positive here so
 * the candidate is the same verified gallery file identity used by download updates. Local
 * copies, portable restores, incomplete identities, and arbitrary local paths never qualify.
 */
fun isVerifiedCloudBackedCacheFile(
    remoteFileId: String,
    path: String?,
    tdlibFilesDirectory: File,
    expectedSize: Long = 0L,
    remoteUniqueId: String = "",
    chatId: Long = 0L,
    messageId: Long = 0L,
    tdlibFileId: Int = 0,
): Boolean {
    if (path.isNullOrBlank() || expectedSize < 0L || chatId == 0L ||
        !isPersistentTdlibMessageId(messageId) ||
        !isPersistentRemoteFileIdentity(tdlibFileId, remoteFileId, remoteUniqueId) ||
        !isDownloadableRemoteId(remoteFileId)
    ) return false
    return try {
        if (Files.isSymbolicLink(File(path).toPath())) return false
        val file = File(path).canonicalFile
        val directory = tdlibFilesDirectory.canonicalFile
        if (!file.isFile || file.length() <= 0L || file == directory || !directory.isDirectory) {
            return false
        }
        var parent = file.parentFile
        var belowDirectory = false
        while (parent != null) {
            if (parent == directory) {
                belowDirectory = true
                break
            }
            parent = parent.parentFile
        }
        belowDirectory && (expectedSize == 0L || file.length() == expectedSize)
    } catch (_: Exception) {
        false
    }
}

data class CacheCleanupCandidate(
    val path: String,
    val remoteFileId: String,
    val expectedSize: Long = 0L,
    val remoteUniqueId: String = "",
    val chatId: Long = 0L,
    val messageId: Long = 0L,
    val tdlibFileId: Int = 0,
)

/** Rechecks the complete candidate identity immediately before an Android cache deletion. */
fun isVerifiedCloudBackedCacheFile(
    candidate: CacheCleanupCandidate,
    path: String?,
    tdlibFilesDirectory: File,
): Boolean = isVerifiedCloudBackedCacheFile(
    remoteFileId = candidate.remoteFileId,
    path = path,
    tdlibFilesDirectory = tdlibFilesDirectory,
    expectedSize = candidate.expectedSize,
    remoteUniqueId = candidate.remoteUniqueId,
    chatId = candidate.chatId,
    messageId = candidate.messageId,
    tdlibFileId = candidate.tdlibFileId,
)

data class CacheCleanupPlan(
    val paths: List<String>,
    val remainingBytes: Long,
)

/**
 * Selects oldest-first cache files without ever authorizing an arbitrary local path. The input
 * order is the caller's age order. Actual file sizes are re-read here; the returned plan is only a
 * proposal until the Android service performs the same eligibility check immediately before delete.
 */
fun planCacheCleanup(
    candidates: List<CacheCleanupCandidate>,
    currentBytes: Long,
    cacheLimitBytes: Long,
    tdlibFilesDirectory: File,
): CacheCleanupPlan {
    require(currentBytes >= 0L && cacheLimitBytes >= 0L)
    if (cacheLimitBytes == 0L || currentBytes <= cacheLimitBytes) {
        return CacheCleanupPlan(emptyList(), currentBytes)
    }
    val candidatesByCanonicalPath = linkedMapOf<String, MutableList<CacheCleanupCandidate>>()
    for (candidate in candidates) {
        val canonicalPath = try {
            File(candidate.path).canonicalPath
        } catch (_: Exception) {
            continue
        }
        candidatesByCanonicalPath.getOrPut(canonicalPath) { mutableListOf() } += candidate
    }
    val selected = mutableListOf<String>()
    var remaining = currentBytes
    for ((canonicalPath, pathCandidates) in candidatesByCanonicalPath) {
        val first = pathCandidates.first()
        val sameIdentity = pathCandidates.all {
            it.remoteFileId == first.remoteFileId &&
                it.remoteUniqueId == first.remoteUniqueId &&
                it.chatId == first.chatId &&
                it.messageId == first.messageId &&
                it.tdlibFileId == first.tdlibFileId
        }
        if (!sameIdentity || pathCandidates.any {
                !isVerifiedCloudBackedCacheFile(it, canonicalPath, tdlibFilesDirectory)
            }
        ) continue
        val size = File(canonicalPath).length()
        if (size <= 0L) continue
        selected += first.path
        remaining = (remaining - size).coerceAtLeast(0L)
        if (remaining <= cacheLimitBytes) break
    }
    return CacheCleanupPlan(selected.distinct(), remaining)
}
