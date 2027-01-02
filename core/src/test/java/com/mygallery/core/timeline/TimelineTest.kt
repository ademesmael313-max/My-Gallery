package com.mygallery.core.timeline

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.TimelineMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class TimelineTest {
    private val zone = ZoneId.of("UTC")
    private val day = 86_400_000L

    @Test
    fun `day layout keeps every photo and marks month and day headers`() {
        val data = buildTimeline(
            listOf(photo("b", 2 * day, 2), photo("a", day, 1)),
            TimelineMode.DAY,
            zone,
        )

        assertEquals(2, data.tileEntryIndices.size)
        assertEquals(TimelineHeaderKind.MONTH, data.entries.first().header?.kind)
        assertEquals(TimelineHeaderKind.DAY, data.entries[1].header?.kind)
        assertEquals("media:b", data.entries[2].tile?.key)
    }

    @Test
    fun `month layout aggregates photos by day and keeps representative keys`() {
        val data = buildTimeline(
            listOf(
                photo("new", 3 * day, 3),
                photo("old", 3 * day, 2),
                photo("middle", 2 * day, 1),
            ),
            TimelineMode.MONTH,
            zone,
        )

        assertEquals(2, data.tileEntryIndices.size)
        assertEquals(2, data.entries[data.tileEntryIndices[0]].tile?.count)
        assertEquals("media:new", data.entries[data.tileEntryIndices[0]].tile?.key)
        assertEquals(1, data.entries[data.tileEntryIndices[1]].tile?.count)
    }

    @Test
    fun `year layout aggregates by month and exposes sticky year markers`() {
        val january2020 = 1_577_836_800_000L
        val data = buildTimeline(
            listOf(
                photo("jan", january2020, 1),
                photo("janLater", january2020 + 14 * day, 2),
                photo("feb", january2020 + 31 * day, 3),
                photo("nextYear", 1_609_459_200_000L, 4),
            ),
            TimelineMode.YEAR,
            zone,
        )

        assertEquals(3, data.tileEntryIndices.size)
        assertEquals(2, data.stickyMarkers.size)
        assertEquals(TimelineHeaderKind.YEAR, data.stickyMarkers.first().header.kind)
        assertEquals(2, data.entries[data.tileEntryIndices.last()].tile?.count)
    }

    @Test
    fun `scrubber targets tiles rather than headers`() {
        val data = buildTimeline(
            List(20) { index ->
                val messageId = (index + 1).toLong()
                photo("p$index", messageId * day, messageId)
            },
            TimelineMode.DAY,
            zone,
        )

        val target = data.scrubTarget(1f)

        assertEquals(data.tileEntryIndices.last(), target?.entryIndex)
        assertEquals(data.entries[data.tileEntryIndices.last()].tile?.date, target?.date)
        assertTrue(target != null && target.date > 0)
        assertNull(buildTimeline(emptyList(), TimelineMode.DAY, zone).scrubTarget(0.5f))
        assertNull(data.scrubTarget(Float.NaN))
    }

    @Test
    fun `timeline retains videos alongside photos`() {
        val video = photo("video", day, 2).copy(kind = MediaKind.VIDEO, duration = 93L)
        val data = buildTimeline(listOf(photo("photo", 2 * day, 1), video), TimelineMode.DAY, zone)

        assertEquals(2, data.tileEntryIndices.size)
        assertEquals(
            MediaKind.VIDEO,
            data.entries[data.tileEntryIndices[1]].tile?.media?.kind,
        )
    }

    @Test
    fun `metadata placeholder keeps a stable key and date without a download identity`() {
        val placeholder = TimelineMetadata(
            id = "chat:9",
            messageId = 9L,
            takenAt = 1_234L,
            kind = MediaKind.VIDEO,
            duration = 93L,
        ).toPlaceholderMedia()

        assertEquals("chat:9", placeholder.id)
        assertEquals(1_234L, placeholder.takenAt)
        assertEquals(0, placeholder.tdlibFileId)
        assertEquals(MediaKind.VIDEO, placeholder.kind)
        assertEquals(93L, placeholder.duration)
        assertTrue(placeholder.isPlaceholder)
    }

    @Test
    fun `zoom thresholds and tile size are continuous and bounded`() {
        assertEquals(TimelineMode.DAY, timelineModeForZoom(0f))
        assertEquals(TimelineMode.MONTH, timelineModeForZoom(0.5f))
        assertEquals(TimelineMode.YEAR, timelineModeForZoom(1f))
        assertEquals(72f, timelineTileSizeDp(-1f))
        assertEquals(176f, timelineTileSizeDp(2f))
        assertEquals(124f, timelineTileSizeDp(0.5f))
    }

    private fun photo(id: String, timestamp: Long, messageId: Long): MediaItem = MediaItem(
        id = id,
        chatId = -100123,
        messageId = messageId,
        takenAt = timestamp,
        width = 100,
        height = 100,
        localPath = null,
        remoteUniqueId = "remote-$id",
        tdlibFileId = messageId.toInt(),
        mimeType = "image/jpeg",
        byteCount = 100,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
    )
}
