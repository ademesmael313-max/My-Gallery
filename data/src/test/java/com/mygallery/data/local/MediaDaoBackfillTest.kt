package com.mygallery.data.local

import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaDaoBackfillTest {
    private val persistentMessageId = 1_048_576L

    @Test
    fun `one verified synced identity supplies the remote id`() {
        val backup = backup()
        val rows = listOf(
            row("channel-a", remoteId = "remote-7"),
            row("channel-b", remoteId = "remote-7"),
        )

        assertEquals("remote-7", verifiedBackupRemoteId(backup, rows))
    }

    @Test
    fun `conflicting or malformed evidence never selects a download id`() {
        val backup = backup()
        assertNull(
            verifiedBackupRemoteId(
                backup,
                listOf(row("a", remoteId = "remote-a"), row("b", remoteId = "remote-b")),
            ),
        )
        assertNull(
            verifiedBackupRemoteId(
                backup,
                listOf(row("a", remoteId = "remote-a"), row("b", remoteId = " bad ")),
            ),
        )
        assertNull(verifiedBackupRemoteId(backup, listOf(row("blank", remoteId = ""))))
        assertNull(
            verifiedBackupRemoteId(
                backup,
                listOf(row("valid", remoteId = "remote-7"), row("blank", remoteId = "")),
            ),
        )
        assertNull(
            verifiedBackupRemoteId(
                backup,
                listOf(row("legacy", remoteUniqueId = "7", remoteId = "remote-7", nativeId = 0)),
            ),
        )
    }

    @Test
    fun `local partial and different message identities are not backfill evidence`() {
        val backup = backup()
        val rows = listOf(
            row("local", remoteId = "remote-local", local = true),
            row(id = "portable:row", remoteId = "remote-portable"),
            row("partial", remoteId = "remote-partial", chatId = 0L),
            row("temporary", remoteId = "remote-temporary", messageId = 42L),
            row("other-message", remoteId = "remote-other", messageId = persistentMessageId * 2),
        )

        assertNull(verifiedBackupRemoteId(backup, rows))
        assertEquals(
            "remote-7",
            verifiedBackupRemoteId(backup, rows + row("valid", remoteId = "remote-7")),
        )
    }

    @Test
    fun `malformed backup identity and changed candidate are rejected`() {
        assertNull(verifiedBackupRemoteId(backup(remoteUniqueId = " unique-7 "), listOf(row())))
        assertNull(verifiedBackupRemoteId(backup(messageId = 42L), listOf(row())))
        assertNull(verifiedBackupRemoteId(backup(), listOf(row(remoteUniqueId = "unique-other"))))
        assertNull(
            verifiedBackupRemoteId(
                backup(),
                listOf(row(remoteId = "https://example.test/photo.jpg")),
            ),
        )
    }

    private fun backup(
        remoteUniqueId: String = "unique-7",
        messageId: Long = persistentMessageId,
    ) = BackupItemEntity(
        id = "backup-7",
        sourceUri = "content://photo/7",
        sourcePath = null,
        stagedPath = null,
        fileName = "photo.jpg",
        remoteMessageId = messageId,
        remoteUniqueId = remoteUniqueId,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun row(
        id: String = "channel",
        remoteUniqueId: String = "unique-7",
        remoteId: String = "remote-7",
        chatId: Long = -100L,
        messageId: Long = persistentMessageId,
        local: Boolean = false,
        nativeId: Int = 7,
    ) = MediaItemEntity(
        id = id,
        chatId = chatId,
        messageId = messageId,
        takenAt = 1L,
        width = 1,
        height = 1,
        localPath = null,
        remoteUniqueId = remoteUniqueId,
        remoteFileId = remoteId,
        tdlibFileId = nativeId,
        mimeType = "image/jpeg",
        byteCount = 1L,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
        isLocalCopy = local,
    )
}
