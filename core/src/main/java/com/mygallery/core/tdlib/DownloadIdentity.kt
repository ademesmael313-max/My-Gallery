package com.mygallery.core.tdlib

/** A gallery download is accepted only when both persistent file identities are present and equal. */
fun isExpectedRemoteFile(actualUniqueId: String, expectedUniqueId: String): Boolean =
    isValidRemoteUniqueId(expectedUniqueId) && actualUniqueId == expectedUniqueId

private fun isAsciiDecimal(value: String): Boolean =
    value.isNotEmpty() && value.all { it in '0'..'9' }

private fun isPositiveDecimal(value: String): Boolean =
    isAsciiDecimal(value) && value.any { it != '0' }

/**
 * RemoteFile.unique_id is an opaque string, not a numeric Telegram identifier. In particular, a
 * fresh positive-native file may legitimately have an all-digit or signed-numeric unique ID.
 * Only blank or surrounding-whitespace values are malformed at this layer.
 */
fun isValidRemoteUniqueId(remoteFileId: String): Boolean =
    remoteFileId.isNotBlank() && remoteFileId == remoteFileId.trim()

/** True for the exact legacy shape: no native ID and an arbitrary-length positive decimal ID. */
fun isLegacyNumericRemoteFileIdentity(nativeFileId: Int, remoteFileId: String): Boolean =
    nativeFileId == 0 && isPositiveDecimal(remoteFileId)

/** Validates the native/RemoteFile pair without deciding whether it is persistent or legacy. */
fun isValidRemoteFileIdentity(nativeFileId: Int, remoteFileId: String): Boolean =
    nativeFileId >= 0 && isValidRemoteUniqueId(remoteFileId)

/** A positive process-local ID and valid remote ID; zero native IDs must first be resolved. */
fun isPersistentRemoteFileIdentity(nativeFileId: Int, remoteFileId: String): Boolean =
    nativeFileId > 0 && isValidRemoteUniqueId(remoteFileId)

/** A file update must resolve to one gallery row and, when supplied, that exact expected row. */
fun validateFileIdentityMatches(
    fullMatchId: String?,
    thumbnailMatchId: String?,
    expectedItemId: String?,
) {
    if (expectedItemId != null) {
        require(fullMatchId == null || fullMatchId == expectedItemId) {
            "The full-file identity belongs to a different gallery row."
        }
        require(thumbnailMatchId == null || thumbnailMatchId == expectedItemId) {
            "The thumbnail identity belongs to a different gallery row."
        }
    }
    require(fullMatchId == null || thumbnailMatchId == null || fullMatchId == thumbnailMatchId) {
        "The full-file and thumbnail identities belong to different gallery rows."
    }
}
