package com.mygallery.data.local

import com.mygallery.core.backup.BackupState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupItemEntityTest {
    @Test
    fun `maps durable recovery identity and pause-independent attempt state`() {
        val entity = BackupItemEntity(
            id = "backup-1",
            sourceUri = "content://photo/1",
            sourcePath = null,
            stagedPath = null,
            fileName = "photo.jpg",
            remoteUniqueId = "unique-7",
            remoteFileId = "remote-7",
            createdAt = 10L,
            updatedAt = 20L,
            idempotencyToken = "mygallery_0123456789abcdef0123456789abcdef",
            sendAttempted = true,
        )

        val item = entity.toBackupItem()

        assertEquals(entity.idempotencyToken, item.idempotencyToken)
        assertEquals("unique-7", item.remoteUniqueId)
        assertEquals("remote-7", item.remoteFileId)
        assertEquals(BackupState.PENDING, item.state)
        assertTrue(entity.sendAttempted)
    }
}
