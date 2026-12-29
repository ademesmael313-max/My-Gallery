package com.mygallery.core.tdlib

data class HistoryCursorPosition(
    val nextFromMessageId: Long,
    val complete: Boolean,
)

/**
 * Applies the FoundChatMessages paging contract without interpreting an opaque int53 as an offset.
 * TDLib may return short or empty pages and may repeat the inclusive boundary. A cursor already
 * requested cannot make progress, so index that response and finish instead of repeating it.
 */
fun resolveHistoryCursor(
    nextFromMessageId: Long,
    messageCount: Int,
    cursorAlreadyRequested: Boolean = false,
): HistoryCursorPosition {
    require(messageCount >= 0) { "messageCount must not be negative" }
    // A short or empty page is not completion by itself; only a zero/repeated cursor ends paging.
    val complete = nextFromMessageId == 0L || cursorAlreadyRequested
    return HistoryCursorPosition(
        nextFromMessageId = if (complete) 0L else nextFromMessageId,
        complete = complete,
    )
}
