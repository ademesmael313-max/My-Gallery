package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PortableArchiveIdentityTest {
    @Test
    fun `v1 single remote value restores as unique id and v2 preserves both identities`() {
        val bytes = pngBytes()
        val item = photo("legacy", bytes).copy(
            remoteUniqueId = "legacy-unique",
            remoteFileId = "",
            thumbnailRemoteUniqueId = "",
            thumbnailRemoteFileId = "",
        )
        val media = PortableMedia(item, bytes, PortableArchiveCodec.sha256(bytes))
        val items = listOf(media)
        val albums = emptyList<GalleryAlbum>()
        val legacy = PortableArchive(
            archiveId = legacyArchiveId(items, albums),
            createdAt = 1L,
            items = items,
            albums = albums,
        )

        val restored = PortableArchiveCodec.read(
            ByteArrayInputStream(writeLegacy(legacy)),
        )

        assertEquals(legacy.archiveId, restored.archiveId)
        assertEquals("legacy-unique", restored.items.single().item.remoteUniqueId)
        assertEquals("", restored.items.single().item.remoteFileId)
        assertEquals("", restored.items.single().item.thumbnailRemoteUniqueId)
        assertEquals("", restored.items.single().item.thumbnailRemoteFileId)
        assertTrue(bytes.contentEquals(restored.items.single().bytes))

        val current = PortableArchive(
            archiveId = PortableArchiveCodec.archiveId(restored.items, restored.albums),
            createdAt = restored.createdAt,
            items = restored.items,
            albums = restored.albums,
        )
        val output = ByteArrayOutputStream()
        PortableArchiveCodec.write(current, output)
        val currentRestored = PortableArchiveCodec.read(ByteArrayInputStream(output.toByteArray()))
        assertEquals("legacy-unique", currentRestored.items.single().item.remoteUniqueId)
        assertEquals("", currentRestored.items.single().item.remoteFileId)
    }

    @Test
    fun `v2 round trip keeps full and thumbnail remote ids distinct from unique ids`() {
        val bytes = pngBytes()
        val item = photo("current", bytes).copy(
            remoteUniqueId = "full-unique",
            remoteFileId = "full-remote-id",
            thumbnailRemoteUniqueId = "thumbnail-unique",
            thumbnailRemoteFileId = "thumbnail-remote-id",
        )
        val media = PortableMedia(item, bytes, PortableArchiveCodec.sha256(bytes))
        val items = listOf(media)
        val albums = emptyList<GalleryAlbum>()
        val archive = PortableArchive(
            archiveId = PortableArchiveCodec.archiveId(items, albums),
            createdAt = 1L,
            items = items,
            albums = albums,
        )
        val output = ByteArrayOutputStream()

        PortableArchiveCodec.write(archive, output)
        val restored = PortableArchiveCodec.read(ByteArrayInputStream(output.toByteArray()))

        assertEquals("full-unique", restored.items.single().item.remoteUniqueId)
        assertEquals("full-remote-id", restored.items.single().item.remoteFileId)
        assertEquals("thumbnail-unique", restored.items.single().item.thumbnailRemoteUniqueId)
        assertEquals("thumbnail-remote-id", restored.items.single().item.thumbnailRemoteFileId)
    }

    @Test
    fun `portable identities reject a missing matching key and malformed legacy values`() {
        val bytes = pngBytes()
        val remoteOnly = photo("remote-only", bytes).copy(
            remoteUniqueId = "",
            remoteFileId = "remote-without-unique",
        )
        val remoteOnlyMedia = PortableMedia(
            remoteOnly,
            bytes,
            PortableArchiveCodec.sha256(bytes),
        )
        val remoteOnlyItems = listOf(remoteOnlyMedia)
        val remoteOnlyArchive = PortableArchive(
            archiveId = PortableArchiveCodec.archiveId(remoteOnlyItems, emptyList()),
            createdAt = 1L,
            items = remoteOnlyItems,
            albums = emptyList(),
        )
        val writeError = runCatching {
            PortableArchiveCodec.write(remoteOnlyArchive, ByteArrayOutputStream())
        }.exceptionOrNull()
        assertTrue(writeError is IllegalArgumentException)

        val malformed = photo("malformed", bytes).copy(remoteUniqueId = " bad ")
        val malformedMedia = PortableMedia(malformed, bytes, PortableArchiveCodec.sha256(bytes))
        val malformedItems = listOf(malformedMedia)
        val malformedArchive = PortableArchive(
            archiveId = legacyArchiveId(malformedItems, emptyList()),
            createdAt = 1L,
            items = malformedItems,
            albums = emptyList(),
        )
        val readError = runCatching {
            PortableArchiveCodec.read(ByteArrayInputStream(writeLegacy(malformedArchive)))
        }.exceptionOrNull()
        assertTrue(readError is IllegalArgumentException)
    }

    private fun photo(id: String, bytes: ByteArray) = MediaItem(
        id = id,
        chatId = -100L,
        messageId = 1L,
        takenAt = 1_000L,
        width = 1,
        height = 1,
        localPath = null,
        remoteUniqueId = "remote-$id",
        tdlibFileId = 1,
        mimeType = "image/png",
        byteCount = bytes.size.toLong(),
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.DOWNLOADED,
        caption = "caption $id",
    )

    private fun pngBytes(): ByteArray {
        val signature = byteArrayOf(
            0x89.toByte(), 0x50.toByte(), 0x4e.toByte(), 0x47.toByte(),
            0x0d.toByte(), 0x0a.toByte(), 0x1a.toByte(), 0x0a.toByte(),
        )
        return signature + ByteArray(32) { (it + 1).toByte() }
    }

    /** Uses the production legacy digest without making its version-specific helper public. */
    private fun legacyArchiveId(items: List<PortableMedia>, albums: List<GalleryAlbum>): String {
        val method = PortableArchiveCodec::class.java.declaredMethods.single {
            it.name == "archiveIdForVersion"
        }
        method.isAccessible = true
        return method.invoke(PortableArchiveCodec, items, albums, 1) as String
    }

    /** Writes the actual v1 layout: one remote string and no thumbnail identity fields. */
    private fun writeLegacy(archive: PortableArchive): ByteArray {
        val manifest = ByteArrayOutputStream()
        DataOutputStream(manifest).use { output ->
            output.writeInt(0x4d594731)
            output.writeInt(1)
            writeString(output, archive.archiveId)
            output.writeLong(archive.createdAt)
            output.writeInt(archive.items.size)
            output.writeInt(archive.albums.size)
            archive.items.forEach { media ->
                val item = media.item
                writeString(output, item.id)
                output.writeLong(item.chatId)
                output.writeLong(item.messageId)
                output.writeLong(item.takenAt)
                output.writeInt(item.width)
                output.writeInt(item.height)
                writeString(output, item.remoteUniqueId)
                writeString(output, item.mimeType)
                output.writeLong(item.byteCount)
                writeString(output, item.kind.name)
                writeString(output, item.caption)
                output.writeLong(item.albumId)
                output.writeLong(item.editDate)
                output.writeLong(item.capsuleUntil)
                writeString(output, item.fileName)
                output.writeBoolean(item.isCompressedPhoto)
                output.writeBoolean(item.isFavorite)
                writeString(output, item.minithumbnail)
                output.writeInt(item.minithumbnailWidth)
                output.writeInt(item.minithumbnailHeight)
                writeString(output, item.smartLabels.joinToString("\n"))
                writeString(output, item.smartText)
                writeString(output, media.sha256)
                output.writeInt(media.bytes.size)
            }
            archive.albums.forEach { album ->
                writeString(output, album.id)
                writeString(output, album.title)
                output.writeBoolean(album.automatic)
                output.writeInt(album.itemIds.size)
                album.itemIds.forEach { writeString(output, it) }
            }
        }
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.bin"))
            zip.write(manifest.toByteArray())
            zip.closeEntry()
            archive.items.forEachIndexed { index, media ->
                zip.putNextEntry(ZipEntry("media/$index"))
                zip.write(media.bytes)
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun writeString(output: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        output.writeInt(bytes.size)
        output.write(bytes)
    }
}
