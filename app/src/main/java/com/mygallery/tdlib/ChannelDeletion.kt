package com.mygallery.tdlib

import org.json.JSONObject

/**
 * Checks every message before authorizing one revoke batch. A missing message may be skipped,
 * but a missing properties response or any other failure aborts so callers keep local records.
 */
internal suspend fun deleteChannelMessagesWithProperties(
    chatId: Long,
    messageIds: List<Long>,
    getMessage: suspend (Long) -> JSONObject?,
    getMessageProperties: suspend (Long) -> JSONObject?,
    deleteMessages: suspend (List<Long>) -> Unit,
) {
    val deletableIds = mutableListOf<Long>()
    for (messageId in messageIds) {
        val message = getMessage(messageId) ?: continue
        if (message.optLong("chat_id", 0L) != chatId ||
            message.optLong("id", 0L) != messageId
        ) {
            throw IllegalStateException("TDLib returned a different channel message.")
        }
        val properties = getMessageProperties(messageId)
            ?: throw IllegalStateException("TDLib could not verify message deletion properties.")
        if (!properties.optBoolean("can_be_deleted_for_all_users", false)) {
            throw SecurityException("A channel message cannot be deleted for all users.")
        }
        deletableIds += messageId
    }
    if (deletableIds.isNotEmpty()) deleteMessages(deletableIds)
}
