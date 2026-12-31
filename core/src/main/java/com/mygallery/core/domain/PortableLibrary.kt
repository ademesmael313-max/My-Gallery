package com.mygallery.core.domain

import com.mygallery.core.tdlib.isValidRemoteId
import com.mygallery.core.tdlib.isValidRemoteUniqueId
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One photo and its original bytes in a portable archive. */
data class PortableMedia(
    val item: MediaItem,
    val bytes: ByteArray,
    val sha256: String,
)

data class PortableArchive(
    val archiveId: String,
    val createdAt: Long,
    val items: List<PortableMedia>,
    val albums: List<GalleryAlbum>,
)

data class PortableArchiveReference(
    val archiveId: String,
    val sha256: String,
)

private data class PendingPortableMedia(
    val item: MediaItem,
    val size: Int,
    val sha256: String,
)

private data class ParsedPortableManifest(
    val archiveId: String,
    val createdAt: Long,
    val items: List<PendingPortableMedia>,
    val albums: List<GalleryAlbum>,
    val version: Int,
)

/**
 * Versioned, dependency-free ZIP format. The manifest is written first and every media entry is
 * named by its manifest index, never by an untrusted path. Extraction is bounded and authenticated
 * by SHA-256 before a caller can import any bytes.
 */
object PortableArchiveCodec {
    const val CAPTION_PREFIX = "MY_GALLERY_PORTABLE:"
    const val DEFAULT_MAX_ARCHIVE_BYTES: Long = 64L * 1024L * 1024L
    const val DEFAULT_MAX_UNCOMPRESSED_BYTES: Long = 512L * 1024L * 1024L

    private const val MAGIC = 0x4d594731 // MYG1
    private const val LEGACY_VERSION = 1
    private const val VERSION = 2
    private const val MAX_MANIFEST_BYTES = 16L * 1024L * 1024L
    private const val MAX_STRING_BYTES = 1024L * 1024L
    private const val MAX_ITEMS = 5_000
    private const val MAX_ALBUMS = 2_000
    private val hashRegex = Regex("[a-f0-9]{64}")

    fun write(archive: PortableArchive, output: OutputStream, requireImageBytes: Boolean = true) {
        require(archive.items.size <= MAX_ITEMS)
        require(archive.albums.size <= MAX_ALBUMS)
        require(archive.archiveId.matches(hashRegex)) { "Invalid portable archive ID." }
        require(archive.items.map { it.item.id }.distinct().size == archive.items.size) {
            "Portable archive item IDs must be unique."
        }
        require(archive.archiveId == archiveId(archive.items, archive.albums)) {
            "Portable archive ID does not match its contents."
        }
        require(archive.createdAt >= 0L) { "Portable archive creation time cannot be negative." }
        require(archive.albums.map { it.id }.distinct().size == archive.albums.size) {
            "Portable album IDs must be unique."
        }
        archive.items.forEach { media ->
            require(media.bytes.isNotEmpty()) { "Portable photo bytes cannot be empty." }
            require(media.sha256 == sha256(media.bytes)) { "Photo hash does not match its bytes." }
            require(!requireImageBytes || isUsableImageBytes(media.bytes)) {
                "Portable entry is not a usable image."
            }
            require(media.item.byteCount >= 0L &&
                (media.item.byteCount == 0L || media.item.byteCount == media.bytes.size.toLong())) {
                "Photo metadata size does not match its bytes."
            }
            require(media.item.width >= 0 && media.item.height >= 0 &&
                media.item.minithumbnailWidth >= 0 && media.item.minithumbnailHeight >= 0 &&
                media.item.capsuleUntil >= 0L) {
                "Portable photo dimensions and capsule date must be non-negative."
            }
            require(!media.item.isLocked && media.item.trashedAt == 0L) {
                "Locked or trashed photos cannot be exported."
            }
            validatePortableIdentities(media.item, VERSION)
        }
        validateAlbumReferences(archive.items.map { it.item.id }, archive.albums)
        val manifest = manifestBytes(archive)
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.bin"))
            zip.write(manifest)
            zip.closeEntry()
            archive.items.forEachIndexed { index, media ->
                zip.putNextEntry(ZipEntry("media/$index"))
                zip.write(media.bytes)
                zip.closeEntry()
            }
        }
    }

    fun read(
        input: InputStream,
        maxUncompressedBytes: Long = DEFAULT_MAX_UNCOMPRESSED_BYTES,
        maxCompressedBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
        requireImageBytes: Boolean = true,
    ): PortableArchive {
        require(maxUncompressedBytes > 0L && maxCompressedBytes > 0L)
        val counting = CountingInputStream(input, maxCompressedBytes)
        val archive = try {
            ZipInputStream(counting).use { zip ->
                val manifestEntry = zip.nextEntry ?: throw IllegalArgumentException("Archive is empty.")
                require(manifestEntry.name == "manifest.bin") { "Archive manifest is missing." }
                val manifest = readBoundedEntry(zip, minOf(MAX_MANIFEST_BYTES, maxUncompressedBytes))
                val parsed = parseManifest(manifest)
                var required = manifest.size.toLong()
                parsed.items.forEach { media ->
                    required = Math.addExact(required, media.size.toLong())
                    require(required <= maxUncompressedBytes) { "Archive is too large." }
                }
                val mediaBytes = arrayOfNulls<ByteArray>(parsed.items.size)
                var consumed = manifest.size.toLong()
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(!entry.isDirectory) { "Archive directories are not supported." }
                    val match = Regex("media/(\\d+)").matchEntire(entry.name)
                        ?: throw IllegalArgumentException("Unexpected archive entry.")
                    val index = match.groupValues[1].toIntOrNull()
                        ?: throw IllegalArgumentException("Invalid archive entry index.")
                    require(index in parsed.items.indices && mediaBytes[index] == null) {
                        "Duplicate or invalid archive entry."
                    }
                    val expectedSize = parsed.items[index].size
                    require(expectedSize.toLong() <= maxUncompressedBytes - consumed) {
                        "Archive exceeds the extraction limit."
                    }
                    mediaBytes[index] = readExactEntry(zip, expectedSize)
                    consumed += expectedSize
                }
                require(consumed == required && mediaBytes.all { it != null }) {
                    "Archive is missing photo bytes."
                }
                val verifiedItems = parsed.items.mapIndexed { index, media ->
                    val bytes = mediaBytes[index]!!
                    require(bytes.size == media.size && sha256(bytes) == media.sha256) {
                        "Photo integrity verification failed."
                    }
                    require(!requireImageBytes || isUsableImageBytes(bytes)) {
                        "Portable entry is not a usable image."
                    }
                    PortableMedia(media.item, bytes, media.sha256)
                }
                // Authenticate the manifest's original byte counts before normalizing them to
                // the actual entry sizes for the caller.
                require(archiveIdForVersion(verifiedItems, parsed.albums, parsed.version) == parsed.archiveId) {
                    "Portable archive ID does not match its contents."
                }
                // Keep the manifest's byte count (zero is allowed for an unknown source size)
                // so archiveId(restored.items, restored.albums) remains stable.
                PortableArchive(parsed.archiveId, parsed.createdAt, verifiedItems, parsed.albums)
            }
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Malformed portable archive.", error)
        }
        require(counting.count <= maxCompressedBytes) { "Compressed archive is too large." }
        return archive
    }

    fun read(
        file: File,
        maxUncompressedBytes: Long = DEFAULT_MAX_UNCOMPRESSED_BYTES,
        maxCompressedBytes: Long = DEFAULT_MAX_ARCHIVE_BYTES,
        requireImageBytes: Boolean = true,
    ): PortableArchive {
        require(file.isFile && file.length() > 0L) { "Portable archive is not a readable file." }
        require(file.length() <= maxCompressedBytes) { "Compressed archive is too large." }
        return file.inputStream().use { input ->
            read(input, maxUncompressedBytes, maxCompressedBytes, requireImageBytes)
        }
    }

    fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return hex(digest.digest())
    }

    /** Recognizes the image containers supported by the gallery without trusting a file extension. */
    fun isUsableImageBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        fun ascii(offset: Int, value: String): Boolean =
            value.indices.all { index -> bytes[offset + index].toInt() and 0xff == value[index].code }
        return when {
            bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte() -> true
            ascii(0, "\u0089PNG\r\n\u001a\n") -> true
            ascii(0, "GIF87a") || ascii(0, "GIF89a") -> true
            ascii(0, "RIFF") && ascii(8, "WEBP") -> true
            ascii(0, "BM") -> true
            ascii(4, "ftyp") && listOf("heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1", "avif", "avis").any {
                ascii(8, it)
            } -> true
            else -> false
        }
    }

    /** Content-addressed identity makes repeated exports of the same library idempotent. */
    fun archiveId(items: List<PortableMedia>, albums: List<GalleryAlbum>): String =
        archiveIdForVersion(items, albums, VERSION)

    /** V1 archives did not authenticate remote identifiers; retain their original digest. */
    private fun archiveIdForVersion(
        items: List<PortableMedia>,
        albums: List<GalleryAlbum>,
        version: Int,
    ): String {
        require(items.map { it.item.id }.distinct().size == items.size)
        require(version == LEGACY_VERSION || version == VERSION)
        val digest = MessageDigest.getInstance("SHA-256")
        digestString(digest, if (version == VERSION) "MY_GALLERY_PORTABLE_V2" else "MY_GALLERY_PORTABLE_V1")
        items.sortedBy { it.item.id }.forEach { media ->
            val item = media.item
            digestString(digest, item.id)
            digestString(digest, media.sha256)
            digestString(digest, item.caption)
            digestString(digest, item.fileName)
            digestString(digest, item.mimeType)
            digestString(digest, item.kind.name)
            digestLong(digest, item.takenAt)
            digestLong(digest, item.albumId)
            digestLong(digest, item.editDate)
            digestLong(digest, item.capsuleUntil)
            digestLong(digest, item.byteCount)
            if (version == VERSION) {
                // V2 authenticates both identities so a tampered manifest cannot select a new
                // download target without changing the archive ID.
                digestString(digest, item.remoteUniqueId)
                digestString(digest, item.remoteFileId)
                digestString(digest, item.thumbnailRemoteUniqueId)
                digestString(digest, item.thumbnailRemoteFileId)
            }
            digestInt(digest, item.width)
            digestInt(digest, item.height)
            digest.update((if (item.isFavorite) 1 else 0).toByte())
            digest.update((if (item.isCompressedPhoto) 1 else 0).toByte())
            digestString(digest, item.smartLabels.joinToString("\n"))
            digestString(digest, item.smartText)
        }
        albums.sortedBy { it.id }.forEach { album ->
            digestString(digest, album.id)
            digestString(digest, album.title)
            digest.update((if (album.automatic) 1 else 0).toByte())
            digestInt(digest, album.itemIds.size)
            album.itemIds.sorted().forEach { id -> digestString(digest, id) }
        }
        return hex(digest.digest())
    }

    fun caption(archiveId: String, archiveSha256: String): String {
        require(archiveId.matches(hashRegex)) { "Invalid portable archive ID." }
        require(archiveSha256.matches(hashRegex)) { "Invalid archive SHA-256." }
        return "$CAPTION_PREFIX$archiveId:$archiveSha256"
    }

    fun parseCaption(caption: String): PortableArchiveReference? {
        if (!caption.startsWith(CAPTION_PREFIX)) return null
        val parts = caption.removePrefix(CAPTION_PREFIX).split(':')
        if (parts.size != 2 || !parts[0].matches(hashRegex) || !parts[1].matches(hashRegex)) {
            return null
        }
        return PortableArchiveReference(parts[0], parts[1])
    }

    private fun manifestBytes(archive: PortableArchive): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(VERSION)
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
                writeString(output, item.remoteFileId)
                writeString(output, item.thumbnailRemoteUniqueId)
                writeString(output, item.thumbnailRemoteFileId)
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
                album.itemIds.forEach { id -> writeString(output, id) }
            }
        }
        return bytes.toByteArray()
    }

    private fun parseManifest(bytes: ByteArray): ParsedPortableManifest {
        try {
            val input = DataInputStream(ByteArrayInputStream(bytes))
            require(input.readInt() == MAGIC) { "Unsupported portable archive magic." }
            val version = input.readInt()
            require(version == LEGACY_VERSION || version == VERSION) {
                "Unsupported portable archive version."
            }
            val archiveId = readString(input)
            require(archiveId.matches(hashRegex)) { "Invalid portable archive ID." }
            val createdAt = input.readLong()
            require(createdAt >= 0L)
            val itemCount = input.readInt()
            val albumCount = input.readInt()
            require(itemCount in 0..MAX_ITEMS && albumCount in 0..MAX_ALBUMS)
            val items = List(itemCount) {
                val id = readString(input)
                val chatId = input.readLong()
                val messageId = input.readLong()
                val takenAt = input.readLong()
                val width = input.readInt()
                val height = input.readInt()
                require(width >= 0 && height >= 0)
                val remoteUniqueId = readString(input)
                val remoteFileId: String
                val thumbnailRemoteUniqueId: String
                val thumbnailRemoteFileId: String
                if (version == VERSION) {
                    remoteFileId = readString(input)
                    thumbnailRemoteUniqueId = readString(input)
                    thumbnailRemoteFileId = readString(input)
                } else {
                    // V1 stored only unique_id at this position and had no thumbnail identity.
                    remoteFileId = ""
                    thumbnailRemoteUniqueId = ""
                    thumbnailRemoteFileId = ""
                }
                val mimeType = readString(input)
                val byteCount = input.readLong()
                require(byteCount >= 0L)
                val kind = MediaKind.valueOf(readString(input))
                val caption = readString(input)
                val albumId = input.readLong()
            val editDate = input.readLong()
            val capsuleUntil = input.readLong()
            require(capsuleUntil >= 0L) { "Portable capsule date cannot be negative." }
            val fileName = readString(input)
                val compressed = input.readBoolean()
                val favorite = input.readBoolean()
                val mini = readString(input)
                val miniWidth = input.readInt()
                val miniHeight = input.readInt()
                require(miniWidth >= 0 && miniHeight >= 0)
                val labels = readString(input)
                val smartText = readString(input)
                val hash = readString(input)
                val size = input.readInt()
                require(size >= 0 && hash.matches(hashRegex))
                require(byteCount == 0L || byteCount == size.toLong()) {
                    "Photo metadata size does not match its manifest entry."
                }
                val item = MediaItem(
                    id = id,
                    chatId = chatId,
                    messageId = messageId,
                    takenAt = takenAt,
                    width = width,
                    height = height,
                    localPath = null,
                    remoteUniqueId = remoteUniqueId,
                    remoteFileId = remoteFileId,
                    tdlibFileId = 0,
                    mimeType = mimeType,
                    byteCount = byteCount,
                    kind = kind,
                    downloadState = DownloadState.NOT_DOWNLOADED,
                    caption = caption,
                    albumId = albumId,
                    editDate = editDate,
                    thumbnailRemoteUniqueId = thumbnailRemoteUniqueId,
                    thumbnailRemoteFileId = thumbnailRemoteFileId,
                    minithumbnail = mini,
                    minithumbnailWidth = miniWidth,
                    minithumbnailHeight = miniHeight,
                    fileName = fileName,
                    isCompressedPhoto = compressed,
                    isFavorite = favorite,
                    capsuleUntil = capsuleUntil,
                    smartLabels = labels.split('\n').filter { it.isNotEmpty() },
                    smartText = smartText,
                )
                validatePortableIdentities(item, version)
                PendingPortableMedia(item, size, hash)
            }
            require(items.map { it.item.id }.distinct().size == items.size) {
                "Portable archive item IDs must be unique."
            }
            val albums = List(albumCount) {
                val id = readString(input)
                val title = readString(input)
                val automatic = input.readBoolean()
                val count = input.readInt()
                require(count in 0..itemCount)
                GalleryAlbum(id, title, List(count) { readString(input) }, automatic)
            }
            require(albums.map { it.id }.distinct().size == albums.size) {
                "Portable album IDs must be unique."
            }
            validateAlbumReferences(items.map { it.item.id }, albums)
            require(input.available() == 0) { "Trailing manifest data." }
            return ParsedPortableManifest(archiveId, createdAt, items, albums, version)
        } catch (error: IllegalArgumentException) {
            throw error
        } catch (error: Exception) {
            throw IllegalArgumentException("Malformed portable manifest.", error)
        }
    }

    private fun validatePortableIdentities(item: MediaItem, version: Int) {
        require(item.remoteUniqueId.isEmpty() || isValidRemoteUniqueId(item.remoteUniqueId)) {
            "Portable media has a malformed remote unique ID."
        }
        if (version == LEGACY_VERSION) return
        require(item.remoteFileId.isEmpty() || isValidRemoteId(item.remoteFileId)) {
            "Portable media has a malformed remote.id."
        }
        require(item.thumbnailRemoteUniqueId.isEmpty() ||
            isValidRemoteUniqueId(item.thumbnailRemoteUniqueId)
        ) { "Portable thumbnail has a malformed remote unique ID." }
        require(item.thumbnailRemoteFileId.isEmpty() ||
            isValidRemoteId(item.thumbnailRemoteFileId)
        ) { "Portable thumbnail has a malformed remote.id." }
        // A download identifier without its stable matching key cannot be resolved safely by a
        // restored portable row. Unique-only rows remain valid for later verified backfill.
        require(item.remoteUniqueId.isNotEmpty() || item.remoteFileId.isEmpty()) {
            "Portable remote.id requires a remote unique ID."
        }
        require(item.thumbnailRemoteUniqueId.isNotEmpty() || item.thumbnailRemoteFileId.isEmpty()) {
            "Portable thumbnail remote.id requires a remote unique ID."
        }
        if (item.thumbnailRemoteUniqueId.isNotEmpty() || item.thumbnailRemoteFileId.isNotEmpty()) {
            require(item.remoteUniqueId.isNotEmpty()) {
                "Portable thumbnail identity requires a full-file unique ID."
            }
        }
    }

    private fun validateAlbumReferences(itemIds: List<String>, albums: List<GalleryAlbum>) {
        val known = itemIds.toSet()
        albums.forEach { album ->
            require(album.itemIds.all { it in known }) { "Album references an unknown photo." }
            require(album.itemIds.distinct().size == album.itemIds.size) {
                "Album contains duplicate photo IDs."
            }
        }
    }

    private fun writeString(output: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        require(bytes.size.toLong() <= MAX_STRING_BYTES)
        output.writeInt(bytes.size)
        output.write(bytes)
    }

    private fun readString(input: DataInputStream): String {
        val size = input.readInt()
        require(size >= 0 && size.toLong() <= MAX_STRING_BYTES && size <= input.available()) {
            "Invalid string length."
        }
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun readBoundedEntry(input: InputStream, maximum: Long): ByteArray {
        require(maximum <= Int.MAX_VALUE)
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maximum) { "Archive manifest is too large." }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun readExactEntry(input: InputStream, size: Int): ByteArray {
        val bytes = ByteArray(size)
        DataInputStream(input).readFully(bytes)
        require(input.read() == -1) { "Archive entry has trailing data." }
        return bytes
    }

    private fun digestString(digest: MessageDigest, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digestInt(digest, bytes.size)
        digest.update(bytes)
    }

    private fun digestInt(digest: MessageDigest, value: Int) {
        for (shift in 24 downTo 0 step 8) digest.update(((value ushr shift) and 0xff).toByte())
    }

    private fun digestLong(digest: MessageDigest, value: Long) {
        for (shift in 56 downTo 0 step 8) digest.update(((value ushr shift) and 0xff).toByte())
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") {
        (it.toInt() and 0xff).toString(16).padStart(2, '0')
    }

    private class CountingInputStream(
        private val delegate: InputStream,
        private val maximum: Long,
    ) : InputStream() {
        var count: Long = 0L
            private set

        private fun account(read: Int) {
            if (read <= 0) return
            count = Math.addExact(count, read.toLong())
            require(count <= maximum) { "Compressed archive is too large." }
        }

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) account(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = delegate.read(buffer, offset, length)
            account(read)
            return read
        }

        override fun close() = delegate.close()
    }
}
