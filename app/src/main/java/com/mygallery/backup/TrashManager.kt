package com.mygallery.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mygallery.core.domain.trashExpiresAt
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.isAppOwnedEditedCopy
import com.mygallery.data.local.toMediaItem
import dagger.assisted.Assisted
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import dagger.assisted.AssistedInject
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrashManager @Inject constructor(
    private val mediaDao: MediaDao,
    private val tdlibController: TdlibController,
    @ApplicationContext private val context: Context,
) {
    /** Purge only expired rows; a failed remote delete leaves the row recoverable. */
    suspend fun purgeExpired(now: Long = System.currentTimeMillis()) {
        for (entity in mediaDao.trashedItems()) {
            if (entity.trashedAt <= 0L || now < trashExpiresAt(entity.trashedAt)) continue
            val item = entity.toMediaItem()
            try {
                if (!item.isLocalCopy) {
                    tdlibController.deleteChannelMessages(item.chatId, listOf(item.messageId))
                } else {
                    item.localPath?.let { path ->
                        if (!isAppOwnedEditedCopy(context, path)) {
                            throw IllegalStateException("The local path is not an app-owned edited copy.")
                        }
                        val file = File(path)
                        if (file.isFile && !file.delete()) {
                            throw IllegalStateException("The edited copy could not be deleted.")
                        }
                    }
                }
                mediaDao.deleteItem(item.id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Do not acknowledge a channel deletion locally when Telegram rejected it.
            }
        }
    }
}

@HiltWorker
class TrashWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val trashManager: TrashManager,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result {
        trashManager.purgeExpired()
        return Result.success()
    }
}

/** Daily cleanup is independent of backup and smart-index constraints. */
fun scheduleTrashCleanup(context: Context) {
    // Local edited copies must be purgeable offline. Remote failures leave their rows in trash
    // for a later run instead of preventing all cleanup behind a network constraint.
    val request = PeriodicWorkRequestBuilder<TrashWorker>(1, TimeUnit.DAYS)
        .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "expired-trash-cleanup",
        ExistingPeriodicWorkPolicy.KEEP,
        request,
    )
}
