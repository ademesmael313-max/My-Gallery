package com.mygallery.core.tdlib

/*
 * TDLib v1.8.72 exposes its internal MessageId value in JSON. Ordinary server IDs have all
 * low 20 type bits clear; yet-unsent and local IDs can also be positive, so a sign check is not
 * sufficient to distinguish them. See td/telegram/MessageId.h in the pinned TDLib source.
 */
private const val SERVER_ID_SHIFT = 20
private const val TYPE_MASK = (1L shl SERVER_ID_SHIFT) - 1L
private const val MAX_MESSAGE_ID = Int.MAX_VALUE.toLong() shl SERVER_ID_SHIFT

/** True only for an ordinary persistent server message ID in the pinned TDLib representation. */
fun isPersistentTdlibMessageId(messageId: Long): Boolean =
    messageId > 0L && messageId <= MAX_MESSAGE_ID && (messageId and TYPE_MASK) == 0L
