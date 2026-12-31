package com.mygallery.core.tdlib

data class HistoryCursorPosition(
    val nextFromMessageId: Long,
    val complete: Boolean,
)

/**
 * Applies a response-provided TDLib history cursor without interpreting an int53 as an offset.
 * Request cursors are normalized to the server boundary used by TDLib. Offset zero pages older than
 * the requested anchor. Short or empty pages are not completion by itself when a nonzero response
 * cursor exists; only a zero cursor completes that paging contract, and a repeated nonzero cursor
 * is rejected instead of returning partial history. Ordinary getChatHistory has no response cursor
 * and handles its empty-page boundary in GetChatHistoryPager instead.
 */
fun resolveHistoryCursor(
    nextFromMessageId: Long,
    messageCount: Int,
    cursorAlreadyRequested: Boolean = false,
): HistoryCursorPosition {
    require(messageCount >= 0) { "messageCount must not be negative" }
    val normalizedNext = nextTdlibServerMessageId(nextFromMessageId)
    require(!cursorAlreadyRequested || normalizedNext == 0L) {
        "TDLib history cursor did not advance; partial history cannot be accepted."
    }
    val complete = normalizedNext == 0L
    return HistoryCursorPosition(
        nextFromMessageId = if (complete) 0L else normalizedNext,
        complete = complete,
    )
}

/**
 * Full reconciliation is stricter than ordinary paging: a repeated cursor is an error, never
 * permission to delete rows that were not observed during a complete pass.
 */
fun resolveReconciliationCursor(
    nextFromMessageId: Long,
    requestedCursors: Set<Long>,
): HistoryCursorPosition {
    // searchChatMessages rounds every request cursor up to a server boundary. Compare and store
    // that effective boundary so two different raw IDs cannot disguise a repeated request.
    val normalizedNext = nextTdlibServerMessageId(nextFromMessageId)
    val normalizedRequested = requestedCursors.map(::nextTdlibServerMessageId).toSet()
    if (normalizedNext == 0L) return HistoryCursorPosition(0L, complete = true)
    require(normalizedNext !in normalizedRequested) {
        "TDLib history cursor did not advance; reconciliation cannot be considered complete."
    }
    return HistoryCursorPosition(normalizedNext, complete = false)
}

/** True when a durable cursor may have been requested without its page being committed. */
fun isReconciliationCursorAmbiguous(
    nextFromMessageId: Long,
    complete: Boolean,
    requestedCursors: Set<Long>,
): Boolean {
    val normalizedNext = nextTdlibServerMessageId(nextFromMessageId)
    return !complete && requestedCursors.any {
        nextTdlibServerMessageId(it) == normalizedNext
    }
}

/** Room stores the durable requested-cursor set as a compact comma-separated int53 list. */
fun encodeRequestedCursors(cursors: Set<Long>): String {
    require(cursors.all(::isValidTdlibMessageId)) { "Invalid saved history cursor." }
    return cursors.sorted().joinToString(",") { it.toString() }
}

fun parseRequestedCursors(value: String): Set<Long> {
    if (value.isEmpty()) return emptySet()
    val cursors = value.split(',').map { part ->
        val cursor = part.toLongOrNull()
            ?: throw IllegalArgumentException("Invalid saved history cursor.")
        require(part == cursor.toString() && isValidTdlibMessageId(cursor)) {
            "Invalid saved history cursor."
        }
        cursor
    }
    require(cursors.size == cursors.toSet().size) { "Duplicate saved history cursor." }
    return cursors.toSet()
}
