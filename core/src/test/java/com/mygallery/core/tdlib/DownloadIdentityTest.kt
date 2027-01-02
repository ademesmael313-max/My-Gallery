package com.mygallery.core.tdlib

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadIdentityTest {
    @Test
    fun `matching nonempty unique ids are accepted`() {
        assertTrue(isExpectedRemoteFile("persistent-file-id", "persistent-file-id"))
        assertTrue(isExpectedRemoteFile("7", "7"))
        assertTrue(isExpectedRemoteFile("-7", "-7"))
    }

    @Test
    fun `different or missing unique ids are rejected`() {
        assertFalse(isExpectedRemoteFile("other-file", "expected-file"))
        assertFalse(isExpectedRemoteFile("expected-file", ""))
        assertFalse(isExpectedRemoteFile("", "expected-file"))
    }

    @Test
    fun `remote id and unique id are verified independently`() {
        assertTrue(isExpectedRemoteFile("remote-id", "remote-id", "unique-id", "unique-id"))
        assertFalse(isExpectedRemoteFile("remote-id", "other-remote", "unique-id", "unique-id"))
        assertFalse(isExpectedRemoteFile("remote-id", "remote-id", "unique-id", "other-unique"))
        assertTrue(isPersistentRemoteFileIdentity(7, "remote-id", "unique-id"))
        assertFalse(isPersistentRemoteFileIdentity(7, "remote-id", ""))
        assertFalse(isPersistentRemoteFileIdentity(7, "", "unique-id"))
        assertTrue(isValidRemoteId("123"))
        assertTrue(isValidRemoteUniqueId("123"))
    }

    @Test
    fun `URL remote ids remain valid identities but are not download targets`() {
        assertTrue(isValidRemoteId("https://example.test/photo.jpg"))
        assertFalse(isDownloadableRemoteId("https://example.test/photo.jpg"))
        assertFalse(isDownloadableRemoteId("HTTP://example.test/photo.jpg"))
        assertFalse(isDownloadableRemoteId(""))
        assertFalse(isDownloadableRemoteId(" remote-id "))
        assertTrue(isDownloadableRemoteId("remote-id"))
    }

    @Test
    fun `legacy numeric identity requires the exact old shape`() {
        assertTrue(isLegacyNumericRemoteUniqueIdentity(0, "7"))
        assertTrue(isLegacyNumericRemoteUniqueIdentity(0, "7".repeat(100)))
        assertFalse(isLegacyNumericRemoteUniqueIdentity(7, "7"))
        assertFalse(isLegacyNumericRemoteUniqueIdentity(0, "persistent-file-id"))
        assertFalse(isLegacyNumericRemoteUniqueIdentity(0, ""))
    }

    @Test
    fun `full and thumbnail matches must resolve to the same gallery row`() {
        validateFileIdentityMatches("row-a", "row-a", null)
        validateFileIdentityMatches(null, "row-b", null)
        val error = runCatching {
            validateFileIdentityMatches("row-a", "row-b", null)
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `an expected row rejects a match owned by another row`() {
        validateFileIdentityMatches("row-a", null, "row-a")
        val fullMismatch = runCatching {
            validateFileIdentityMatches("row-b", null, "row-a")
        }.exceptionOrNull()
        val thumbnailMismatch = runCatching {
            validateFileIdentityMatches(null, "row-b", "row-a")
        }.exceptionOrNull()

        assertTrue(fullMismatch is IllegalArgumentException)
        assertTrue(thumbnailMismatch is IllegalArgumentException)
    }

    @Test
    fun `remote id rotation requires stable identity and an exact row`() {
        assertTrue(
            isVerifiedRemoteIdRotation(
                "remote-old",
                "unique-7",
                "remote-new",
                "unique-7",
                exactGalleryRowIdentity = true,
            ),
        )
        assertFalse(
            isVerifiedRemoteIdRotation(
                "remote-old",
                "unique-7",
                "remote-new",
                "unique-other",
                exactGalleryRowIdentity = true,
            ),
        )
        assertFalse(
            isVerifiedRemoteIdRotation(
                "remote-old",
                "unique-7",
                "remote-new",
                "unique-7",
                exactGalleryRowIdentity = false,
            ),
        )
        assertFalse(
            isVerifiedRemoteIdRotation("", "unique-7", "remote-new", "unique-7", true),
        )
        assertFalse(
            isVerifiedRemoteIdRotation("remote-old", "unique-7", "", "unique-7", true),
        )
    }

    @Test
    fun `remote id changes during a download require the same native file and unique id`() {
        assertTrue(
            isVerifiedRemoteIdRotationForNativeFile(
                requestedNativeFileId = 7,
                downloadedNativeFileId = 7,
                cachedRemoteFileId = "remote-old",
                cachedRemoteUniqueId = "unique-7",
                observedRemoteFileId = "remote-new",
                observedRemoteUniqueId = "unique-7",
            ),
        )
        assertFalse(
            isVerifiedRemoteIdRotationForNativeFile(
                requestedNativeFileId = 7,
                downloadedNativeFileId = 8,
                cachedRemoteFileId = "remote-old",
                cachedRemoteUniqueId = "unique-7",
                observedRemoteFileId = "remote-new",
                observedRemoteUniqueId = "unique-7",
            ),
        )
        assertFalse(
            isVerifiedRemoteIdRotationForNativeFile(
                requestedNativeFileId = 7,
                downloadedNativeFileId = 7,
                cachedRemoteFileId = "remote-old",
                cachedRemoteUniqueId = "unique-7",
                observedRemoteFileId = "remote-new",
                observedRemoteUniqueId = "unique-other",
            ),
        )
    }

    @Test
    fun `rotated identities cannot make full and thumbnail rows ambiguous`() {
        validateFileIdentityMatches("row-a", "row-a", "row-a")
        val collision = runCatching {
            validateFileIdentityMatches("row-a", "row-b", "row-a")
        }.exceptionOrNull()
        assertTrue(collision is IllegalArgumentException)
    }

    @Test
    fun `remote unique ids remain opaque while native identities must be positive`() {
        assertFalse(isValidRemoteUniqueId(""))
        assertFalse(isValidRemoteUniqueId("   "))
        assertFalse(isValidRemoteUniqueId(" 7"))
        assertTrue(isValidRemoteUniqueId("0"))
        assertTrue(isValidRemoteUniqueId("-7"))
        assertTrue(isValidRemoteUniqueId("+7"))
        assertFalse(isLegacyNumericRemoteUniqueIdentity(0, "+7"))
        assertFalse(isLegacyNumericRemoteUniqueIdentity(0, "0"))
        assertFalse(isLegacyNumericRemoteUniqueIdentity(0, "-7"))
        assertFalse(isPersistentRemoteUniqueIdentity(-1, "persistent-file-id"))
        assertFalse(isPersistentRemoteUniqueIdentity(0, "0"))
        assertFalse(isPersistentRemoteUniqueIdentity(0, "persistent-file-id"))
        assertTrue(isValidRemoteUniqueIdentity(0, "persistent-file-id"))
        assertFalse(isValidRemoteUniqueIdentity(0, ""))
        assertTrue(isPersistentRemoteUniqueIdentity(7, "7"))
        assertTrue(isPersistentRemoteUniqueIdentity(7, "-7"))
        assertTrue(isPersistentRemoteUniqueIdentity(7, "0".repeat(100)))
    }
}
