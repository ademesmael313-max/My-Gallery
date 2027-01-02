@file:OptIn(UnstableApi::class)

package com.mygallery.feature.ui.detail

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.isCompleteVideoFile
import com.mygallery.core.tdlib.TdlibFileRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.io.RandomAccessFile

/** Suspended range resolution supplied by the feature ViewModel and bound to TdlibController. */
typealias TdlibRangeDownload = suspend (
    MediaItem,
    Long,
    Long,
    (Float) -> Unit,
) -> TdlibFileRange?

/** Media3 defines LENGTH_UNSET as an Int; all byte positions and lengths here are Long. */
private val LENGTH_UNSET: Long = C.LENGTH_UNSET.toLong()

/** Creates independent readers for each Media3 load while retaining the verified item identity. */
class TdlibVideoDataSourceFactory(
    private val item: MediaItem,
    private val mediaUri: Uri,
    private val localPath: String? = null,
    private val rangeDownload: TdlibRangeDownload,
    private val cancelDownload: (MediaItem) -> Unit,
    private val onProgress: (Float) -> Unit = {},
) : DataSource.Factory {
    override fun createDataSource(): DataSource = TdlibVideoDataSource(
        item = item,
        mediaUri = mediaUri,
        localPath = localPath,
        rangeDownload = rangeDownload,
        cancelDownload = cancelDownload,
        onProgress = onProgress,
    )
}

/**
 * Reads a complete local video or bounded ranges from TDLib's sparse original file.
 *
 * A range is exposed only after the controller has verified its identity and TDLib's ready
 * prefix covers the whole interval. The source never treats a sparse file as a complete video.
 */
class TdlibVideoDataSource(
    private val item: MediaItem,
    private val mediaUri: Uri,
    private val localPath: String? = null,
    private val rangeDownload: TdlibRangeDownload,
    private val cancelDownload: (MediaItem) -> Unit,
    private val onProgress: (Float) -> Unit = {},
) : DataSource {
    private val stateLock = Any()
    private var closed = true
    private var remote = false
    private var openedUri: Uri? = null
    private var input: RandomAccessFile? = null
    private var currentRange: TdlibFileRange? = null
    private var currentPosition = 0L
    private var startPosition = 0L
    private var requestedLength = LENGTH_UNSET
    private var resourceSize = 0L
    private var responseLength = LENGTH_UNSET
    private var generation = 0L
    private var requestInFlight = false
    private var activeScope: CoroutineScope? = null
    private var activeRequest: Deferred<TdlibFileRange?>? = null

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri != mediaUri) throw IOException("The video URI does not match this source.")
        if (dataSpec.position < 0L ||
            dataSpec.length < 0L && dataSpec.length != LENGTH_UNSET
        ) throw IOException("Invalid video byte range.")

        close()
        val openGeneration = synchronized(stateLock) {
            closed = false
            remote = mediaUri.scheme == TD_LIB_SCHEME
            openedUri = dataSpec.uri
            startPosition = dataSpec.position
            currentPosition = dataSpec.position
            requestedLength = dataSpec.length
            resourceSize = 0L
            responseLength = dataSpec.length
            generation += 1L
            generation
        }
        try {
            val result = if (remote) openRemote(dataSpec, openGeneration) else openLocal(dataSpec)
            synchronized(stateLock) {
                if (closed || generation != openGeneration) throw IOException("Video source was closed.")
                openedUri = dataSpec.uri
            }
            return result
        } catch (error: Throwable) {
            close()
            when (error) {
                is IOException -> throw error
                is CancellationException -> throw IOException("Video range request was cancelled.", error)
                is Exception -> throw IOException("Could not open the video byte range.", error)
                is LinkageError -> throw IOException("TDLib is unavailable for video playback.", error)
                else -> throw error
            }
        }
    }

    private fun openLocal(dataSpec: DataSpec): Long {
        val path = localPath ?: item.localPath
            ?: throw IOException("The complete local video is unavailable.")
        if (!isCompleteVideoFile(item, path)) throw IOException("The complete local video is unavailable.")
        val file = java.io.File(path)
        val size = file.length()
        if (dataSpec.position > size) throw IOException("The requested video position is past EOF.")
        val input = RandomAccessFile(file, "r")
        try {
            input.seek(dataSpec.position)
            return synchronized(stateLock) {
                if (closed) throw IOException("Video source was closed.")
                this.input = input
                resourceSize = size
                responseLength = resolvedResponseLength(size, dataSpec.position, dataSpec.length)
                responseLength
            }
        } catch (error: Throwable) {
            input.close()
            throw error
        }
    }

    private fun openRemote(dataSpec: DataSpec, openGeneration: Long): Long {
        val expectedSize = item.byteCount.takeIf { it > 0L }
        if (expectedSize != null && dataSpec.position > expectedSize) {
            throw IOException("The requested video position is past EOF.")
        }
        if (dataSpec.length == 0L || expectedSize != null && dataSpec.position == expectedSize) {
            return synchronized(stateLock) {
                if (generation != openGeneration) throw IOException("Video source was closed.")
                resourceSize = expectedSize ?: 0L
                responseLength = resolvedResponseLength(
                    expectedSize ?: 0L,
                    dataSpec.position,
                    dataSpec.length,
                )
                responseLength
            }
        }

        val range = fetchRange(dataSpec.position, initialRangeLimit(dataSpec), openGeneration)
            ?: throw IOException("TDLib did not provide the requested video bytes.")
        if (range.readyBytes == 0L) {
            if (range.offset != dataSpec.position || range.fileSize != dataSpec.position) {
                throw IOException("TDLib returned an invalid EOF range.")
            }
            return synchronized(stateLock) {
                if (closed || generation != openGeneration) throw IOException("Video source was closed.")
                input?.close()
                input = null
                currentRange = null
                currentPosition = dataSpec.position
                resourceSize = range.fileSize
                responseLength = resolvedResponseLength(
                    range.fileSize,
                    dataSpec.position,
                    dataSpec.length,
                )
                responseLength
            }
        }
        installRange(range, dataSpec.position, openGeneration)
        val size = synchronized(stateLock) { resourceSize }
        if (size > 0L && dataSpec.position > size) throw IOException("The requested video position is past EOF.")
        val length = resolvedResponseLength(size, dataSpec.position, dataSpec.length)
        synchronized(stateLock) {
            if (closed || generation != openGeneration) throw IOException("Video source was closed.")
            responseLength = length
        }
        return length
    }

    private fun initialRangeLimit(dataSpec: DataSpec): Long {
        val requestedEnd = if (dataSpec.length == LENGTH_UNSET) {
            Long.MAX_VALUE
        } else {
            saturatingAdd(dataSpec.position, dataSpec.length)
        }
        return RANGE_CHUNK_SIZE.coerceAtMost((requestedEnd - dataSpec.position).coerceAtLeast(1L))
    }

    private fun fetchRange(offset: Long, limit: Long, openGeneration: Long): TdlibFileRange? {
        if (limit <= 0L) return null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val request = scope.async {
            rangeDownload(item, offset, limit) { progress ->
                val deliver = synchronized(stateLock) {
                    !closed && generation == openGeneration
                }
                if (deliver) onProgress(progress.coerceIn(0f, 1f))
            }
        }
        synchronized(stateLock) {
            if (closed || generation != openGeneration) {
                request.cancel()
                scope.cancel()
                throw IOException("Video source was closed.")
            }
            requestInFlight = true
            activeScope = scope
            activeRequest = request
        }
        return try {
            runBlocking { request.await() }
        } finally {
            synchronized(stateLock) {
                if (activeScope === scope) {
                    activeScope = null
                    activeRequest = null
                    requestInFlight = false
                }
            }
            scope.cancel()
        }
    }

    private fun installRange(range: TdlibFileRange, expectedOffset: Long, openGeneration: Long) {
        if (range.offset != expectedOffset || range.readyBytes <= 0L || range.path.isBlank()) {
            throw IOException("TDLib returned an invalid video range.")
        }
        val rangeEnd = saturatingAdd(range.offset, range.readyBytes)
        val file = java.io.File(range.path)
        if (!file.isFile || file.length() < rangeEnd) {
            throw IOException("The ready video range is not present on disk.")
        }
        val completeLocal = range.completed && range.fileSize > 0L &&
            file.length() == range.fileSize &&
            (item.byteCount <= 0L || range.fileSize == item.byteCount)
        val newInput = RandomAccessFile(file, "r")
        try {
            newInput.seek(range.offset)
            synchronized(stateLock) {
                if (closed || generation != openGeneration) throw IOException("Video source was closed.")
                val previousPath = currentRange?.path
                if (previousPath != null && previousPath != range.path) {
                    throw IOException("TDLib changed the video file during playback.")
                }
                input?.close()
                input = newInput
                // Once the complete original is ready, subsequent reads need no more native
                // requests. This also keeps lightweight controller fallbacks efficient.
                remote = !completeLocal
                currentRange = if (completeLocal) null else range
                currentPosition = range.offset
                if (range.fileSize > 0L) resourceSize = range.fileSize
            }
        } catch (error: Throwable) {
            newInput.close()
            throw error
        }
    }

    override fun read(buffer: ByteArray, offset: Int, readLength: Int): Int {
        if (offset < 0 || readLength < 0 || offset > buffer.size - readLength) {
            throw IndexOutOfBoundsException()
        }
        if (readLength == 0) {
            synchronized(stateLock) { if (closed) throw IOException("Video source is closed.") }
            return 0
        }
        while (true) {
            readReady(buffer, offset, readLength)?.let { return it }
            val (position, limit, openGeneration) = synchronized(stateLock) {
                if (closed) throw IOException("Video source is closed.")
                Triple(currentPosition, nextRangeLimit(), generation)
            }
            if (limit <= 0L) return C.RESULT_END_OF_INPUT
            val range = fetchRange(position, limit, openGeneration)
                ?: throw IOException("TDLib could not provide the next video bytes.")
            installRange(range, position, openGeneration)
        }
    }

    /** Returns null when the next bounded range must be fetched. */
    private fun readReady(buffer: ByteArray, offset: Int, readLength: Int): Int? {
        synchronized(stateLock) {
            if (closed) throw IOException("Video source is closed.")
            val requestedEnd = if (requestedLength == LENGTH_UNSET) {
                Long.MAX_VALUE
            } else {
                saturatingAdd(startPosition, requestedLength)
            }
            val resourceEnd = if (resourceSize > 0L) resourceSize else Long.MAX_VALUE
            if (currentPosition >= minOf(requestedEnd, resourceEnd)) return C.RESULT_END_OF_INPUT

            if (!remote) {
                val file = input ?: throw IOException("The local video is not open.")
                file.seek(currentPosition)
                val count = file.read(
                    buffer,
                    offset,
                    minOf(readLength.toLong(), minOf(requestedEnd, resourceEnd) - currentPosition)
                        .toInt().coerceAtLeast(1),
                )
                if (count < 0) return C.RESULT_END_OF_INPUT
                if (count == 0) throw IOException("The local video read made no progress.")
                currentPosition += count
                return count
            }

            val range = currentRange ?: return null
            val rangeEnd = saturatingAdd(range.offset, range.readyBytes)
            if (currentPosition < range.offset || currentPosition >= rangeEnd) return null
            val file = input ?: return null
            file.seek(currentPosition)
            val count = file.read(
                buffer,
                offset,
                minOf(readLength.toLong(), rangeEnd - currentPosition).toInt().coerceAtLeast(1),
            )
            if (count < 0) throw IOException("The ready video range ended unexpectedly.")
            if (count == 0) throw IOException("The video range read made no progress.")
            currentPosition += count
            return count
        }
    }

    private fun nextRangeLimit(): Long {
        val requestedEnd = if (requestedLength == LENGTH_UNSET) {
            Long.MAX_VALUE
        } else {
            saturatingAdd(startPosition, requestedLength)
        }
        val resourceEnd = if (resourceSize > 0L) resourceSize else Long.MAX_VALUE
        val end = minOf(requestedEnd, resourceEnd)
        return RANGE_CHUNK_SIZE.coerceAtMost((end - currentPosition).coerceAtLeast(0L))
    }

    private fun resolvedResponseLength(size: Long, position: Long, length: Long): Long {
        if (length != LENGTH_UNSET) return length
        return if (size > 0L) (size - position).coerceAtLeast(0L) else LENGTH_UNSET
    }

    @Suppress("UNUSED_PARAMETER")
    override fun addTransferListener(transferListener: TransferListener) {
        // Range progress is delivered through [onProgress], not byte-transfer callbacks.
    }

    override fun getUri(): Uri? = synchronized(stateLock) { if (closed) null else openedUri }

    override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

    override fun close() {
        val (request, scope, cancelRemote) = synchronized(stateLock) {
            val request = activeRequest
            val scope = activeScope
            val cancelRemote = remote && (request != null || requestInFlight)
            activeRequest = null
            activeScope = null
            requestInFlight = false
            closed = true
            generation += 1L
            openedUri = null
            currentRange = null
            currentPosition = 0L
            startPosition = 0L
            requestedLength = LENGTH_UNSET
            resourceSize = 0L
            responseLength = LENGTH_UNSET
            try {
                input?.close()
            } catch (_: IOException) {
                // Cancellation and request ownership cleanup must still run.
            }
            input = null
            remote = false
            Triple(request, scope, cancelRemote)
        }
        request?.cancel()
        scope?.cancel()
        if (cancelRemote) {
            try {
                cancelDownload(item)
            } catch (_: Exception) {
                // The request coroutine is cancelled as well; native ownership remains guarded.
            }
        }
    }

    private companion object {
        const val TD_LIB_SCHEME = "tdlib"
        const val RANGE_CHUNK_SIZE = 256L * 1024L
    }
}

private fun saturatingAdd(left: Long, right: Long): Long =
    if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right
