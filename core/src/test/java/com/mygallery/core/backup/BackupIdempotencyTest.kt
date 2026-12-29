package com.mygallery.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupIdempotencyTest {
    @Test
    fun `token is stable for a backup identity`() {
        val first = backupIdempotencyToken("backup-123")
        val second = backupIdempotencyToken("backup-123")

        assertEquals(first, second)
        assertTrue(first.startsWith("mygallery_"))
        assertEquals(42, first.length)
    }

    @Test
    fun `different backup identities have different tokens`() {
        assertTrue(backupIdempotencyToken("backup-1") != backupIdempotencyToken("backup-2"))
    }

    @Test
    fun `caption keeps the exact marker on its final line`() {
        val token = backupIdempotencyToken("backup-123")
        val caption = backupCaption("holiday photo.jpg", token)

        assertEquals("holiday photo.jpg\n$token", caption)
        assertEquals(token, backupIdempotencyTokenFromCaption(caption))
    }

    @Test
    fun `marker parser rejects embedded or malformed markers`() {
        val token = backupIdempotencyToken("backup-123")

        assertNull(backupIdempotencyTokenFromCaption("$token\nnot-the-final-line"))
        assertNull(backupIdempotencyTokenFromCaption("mygallery_not-a-token"))
        assertNull(backupIdempotencyTokenFromCaption("ordinary caption"))
    }
}
