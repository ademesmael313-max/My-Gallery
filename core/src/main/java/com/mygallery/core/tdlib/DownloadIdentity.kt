package com.mygallery.core.tdlib

/** Both TDLib remote identifiers are opaque strings; neither is a native numeric file ID. */
fun isValidRemoteId(remoteFileId: String): Boolean =
    remoteFileId.isNotBlank() && remoteFileId == remoteFileId.trim()

fun isValidRemoteUniqueId(remoteUniqueId: String): Boolean =
    remoteUniqueId.isNotBlank() && remoteUniqueId == remoteUniqueId.trim()

/**
 * True when remote.id can be passed to this app's downloadFile flow. TDLib permits HTTP(S)
 * remote identifiers, but those files require updateFileGenerationStart/Stop callbacks which
 * this app does not implement; treating them as ordinary downloads would be unsafe.
 */
fun isDownloadableRemoteId(remoteFileId: String): Boolean {
    if (!isValidRemoteId(remoteFileId)) return false
    val scheme = remoteFileId.substringBefore(':', "")
    return !scheme.equals("http", ignoreCase = true) &&
        !scheme.equals("https", ignoreCase = true)
}

/** Matches the remote.id used by getRemoteFile without confusing it with unique_id. */
fun isExpectedRemoteFile(actualRemoteId: String, expectedRemoteId: String): Boolean =
    isValidRemoteId(expectedRemoteId) && actualRemoteId == expectedRemoteId

/** Matches the stable cross-user identity used to correlate gallery rows and old exports. */
fun isExpectedRemoteUniqueFile(actualUniqueId: String, expectedUniqueId: String): Boolean =
    isValidRemoteUniqueId(expectedUniqueId) && actualUniqueId == expectedUniqueId

/**
 * Returns true only for a nonblank remote.id rotation backed by the same stable unique_id and
 * an already verified exact gallery row. Callers must still check row-wide identity collisions;
 * this predicate is not permission to replace an arbitrary download target.
 */
fun isVerifiedRemoteIdRotation(
    cachedRemoteFileId: String,
    cachedRemoteUniqueId: String,
    observedRemoteFileId: String,
    observedRemoteUniqueId: String,
    exactGalleryRowIdentity: Boolean,
): Boolean = exactGalleryRowIdentity &&
    cachedRemoteFileId.isNotEmpty() && observedRemoteFileId.isNotEmpty() &&
    cachedRemoteFileId != observedRemoteFileId &&
    isValidRemoteId(cachedRemoteFileId) && isValidRemoteId(observedRemoteFileId) &&
    isValidRemoteUniqueId(cachedRemoteUniqueId) &&
    isExpectedRemoteUniqueFile(observedRemoteUniqueId, cachedRemoteUniqueId)

/**
 * Verifies a remote.id rotation for the same native download. TDLib can reuse a RemoteFile.id
 * while retaining the stable unique_id; the native ID must still be the one requested, and the
 * caller must separately verify the gallery row and all identity collisions.
 */
fun isVerifiedRemoteIdRotationForNativeFile(
    requestedNativeFileId: Int,
    downloadedNativeFileId: Int,
    cachedRemoteFileId: String,
    cachedRemoteUniqueId: String,
    observedRemoteFileId: String,
    observedRemoteUniqueId: String,
): Boolean = requestedNativeFileId > 0 && downloadedNativeFileId == requestedNativeFileId &&
    cachedRemoteFileId.isNotEmpty() && observedRemoteFileId.isNotEmpty() &&
    cachedRemoteFileId != observedRemoteFileId &&
    isValidRemoteId(cachedRemoteFileId) && isValidRemoteId(observedRemoteFileId) &&
    isValidRemoteUniqueId(cachedRemoteUniqueId) &&
    isExpectedRemoteUniqueFile(observedRemoteUniqueId, cachedRemoteUniqueId)

/** Verifies both parts of a TDLib RemoteFile response. */
fun isExpectedRemoteFile(
    actualRemoteId: String,
    expectedRemoteId: String,
    actualUniqueId: String,
    expectedUniqueId: String,
): Boolean = isExpectedRemoteFile(actualRemoteId, expectedRemoteId) &&
    isExpectedRemoteUniqueFile(actualUniqueId, expectedUniqueId)

private fun isAsciiDecimal(value: String): Boolean =
    value.isNotEmpty() && value.all { it in '0'..'9' }

private fun isPositiveDecimal(value: String): Boolean =
    isAsciiDecimal(value) && value.any { it != '0' }

/**
 * RemoteFile.unique_id is an opaque string, not a numeric Telegram identifier. In particular, a
 * fresh positive-native file may legitimately have an all-digit or signed-numeric unique ID.
 * Only blank or surrounding-whitespace values are malformed at this layer.
 */

/** True for the old v1 numeric compatibility shape; never proof of a downloadable identity. */
fun isLegacyNumericRemoteUniqueIdentity(nativeFileId: Int, remoteUniqueId: String): Boolean =
    nativeFileId == 0 && isPositiveDecimal(remoteUniqueId)

/** Validates a native ID and unique ID without deciding whether the native ID is persistent. */
fun isValidRemoteUniqueIdentity(nativeFileId: Int, remoteUniqueId: String): Boolean =
    nativeFileId >= 0 && isValidRemoteUniqueId(remoteUniqueId)

/** A positive process-local ID and a valid unique ID are only a matching pair. */
fun isPersistentRemoteUniqueIdentity(nativeFileId: Int, remoteUniqueId: String): Boolean =
    nativeFileId > 0 && isValidRemoteUniqueId(remoteUniqueId)

/** Validates the native ID and remote.id used to resolve a file. */
fun isValidRemoteFileIdentity(nativeFileId: Int, remoteFileId: String): Boolean =
    nativeFileId >= 0 && isValidRemoteId(remoteFileId)

/**
 * A positive process-local ID and valid remote.id form a persistent matching pair. Download
 * callers must separately require [isDownloadableRemoteId], since HTTP(S) remote IDs are valid
 * identities but need unsupported file-generation callbacks.
 */
fun isPersistentRemoteFileIdentity(nativeFileId: Int, remoteFileId: String): Boolean =
    nativeFileId > 0 && isValidRemoteId(remoteFileId)

/** The complete identity required for a gallery row: native, remote.id, and unique_id. */
fun isValidRemoteFileIdentity(
    nativeFileId: Int,
    remoteFileId: String,
    remoteUniqueId: String,
): Boolean = isValidRemoteFileIdentity(nativeFileId, remoteFileId) &&
    isValidRemoteUniqueId(remoteUniqueId)

fun isPersistentRemoteFileIdentity(
    nativeFileId: Int,
    remoteFileId: String,
    remoteUniqueId: String,
): Boolean = isPersistentRemoteFileIdentity(nativeFileId, remoteFileId) &&
    isValidRemoteUniqueId(remoteUniqueId)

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
