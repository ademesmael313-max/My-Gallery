package com.mygallery.data.local

import androidx.room.ColumnInfo
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.domain.TimelineMetadata

/** Room projection for timeline dates; full media rows remain paginated. */
data class TimelineMetadataEntity(
    val id: String,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
    val kind: MediaKind = MediaKind.PHOTO,
    val duration: Long = 0L,
)

fun TimelineMetadataEntity.toTimelineMetadata(): TimelineMetadata = TimelineMetadata(
    id = id,
    messageId = messageId,
    takenAt = takenAt,
    kind = kind,
    duration = duration,
)
