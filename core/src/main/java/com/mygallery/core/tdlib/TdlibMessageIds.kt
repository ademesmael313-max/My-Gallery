package com.mygallery.core.tdlib

/*
 * TDLib v1.8.72 exposes its internal MessageId value in JSON. Ordinary server IDs have all
 * low 20 type bits clear; yet-unsent and local IDs can also be positive, so a sign check is not
 * sufficient to distinguish them. See td/telegram/MessageId.h in the pinned TDLib source.
 */
private const val SERVER_ID_SHIFT = 20
// MessageId.h distinguishes the two-bit short type from the three-bit ordinary type and
// the twenty-bit full type. In particular, an ID with only bit 3 set is not a server ID.
private const val TYPE_MASK = 7L
private const val FULL_TYPE_MASK = (1L shl SERVER_ID_SHIFT) - 1L
private const val SCHEDULED_MASK = 4L
private const val MAX_MESSAGE_ID = Int.MAX_VALUE.toLong() shl SERVER_ID_SHIFT

/** True only for an ordinary persistent server message ID in the pinned TDLib representation. */
fun isPersistentTdlibMessageId(messageId: Long): Boolean =
    messageId > 0L && messageId <= MAX_MESSAGE_ID && (messageId and FULL_TYPE_MASK) == 0L

/** True for zero or values accepted by TDLib's ordinary (non-scheduled) MessageId parser. */
fun isValidTdlibMessageId(messageId: Long): Boolean {
    if (messageId == 0L) return true
    if (messageId <= 0L || messageId > MAX_MESSAGE_ID) return false
    if ((messageId and SCHEDULED_MASK) != 0L) return false
    if ((messageId and FULL_TYPE_MASK) == 0L) return true
    val type = messageId and TYPE_MASK
    return type == 1L || type == 2L
}

/**
 * Matches MessageId.get_next_server_message_id(): round up to the next server-ID boundary,
 * leaving an already aligned ID unchanged. TDLib applies this rounding to search request cursors.
 */
fun nextTdlibServerMessageId(messageId: Long): Long {
    require(isValidTdlibMessageId(messageId)) { "Invalid TDLib message ID." }
    val next = (messageId + FULL_TYPE_MASK) and FULL_TYPE_MASK.inv()
    require(isValidTdlibMessageId(next)) { "The next TDLib message ID is out of range." }
    return next
}
