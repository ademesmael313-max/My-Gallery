package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Durable state for one complete channel reconciliation pass. */
@Entity(tableName = "channel_reconciliation_pass")
data class ChannelReconciliationPassEntity(
    @PrimaryKey @ColumnInfo(name = "chat_id") val chatId: Long,
    @ColumnInfo(name = "pass_id") val passId: String,
    val status: String,
    @ColumnInfo(defaultValue = "''") val error: String = "",
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** The next history cursor and all cursors already requested for one filter. */
@Entity(
    tableName = "channel_reconciliation_cursor",
    primaryKeys = ["chat_id", "filter"],
)
data class ChannelReconciliationCursorEntity(
    @ColumnInfo(name = "chat_id") val chatId: Long,
    val filter: String,
    @ColumnInfo(name = "pass_id") val passId: String,
    @ColumnInfo(name = "next_from_message_id", defaultValue = "0")
    val nextFromMessageId: Long = 0L,
    @ColumnInfo(defaultValue = "0") val complete: Boolean = false,
    @ColumnInfo(name = "requested_cursors", defaultValue = "''")
    val requestedCursors: String = "",
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** A message observed during the current pass; media rows are the cleanup allowlist. */
@Entity(
    tableName = "channel_reconciled_messages",
    primaryKeys = ["pass_id", "chat_id", "message_id"],
    indices = [
        Index(
            value = ["chat_id", "is_media"],
            name = "index_channel_reconciled_messages_chat_media",
        ),
    ],
)
data class ChannelReconciledMessageEntity(
    @ColumnInfo(name = "pass_id") val passId: String,
    @ColumnInfo(name = "chat_id") val chatId: Long,
    @ColumnInfo(name = "message_id") val messageId: Long,
    @ColumnInfo(name = "is_media", defaultValue = "0") val isMedia: Boolean = false,
)
