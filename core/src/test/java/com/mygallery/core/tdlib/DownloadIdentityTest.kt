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
    fun `legacy numeric identity requires the exact old shape`() {
        assertTrue(isLegacyNumericRemoteFileIdentity(0, "7"))
        assertTrue(isLegacyNumericRemoteFileIdentity(0, "7".repeat(100)))
        assertFalse(isLegacyNumericRemoteFileIdentity(7, "7"))
        assertFalse(isLegacyNumericRemoteFileIdentity(0, "persistent-file-id"))
        assertFalse(isLegacyNumericRemoteFileIdentity(0, ""))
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
    fun `remote unique ids remain opaque while native identities must be positive`() {
        assertFalse(isValidRemoteUniqueId(""))
        assertFalse(isValidRemoteUniqueId("   "))
        assertFalse(isValidRemoteUniqueId(" 7"))
        assertTrue(isValidRemoteUniqueId("0"))
        assertTrue(isValidRemoteUniqueId("-7"))
        assertTrue(isValidRemoteUniqueId("+7"))
        assertFalse(isLegacyNumericRemoteFileIdentity(0, "+7"))
        assertFalse(isLegacyNumericRemoteFileIdentity(0, "0"))
        assertFalse(isLegacyNumericRemoteFileIdentity(0, "-7"))
        assertFalse(isPersistentRemoteFileIdentity(-1, "persistent-file-id"))
        assertFalse(isPersistentRemoteFileIdentity(0, "0"))
        assertFalse(isPersistentRemoteFileIdentity(0, "persistent-file-id"))
        assertTrue(isValidRemoteFileIdentity(0, "persistent-file-id"))
        assertFalse(isValidRemoteFileIdentity(0, ""))
        assertTrue(isPersistentRemoteFileIdentity(7, "7"))
        assertTrue(isPersistentRemoteFileIdentity(7, "-7"))
        assertTrue(isPersistentRemoteFileIdentity(7, "0".repeat(100)))
    }
}
