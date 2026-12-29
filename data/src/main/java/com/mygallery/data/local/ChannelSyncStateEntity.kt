package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** One resumable cursor for each TDLib history filter. */
@Entity(tableName = "channel_sync_state")
data class ChannelSyncStateEntity(
    @PrimaryKey val filter: String,
    @ColumnInfo(name = "next_from_message_id") val nextFromMessageId: Long,
    val status: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
