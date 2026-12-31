package com.mygallery.core.tdlib

/**
 * Pages through TDLib getChatHistory, whose responses do not contain a next-cursor field.
 * Offset zero returns messages older than the requested anchor, so the last message ID is the next
 * cursor. Request and response cursors use TDLib's server-boundary representation. An empty page
 * is a best-effort end for archive listing, not proof that no older messages exist: pinned TDLib
 * can return one during a getHistory/deleteMessages race. Callers requiring complete reconciliation
 * must use a response-provided cursor and verify candidates separately. A repeated nonzero cursor
 * fails instead of returning partial history.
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
        val requestCursor = nextTdlibServerMessageId(cursor)
        check(requestedCursors.add(requestCursor)) {
            "Chat history cursor did not advance; partial history cannot be accepted."
        }
        if (pageCount >= maxPages) {
            throw IllegalStateException("Chat history exceeded the pagination safety limit.")
        }
        pageCount++
        val messages = fetchPage(requestCursor)
        // getChatHistory returns Messages, not FoundChatMessages: there is no response cursor to
        // follow. An empty unfiltered page therefore ends ordinary paging; filtered search uses
        // resolveReconciliationCursor and may instead receive a nonzero continuation cursor.
        if (messages.isEmpty()) return
        val messageIds = messages.map(messageId)
        require(messageIds.all { it != 0L && isValidTdlibMessageId(it) }) {
            "Chat history contains an invalid message ID."
        }
        val lastMessageId = messageIds.last()
        val nextCursor = nextTdlibServerMessageId(lastMessageId)
        val position = resolveHistoryCursor(
            nextFromMessageId = nextCursor,
            messageCount = messages.size,
            cursorAlreadyRequested = nextCursor in requestedCursors,
        )
        // Do not expose a malformed/repeated page as a successful partial result.
        onPage(messages)
        if (position.complete) return
        cursor = position.nextFromMessageId
    }
}
