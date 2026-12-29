package com.mygallery.core.backup

import java.util.UUID

private const val BACKUP_MARKER_PREFIX = "mygallery_"
private val BACKUP_MARKER = Regex("^mygallery_[0-9a-f]{32}$")

/**
 * Stable, channel-searchable identity for one backup record. The record ID remains unchanged
 * across retries, while re-queueing a removed source receives a new token.
 */
fun backupIdempotencyToken(backupId: String): String {
    require(backupId.isNotBlank()) { "A backup ID is required." }
    val uuid = UUID.nameUUIDFromBytes(backupId.toByteArray(Charsets.UTF_8))
    return BACKUP_MARKER_PREFIX + uuid.toString().replace("-", "")
}

/** A unique caption marker lets a later attempt recover a send whose response was lost. */
fun backupCaption(fileName: String, idempotencyToken: String): String {
    require(idempotencyToken.isNotBlank()) { "An idempotency token is required." }
    require(BACKUP_MARKER.matches(idempotencyToken)) { "The backup idempotency token has an invalid format." }
    val name = fileName.trim().take(700).ifEmpty { "Photo" }
    return "$name\n$idempotencyToken"
}

/** Returns the marker only when it is the final, exact caption line. */
fun backupIdempotencyTokenFromCaption(caption: String): String? =
    caption.substringAfterLast('\n').removeSuffix("\r").takeIf { BACKUP_MARKER.matches(it) }
