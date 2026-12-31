package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UtilitiesTest {
    @Test
    fun `cleaner removal requires confirmation and excludes keeps`() {
        val review = CleanerReview()
            .withDecision("b", CleanerDecision.REMOVE)
            .withDecision("a", CleanerDecision.REMOVE)
            .withDecision("keep", CleanerDecision.KEEP)

        assertTrue(review.removalIds(confirmationGranted = false).isEmpty())
        assertEquals(listOf("a", "b"), review.removalIds(confirmationGranted = true))
    }

    @Test
    fun `capsules hide only until their future timestamp`() {
        val now = 1_000L
        assertTrue(isTimeCapsuleHidden(now + 1L, now))
        assertFalse(isTimeCapsuleHidden(now, now))
        assertFalse(isTimeCapsuleHidden(0L, now))
        assertEquals(
            listOf("due"),
            dueTimeCapsuleIds(
                mapOf("due" to now + 1L, "future" to now + 2L, "zero" to 0L),
                now + 1L,
            ),
        )
    }

    @Test
    fun `duplicate review excludes locked trashed and active capsules`() {
        val first = photo("a")
        val second = photo("b")
        val hidden = photo("hidden").copy(capsuleUntil = 5_000L)
        val locked = photo("locked").copy(isLocked = true)
        val trashed = photo("trashed").copy(trashedAt = 1L)
        val groups = findDuplicateGroups(
            listOf(first, second, hidden, locked, trashed),
            mapOf("a" to 1L, "b" to 1L, "hidden" to 1L, "locked" to 1L, "trashed" to 1L),
            now = 1_000L,
        )

        assertEquals(1, groups.size)
        assertEquals(listOf("a", "b"), groups.single().itemIds)
    }

    @Test
    fun `blur review handles flat detailed and undersized images`() {
        val flat = IntArray(16 * 16) { 0xff000000.toInt() }
        val detailed = IntArray(16 * 16) { index ->
            if ((index / 16 + index % 16) % 2 == 0) 0xffffffff.toInt() else 0xff000000.toInt()
        }

        assertTrue(assessBlur(flat, 16, 16).likelyBlurred)
        assertFalse(assessBlur(detailed, 16, 16).likelyBlurred)
        assertFalse(assessBlur(IntArray(9), 3, 3).likelyBlurred)
    }

    @Test
    fun `storage includes hidden files but excludes trash and deduplicates paths`() {
        val visible = photo("a").copy(byteCount = 100L, localPath = "/cache/a")
        val hidden = photo("b").copy(
            byteCount = 200L,
            localPath = "/cache/a",
            thumbnailPath = "/cache/b",
            capsuleUntil = 5_000L,
            isLocked = true,
        )
        val trashed = photo("c").copy(byteCount = 999L, trashedAt = 1L)
        val insights = buildStorageInsights(
            listOf(visible, hidden, trashed),
            mapOf("/cache/a" to 12L, "/cache/b" to 8L),
            cacheLimitBytes = 10L,
            now = 1_000L,
        )

        assertEquals(300L, insights.totalBytes)
        assertEquals(20L, insights.offlineCacheBytes)
        assertTrue(insights.overLimit)
    }

    @Test
    fun `cache cleanup never selects an arbitrary local path`() {
        val root = Files.createTempDirectory("gallery-cache-test").toFile()
        try {
            val directory = File(root, "tdlib-files").apply { mkdirs() }
            val cloud = File(directory, "photo").apply { writeBytes(ByteArray(20)) }
            val local = File(root, "edited.jpg").apply { writeBytes(ByteArray(20)) }
            val localCandidate = CacheCleanupCandidate(
                path = local.absolutePath,
                remoteFileId = "remote-local",
                remoteUniqueId = "unique-local",
                chatId = -100L,
                messageId = 1_048_576L,
                tdlibFileId = 8,
            )
            val cloudCandidate = CacheCleanupCandidate(
                path = cloud.absolutePath,
                remoteFileId = "remote-cloud",
                expectedSize = 20L,
                remoteUniqueId = "unique-cloud",
                chatId = -100L,
                messageId = 1_048_576L,
                tdlibFileId = 7,
            )
            val candidates = listOf(localCandidate, cloudCandidate, cloudCandidate.copy())
            val plan = planCacheCleanup(candidates, 40L, 15L, directory)

            assertEquals(listOf(cloud.absolutePath), plan.paths)
            assertEquals(20L, plan.remainingBytes)
            assertFalse(isVerifiedCloudBackedCacheFile(localCandidate, local.absolutePath, directory))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `cache cleanup rejects incomplete conflicting and temporary identities`() {
        val root = Files.createTempDirectory("gallery-cache-identity-test").toFile()
        try {
            val directory = File(root, "tdlib-files").apply { mkdirs() }
            val cloud = File(directory, "photo").apply { writeBytes(ByteArray(20)) }
            val valid = CacheCleanupCandidate(
                path = cloud.absolutePath,
                remoteFileId = "remote-cloud",
                expectedSize = 20L,
                remoteUniqueId = "unique-cloud",
                chatId = -100L,
                messageId = 1_048_576L,
                tdlibFileId = 7,
            )
            val incomplete = valid.copy(remoteUniqueId = "")
            val temporary = valid.copy(messageId = 42L)
            val malformed = valid.copy(remoteFileId = " remote-cloud ")
            val urlOnly = valid.copy(remoteFileId = "https://example.test/photo.jpg")
            val conflicting = valid.copy(remoteFileId = "remote-other")

            listOf(incomplete, temporary, malformed, urlOnly).forEach { candidate ->
                val plan = planCacheCleanup(listOf(candidate), 40L, 15L, directory)
                assertTrue(plan.paths.isEmpty())
                assertEquals(40L, plan.remainingBytes)
            }
            val conflictingPlan = planCacheCleanup(
                listOf(valid, conflicting),
                40L,
                15L,
                directory,
            )
            assertTrue(conflictingPlan.paths.isEmpty())
            assertEquals(40L, conflictingPlan.remainingBytes)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun photo(id: String) = MediaItem(
        id = id,
        chatId = -100L,
        messageId = id.hashCode().toLong(),
        takenAt = 1_000L,
        width = 8,
        height = 8,
        localPath = null,
        remoteUniqueId = "unique-$id",
        remoteFileId = "remote-$id",
        tdlibFileId = 1,
        mimeType = "image/png",
        byteCount = 8L,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
    )
}
