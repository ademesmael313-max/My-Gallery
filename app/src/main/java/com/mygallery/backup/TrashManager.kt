package com.mygallery.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mygallery.core.domain.DeletionConfirmation
import com.mygallery.core.domain.trashExpiresAt
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.isAppOwnedEditedCopy
import com.mygallery.data.local.toMediaItem
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrashManager @Inject constructor(
    private val mediaDao: MediaDao,
    private val tdlibController: TdlibController,
    @ApplicationContext private val context: Context,
) {
    /**
     * Permanently purges expired rows only after explicit confirmation.
     *
     * The normal UI deletion path uses GalleryRepository.deletePermanently. This method is
     * retained for a future confirmed cleanup flow; background workers must never call it without
     * a fresh confirmation.
     */
    suspend fun purgeExpired(
        now: Long = System.currentTimeMillis(),
        confirmationGranted: Boolean = false,
    ) {
        DeletionConfirmation.requireConfirmed(confirmationGranted)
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

/**
 * Compatibility worker for work enqueued by older versions. It deliberately performs no purge;
 * permanent deletion always requires a fresh explicit confirmation in the UI.
 */
@HiltWorker
class TrashWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result = Result.success()
}

/** Cancels the legacy daily permanent purge; trash and restore remain available in the library. */
fun disableAutomaticTrashCleanup(context: Context) {
    WorkManager.getInstance(context).cancelUniquePeriodicWork("expired-trash-cleanup")
}
