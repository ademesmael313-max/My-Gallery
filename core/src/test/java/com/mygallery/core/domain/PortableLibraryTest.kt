package com.mygallery.core.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class PortableLibraryTest {
    @Test
    fun `archive round trip preserves actual bytes favorites capsule and custom albums`() {
        val bytes = pngBytes()
        val media = PortableMedia(photo("one", bytes).copy(isFavorite = true, capsuleUntil = 5_000L), bytes, PortableArchiveCodec.sha256(bytes))
        val albums = listOf(GalleryAlbum("custom:one", "One", listOf("one")))
        val archive = archive(listOf(media), albums)
        val output = ByteArrayOutputStream()

        PortableArchiveCodec.write(archive, output)
        val restored = PortableArchiveCodec.read(ByteArrayInputStream(output.toByteArray()))

        assertEquals(archive.archiveId, restored.archiveId)
        assertArrayEquals(bytes, restored.items.single().bytes)
        assertTrue(restored.items.single().item.isFavorite)
        assertEquals(5_000L, restored.items.single().item.capsuleUntil)
        assertEquals(albums, restored.albums)
    }

    @Test
    fun `writer rejects a hash that does not match actual bytes`() {
        val bytes = pngBytes()
        val media = PortableMedia(photo("one", bytes), bytes, "0".repeat(64))
        val albums = emptyList<GalleryAlbum>()
        val archive = PortableArchive(
            archiveId = PortableArchiveCodec.archiveId(listOf(media), albums),
            createdAt = 1L,
            items = listOf(media),
            albums = albums,
        )

        expectInvalid { PortableArchiveCodec.write(archive, ByteArrayOutputStream()) }
    }

    @Test
    fun `reader rejects a tampered media entry before returning bytes`() {
        val bytes = pngBytes()
        val media = PortableMedia(photo("one", bytes), bytes, PortableArchiveCodec.sha256(bytes))
        val valid = write(archive(listOf(media), emptyList()))
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(valid)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        val tampered = entries.getValue("media/0").copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xff).toByte()
        entries["media/0"] = tampered
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(content)
                zip.closeEntry()
            }
        }

        expectInvalid { PortableArchiveCodec.read(ByteArrayInputStream(output.toByteArray())) }
    }

    @Test
    fun `reader enforces compressed and uncompressed bounds`() {
        val bytes = pngBytes()
        val media = PortableMedia(photo("one", bytes), bytes, PortableArchiveCodec.sha256(bytes))
        val valid = write(archive(listOf(media), emptyList()))

        expectInvalid {
            PortableArchiveCodec.read(ByteArrayInputStream(valid), maxUncompressedBytes = 16L)
        }
        expectInvalid {
            PortableArchiveCodec.read(ByteArrayInputStream(valid), maxCompressedBytes = 16L)
        }
        expectInvalid { PortableArchiveCodec.read(ByteArrayInputStream(byteArrayOf(1, 2, 3))) }
    }

    @Test
    fun `archive identity and SHA-256 cover actual content metadata`() {
        val bytes = pngBytes()
        val hash = PortableArchiveCodec.sha256(bytes)
        val zeroSize = photo("one", bytes).copy(byteCount = 0L)
        val actualSize = zeroSize.copy(byteCount = bytes.size.toLong())
        val zeroMedia = PortableMedia(zeroSize, bytes, hash)
        val actualMedia = PortableMedia(actualSize, bytes, hash)

        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            PortableArchiveCodec.sha256("abc".toByteArray()),
        )
        assertTrue(
            PortableArchiveCodec.archiveId(listOf(zeroMedia), emptyList()) !=
                PortableArchiveCodec.archiveId(listOf(actualMedia), emptyList()),
        )
    }

    @Test
    fun `caption marker is strict and ignores ordinary saved documents`() {
        val reference = PortableArchiveReference("a".repeat(64), "b".repeat(64))
        val caption = PortableArchiveCodec.caption(reference.archiveId, reference.sha256)

        assertEquals(reference, PortableArchiveCodec.parseCaption(caption))
        assertNull(PortableArchiveCodec.parseCaption("an ordinary saved document"))
        assertNull(PortableArchiveCodec.parseCaption("$caption:extra"))
    }

    private fun archive(items: List<PortableMedia>, albums: List<GalleryAlbum>) = PortableArchive(
        archiveId = PortableArchiveCodec.archiveId(items, albums),
        createdAt = 1_234L,
        items = items,
        albums = albums,
    )

    private fun write(archive: PortableArchive): ByteArray {
        val output = ByteArrayOutputStream()
        PortableArchiveCodec.write(archive, output)
        return output.toByteArray()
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

    private fun expectInvalid(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected invalid archive input to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected fail-closed behavior.
        }
    }
}
