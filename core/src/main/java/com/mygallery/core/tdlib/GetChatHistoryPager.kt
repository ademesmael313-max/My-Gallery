package com.mygallery.core.tdlib

/**
 * Pages through TDLib getChatHistory, whose responses do not contain a next-cursor field.
 * Each nonempty response starts at the requested message inclusively, so its last message ID is
 * the next cursor. Empty and repeated cursors finish paging; a requested cursor is never reused.
 */
suspend fun <T> paginateGetChatHistory(
    fetchPage: suspend (cursor: Long) -> List<T>,
    messageId: (T) -> Long,
    onPage: (List<T>) -> Unit,
    maxPages: Int = 100,
) {
    require(maxPages > 0) { "maxPages must be positive" }
    val requestedCursors = mutableSetOf<Long>()
    var cursor = 0L
    var pageCount = 0
    while (true) {
        if (!requestedCursors.add(cursor)) return
        if (pageCount >= maxPages) {
            throw IllegalStateException("Chat history exceeded the pagination safety limit.")
        }
        pageCount++
        val messages = fetchPage(cursor)
        if (messages.isEmpty()) return
        onPage(messages)
        val nextCursor = messages.last().let(messageId)
        if (nextCursor == 0L || nextCursor == cursor) return
        cursor = nextCursor
    }
}
