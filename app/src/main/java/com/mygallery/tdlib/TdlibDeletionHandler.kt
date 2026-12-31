package com.mygallery.tdlib

import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Internal channel deletion requests and remote deletion updates. */

internal suspend fun AndroidTdlibController.deleteChannelMessagesImpl(chatId: Long, messageIds: List<Long>) {
    if (chatId == 0L || messageIds.isEmpty()) return
    require(messageIds.all(::isPersistentTdlibMessageId)) {
        "Only persistent server message IDs can be deleted."
    }
    val id = requireClient()
    deleteChannelMessagesWithProperties(
        chatId = chatId,
        messageIds = messageIds,
        getMessage = { messageId ->
            try {
                val message = request(
                    id,
                    JSONObject()
                        .put("@type", "getMessage")
                        .put("chat_id", chatId)
                        .put("message_id", messageId),
                )
                requireClientGeneration(id)
                message
            } catch (error: TdlibRequestException) {
                if (error.code == 404) null else throw error
            }
        },
        getMessageProperties = { messageId ->
            try {
                val properties = request(
                    id,
                    JSONObject()
                        .put("@type", "getMessageProperties")
                        .put("chat_id", chatId)
                        .put("message_id", messageId),
                )
                requireClientGeneration(id)
                properties
            } catch (error: TdlibRequestException) {
                if (error.code == 404) null else throw error
            }
        },
        deleteMessages = { deletableIds ->
            request(
                id,
                JSONObject()
                    .put("@type", "deleteMessages")
                    .put("chat_id", chatId)
                    .put("message_ids", org.json.JSONArray(deletableIds))
                    .put("revoke", true),
            )
        },
    )
}

internal fun AndroidTdlibController.onMessagesDeleted(update: JSONObject, expectedClientId: Int) {
    val chatId = update.optLong("chat_id", 0L)
    if (chatId == 0L || chatId != channelId || clientId != expectedClientId) return
    val ids = update.optJSONArray("message_ids")?.let { array ->
        buildList<Long> {
            for (index in 0 until array.length()) {
                val messageId = array.optLong(index, 0L)
                if (messageId != 0L) add(messageId)
            }
        }
    }.orEmpty()
    if (ids.isEmpty()) return
    // Do not delete local rows in the receive loop. Invalidate an active snapshot before
    // scheduling the clean pass that owns removal and protects local-only edited copies.
    scope.launch {
        if (clientId != expectedClientId) return@launch
        try {
            mediaDao.markReconciliationDirty(chatId, System.currentTimeMillis())
        } catch (_: Exception) {
            return@launch
        }
        if (clientId == expectedClientId) syncChannel()
    }
}
