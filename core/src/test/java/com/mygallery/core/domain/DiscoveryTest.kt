package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.mygallery.core.timeline.toPlaceholderMedia
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class DiscoveryTest {
    private val zone = ZoneId.of("UTC")

    @Test
    fun `cloud ring distinguishes cloud downloading and offline copies`() {
        val cloud = photo("cloud").copy(remoteUniqueId = "remote", tdlibFileId = 7)
        assertEquals(CloudVisualState.CLOUD_ONLY, cloudStateFor(cloud))
        assertEquals(
            CloudVisualState.DOWNLOADING,
            cloudStateFor(cloud.copy(downloadState = DownloadState.DOWNLOADING)),
        )
        assertEquals(
            CloudVisualState.DOWNLOADING,
            cloudStateFor(cloud.copy(thumbnailDownloadState = DownloadState.DOWNLOADING)),
        )
        assertEquals(
            CloudVisualState.SAVED_OFFLINE,
            cloudStateFor(cloud.copy(localPath = "/tmp/photo.jpg", downloadState = DownloadState.DOWNLOADED)),
        )
        assertEquals(CloudVisualState.NONE, cloudStateFor(photo("local")))
    }

    @Test
    fun `year river groups visible photos by reverse chronological month`() {
        val items = listOf(
            photo("january", date(2026, 1, 10)),
            photo("february", date(2026, 2, 1)),
            photo("february-two", date(2026, 2, 20)),
            photo("old", date(2025, 12, 31)),
            photo("video", date(2026, 2, 23)).copy(kind = MediaKind.VIDEO),
            photo("locked", date(2026, 2, 21)).copy(isLocked = true),
            photo("trashed", date(2026, 2, 22)).copy(trashedAt = 1L),
        )

        val buckets = yearRiverBuckets(items, zone)

        assertEquals(
            listOf(YearMonth.of(2026, 2), YearMonth.of(2026, 1), YearMonth.of(2025, 12)),
            buckets.map { it.yearMonth },
        )
        assertEquals(listOf(2, 1, 1), buckets.map { it.count })
        assertEquals(listOf("february-two", "february"), buckets.first().itemIds)
    }

    @Test
    fun `year river thickness remains bounded and preserves small months`() {
        assertEquals(0f, yearRiverThickness(0, 100), 0f)
        assertEquals(0.5f, yearRiverThickness(25, 100), 0.001f)
        assertEquals(1f, yearRiverThickness(200, 100), 0f)
        assertTrue(yearRiverThickness(1, 100) > 0f)
    }

    @Test
    fun `color families handle saturated colors and neutral samples`() {
        assertEquals(ColorFamily.RED, colorFamilyFor(RgbColor(230, 30, 40)))
        assertEquals(ColorFamily.BLUE, colorFamilyFor(RgbColor(30, 80, 230)))
        assertEquals(ColorFamily.GREEN, colorFamilyFor(RgbColor(30, 170, 80)))
        assertEquals(ColorFamily.NEUTRAL, colorFamilyFor(RgbColor(130, 130, 130)))
        assertEquals(ColorFamily.NEUTRAL, colorFamilyFor(RgbColor(10, 10, 10)))
    }

    @Test
    fun `color search excludes unknown hidden and non-photo rows`() {
        val red = RgbColor(230, 30, 40)
        val items = listOf(
            photo("match", date(2026, 1, 1)),
            photo("other", date(2026, 1, 2)),
            photo("unknown", date(2026, 1, 3)),
            photo("locked", date(2026, 1, 4)).copy(isLocked = true),
            photo("video", date(2026, 1, 5)).copy(kind = MediaKind.VIDEO),
        )
        val samples = mapOf(
            "match" to red,
            "other" to RgbColor(30, 80, 230),
            "locked" to red,
            "video" to red,
        )

        assertEquals(
            listOf("match"),
            filterPhotosByColor(items, samples, ColorFamily.RED).map { it.id },
        )
    }

    @Test
    fun `placeholder retains media kind and offline state`() {
        val item = TimelineMetadata(
            id = "video",
            messageId = 4L,
            takenAt = date(2026, 1, 1),
            localPath = "/tmp/video.mp4",
            kind = MediaKind.VIDEO,
        ).toPlaceholderMedia()

        assertEquals(MediaKind.VIDEO, item.kind)
        assertEquals(CloudVisualState.SAVED_OFFLINE, cloudStateFor(item))
    }

    private fun date(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun photo(id: String, takenAt: Long = date(2026, 1, 1)) = MediaItem(
        id = id,
        chatId = -100123,
        messageId = id.hashCode().toLong(),
        takenAt = takenAt,
        width = 100,
        height = 100,
        localPath = null,
        remoteUniqueId = "",
        tdlibFileId = 0,
        mimeType = "image/jpeg",
        byteCount = 100,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
    )
}
