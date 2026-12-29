package com.mygallery.data.local

import androidx.room.ColumnInfo

/** Room projection for timeline dates; full media rows remain paginated. */
data class TimelineMetadataEntity(
    val id: String,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "taken_at") val takenAt: Long,
)
