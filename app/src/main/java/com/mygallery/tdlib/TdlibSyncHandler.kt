package com.mygallery.tdlib

import androidx.work.BackoffPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import com.mygallery.backup.ChannelSyncWorker
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.tdlib.ChannelSyncStatus
import com.mygallery.core.tdlib.encodeRequestedCursors
import com.mygallery.core.tdlib.isReconciliationCursorAmbiguous
import com.mygallery.core.tdlib.parseRequestedCursors
import com.mygallery.core.tdlib.resolveReconciliationCursor
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import com.mygallery.core.tdlib.isValidTdlibMessageId
import com.mygallery.core.tdlib.nextTdlibServerMessageId
import com.mygallery.data.local.ChannelReconciledMessageEntity
import com.mygallery.data.local.ChannelReconciliationCursorEntity
import com.mygallery.data.local.MediaItemEntity
import com.mygallery.data.local.toMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Internal channel discovery, reconciliation, and live message indexing. */

internal suspend fun AndroidTdlibController.mapGalleryMessageForSync(
    id: Int,
    message: JSONObject,
    chatId: Long,
): MediaItemEntity? {
    val mapped = TdlibMessageMapper.toMediaItem(message, expectedChatId = chatId) ?: return null
    val resolved = resolveGalleryIdentity(id, mapped)
    requireClientGeneration(id)
    return resolved.takeIf(::hasCompleteGalleryIdentity)
}

internal fun AndroidTdlibController.syncChannelImpl() {
    if (closeRequested.get() || logoutInProgress.get()) return
    refreshAttemptedMediaIds.clear()
    syncScheduleJob?.cancel()
    syncScheduleJob = scope.launch {
        delay(750L)
        if (closeRequested.get() || logoutInProgress.get()) return@launch
        try {
            val request = OneTimeWorkRequestBuilder<ChannelSyncWorker>()
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            mutableSyncState.value = mutableSyncState.value.copy(
                status = ChannelSyncStatus.RESOLVING_CHANNEL,
                indexedCount = mediaDao.count(),
                message = "Channel sync queued…",
                workerState = "ENQUEUED",
            )
            enqueueChannelSyncRequest(request)
            logGallerySync("ENQUEUED")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            reportChannelSyncError("Channel sync could not be scheduled. Retry.")
            logGallerySync("FAILED", error)
        } catch (error: LinkageError) {
            reportChannelSyncError("Channel sync could not be scheduled. Retry.")
            logGallerySync("FAILED", error)
        }
    }
}

/** Completes only after WorkManager accepts the request, including asynchronous failures. */
private suspend fun AndroidTdlibController.enqueueChannelSyncRequest(request: OneTimeWorkRequest) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        CHANNEL_SYNC_WORK,
        // Append to active work, but drop failed or cancelled prerequisites so a later request
        // starts a fresh chain instead of inheriting the earlier failure.
        CHANNEL_SYNC_EXISTING_WORK_POLICY,
        request,
    ).await()
}

internal fun AndroidTdlibController.updateChannelSyncWorkerState(workerState: String) {
    mutableSyncState.value = mutableSyncState.value.copy(workerState = workerState)
}

internal fun AndroidTdlibController.reportChannelSyncError(
    message: String,
    workerState: String = "FAILED",
) {
    val safeMessage = UserErrorMessage.fromMessage(
        message,
        "TDLib could not complete this request. Try again.",
    )
    mutableSyncState.value = mutableSyncState.value.copy(
        status = ChannelSyncStatus.ERROR,
        message = safeMessage,
        workerState = workerState,
        lastError = safeMessage,
    )
}

internal fun AndroidTdlibController.cancelChannelSync() {
    syncScheduleJob?.cancel()
    syncScheduleJob = null
    try {
        WorkManager.getInstance(context).cancelUniqueWork(CHANNEL_SYNC_WORK)
    } catch (_: Exception) {
        // WorkManager may already be unavailable during process teardown.
    }
}

/** Runs one durable pass; the WorkManager worker and UI retry share the same mutex. */

internal suspend fun AndroidTdlibController.reconcileChannelImpl() {
    reconciliationMutex.withLock {
        if (closeRequested.get() || logoutInProgress.get()) {
            throw CancellationException("Channel synchronization is stopped.")
        }
        try {
            val id = requireClient()
            mutableSyncState.value = mutableSyncState.value.copy(
                status = ChannelSyncStatus.RESOLVING_CHANNEL,
                chatId = null,
                indexedCount = mediaDao.count(),
                totalMessages = null,
                message = "Resolving the configured channel…",
            )
            val accessibleChatId = resolveConfiguredChannel(id)
            channelId = accessibleChatId
            mutableSyncState.value = mutableSyncState.value.copy(
                status = ChannelSyncStatus.SYNCING,
                chatId = accessibleChatId,
                indexedCount = mediaDao.count(),
                message = "Indexing channel photos, videos, and documents…",
            )
            syncHistory(id, accessibleChatId)
            // Backfill migrated backup rows only after the channel rows have been verified.
            mediaDao.backfillBackupRemoteIds()
            mutableSyncState.value = mutableSyncState.value.copy(
                status = ChannelSyncStatus.COMPLETE,
                message = "Channel sync complete. New posts appear automatically.",
                workerState = "SUCCEEDED",
                lastError = null,
            )
        } catch (error: CancellationException) {
            if (!closeRequested.get() && !logoutInProgress.get()) {
                mutableSyncState.value = mutableSyncState.value.copy(
                    status = ChannelSyncStatus.IDLE,
                    message = null,
                    workerState = "CANCELLED",
                )
            }
            throw error
        } catch (error: Exception) {
            reportChannelSyncError(error.userMessage())
            throw error
        } catch (error: LinkageError) {
            reportChannelSyncError("TDLib native sync failed. Cached photos remain available.")
            throw error
        }
    }
}

internal suspend fun AndroidTdlibController.resolveConfiguredChannel(id: Int): Long {
    if (config.inviteLink.isBlank()) {
        throw IllegalStateException("Add telegram.invite_link to local.properties.")
    }
    val invite = request(
        id,
        JSONObject()
            .put("@type", "checkChatInviteLink")
            .put("invite_link", config.inviteLink),
    )
    val inviteType = invite.optJSONObject("type")?.optString("@type", "")
    if (inviteType != "inviteLinkChatTypeChannel") {
        throw IllegalStateException("The configured invite link is not for a channel.")
    }
    return ensureChannelAccess(id, invite)
}

/**
 * checkChatInviteLink returns chat_id=0 when the user has no access before joining.
 * Probe a visible chat first, but join directly when TDLib says no chat ID is available.
 * Only an explicit membership error from the probe causes a join attempt.
 */

internal suspend fun AndroidTdlibController.ensureChannelAccess(id: Int, invite: JSONObject): Long {
    val chatId = invite.optLong("chat_id", 0L)
    if (chatId != 0L) {
        try {
            // A successful search proves that history is accessible, even for an empty channel.
            request(id, historyRequest(chatId, fromMessageId = 0L, limit = 1, filter = PHOTO_FILTER))
            return chatId
        } catch (error: TdlibRequestException) {
            if (!error.requiresMembership()) throw error
        }
    }

    val result = request(
        id,
        JSONObject()
            .put("@type", "joinChatByInviteLink")
            .put("invite_link", config.inviteLink),
    )
    return when (result.optString("@type", "")) {
        "chatJoinResultSuccess" -> {
            val joinedChatId = result.optLong("chat_id", 0L)
            if (joinedChatId == 0L) {
                throw IllegalStateException("TDLib joined the channel without returning its chat ID.")
            }
            joinedChatId
        }
        "chatJoinResultRequestSent" ->
            throw IllegalStateException("Join request sent; waiting for administrator approval.")
        "chatJoinResultGuardBotApprovalRequired" ->
            throw IllegalStateException("Guard-bot approval is required to join this channel.")
        "chatJoinResultDeclined" ->
            throw IllegalStateException("The channel join request was declined.")
        else -> throw IllegalStateException("TDLib did not confirm the channel join.")
    }
}

internal suspend fun AndroidTdlibController.syncHistory(id: Int, chatId: Long) {
    // DOCUMENT_FILTER also covers original video/* documents; VIDEO_FILTER covers
    // TDLib messageVideo objects. Adding a filter invalidates an older two-filter pass,
    // so existing installations automatically perform a fresh full-history pass.
    val filters = CHANNEL_HISTORY_FILTERS
    val existing = mediaDao.reconciliationPass(chatId)
    val existingCursors = if (existing == null) {
        emptyList()
    } else {
        mediaDao.reconciliationCursors(chatId)
    }
    val cursorStateValid = try {
        if (existing == null || existing.status == "COMPLETE") {
            true
        } else {
            existing.status in setOf("RUNNING", "DIRTY", "ERROR") &&
                existingCursors.size == filters.size &&
                existingCursors.all { cursor ->
                    cursor.passId == existing.passId && cursor.filter in filters &&
                        (!cursor.complete || cursor.nextFromMessageId == 0L) &&
                        isValidTdlibMessageId(cursor.nextFromMessageId) &&
                        parseRequestedCursors(cursor.requestedCursors).all(::isValidTdlibMessageId)
                } &&
                existingCursors.map { it.filter }.toSet() == filters.toSet()
        }
    } catch (_: IllegalArgumentException) {
        false
    }
    val hasAmbiguousCursor = try {
        existing != null && existing.status != "COMPLETE" &&
            existingCursors.any {
                isReconciliationCursorAmbiguous(
                    nextFromMessageId = it.nextFromMessageId,
                    complete = it.complete,
                    requestedCursors = parseRequestedCursors(it.requestedCursors),
                )
            }
    } catch (_: IllegalArgumentException) {
        // Corrupt durable cursor data must not prevent recovery; start a fresh snapshot.
        true
    }
    val startFresh = existing == null || existing.status == "COMPLETE" ||
        existing.status == "DIRTY" || !cursorStateValid || hasAmbiguousCursor
    val pass = if (startFresh) {
        // A fresh observation snapshot never deletes rows by itself. It replaces only the
        // durable pass/cursor state; finalization remains the sole deletion authority.
        mediaDao.startReconciliation(chatId, UUID.randomUUID().toString(), filters)
        mediaDao.reconciliationPass(chatId) ?: error("Reconciliation pass could not be started.")
    } else {
        // Resume only a valid, unambiguous committed cursor. An interrupted request starts
        // fresh above so a response received just before process death cannot be skipped.
        val previous = requireNotNull(existing)
        mediaDao.resumeReconciliation(
            chatId = chatId,
            passId = previous.passId,
            expectedStatus = previous.status,
            expectedUpdatedAt = previous.updatedAt,
        )
    }

    try {
        for (filter in filters) {
            var cursor = mediaDao.reconciliationCursors(chatId).first { it.filter == filter }
            val requestedCursors = parseRequestedCursors(cursor.requestedCursors)
                .map(::nextTdlibServerMessageId).toMutableSet()
            while (!cursor.complete) {
                val fromMessageId = cursor.nextFromMessageId
                val requestCursor = nextTdlibServerMessageId(fromMessageId)
                if (requestCursor in requestedCursors) {
                    throw IllegalStateException("TDLib history cursor did not advance.")
                }
                cursor = fetchReconciliationPage(
                    id = id,
                    chatId = chatId,
                    filter = filter,
                    fromMessageId = fromMessageId,
                    passId = pass.passId,
                    requestedCursors = requestedCursors.toSet(),
                )
                requestedCursors.clear()
                requestedCursors.addAll(
                    parseRequestedCursors(cursor.requestedCursors).map(::nextTdlibServerMessageId),
                )
            }
        }
        val confirmedRemovalMessageIds = verifyReconciliationRemovals(id, chatId, pass.passId)
        requireClientGeneration(id)
        mediaDao.finalizeReconciliation(
            chatId = chatId,
            passId = pass.passId,
            filters = filters,
            confirmedRemovalMessageIds = confirmedRemovalMessageIds,
            expectedPassUpdatedAt = pass.updatedAt,
        )
    } catch (error: CancellationException) {
        // Leave RUNNING state and the last committed page for the next worker.
        throw error
    } catch (error: Exception) {
        val current = mediaDao.reconciliationPass(chatId)
        if (current?.passId == pass.passId && current.status == "RUNNING") {
            mediaDao.replaceReconciliationPass(
                current.copy(
                    status = "ERROR",
                    error = error.userMessage(),
                    updatedAt = System.currentTimeMillis(),
                ),
            )
        }
        throw error
    }
}

/**
 * TDLib can advance past raw messages which it later filters out of the JSON array. Verify
 * every remaining local candidate directly instead of treating an omitted ID as proof of
 * deletion. A late media observation protects the row; only confirmed missing/non-media IDs
 * are authorized for cleanup.
 */

internal suspend fun AndroidTdlibController.verifyReconciliationRemovals(
    id: Int,
    chatId: Long,
    passId: String,
): List<Long> {
    val candidates = mediaDao.reconciliationDeletionCandidates(chatId, passId)
    val confirmedRemovalMessageIds = mutableListOf<Long>()
    for (candidate in candidates) {
        if (!isPersistentTdlibMessageId(candidate.messageId)) {
            // Temporary/local IDs are not valid observation keys or proof that a persistent
            // channel row is gone. Leave the row unconfirmed so it cannot be deleted.
            continue
        }
        val message = try {
            request(
                id,
                JSONObject()
                    .put("@type", "getMessage")
                    .put("chat_id", chatId)
                    .put("message_id", candidate.messageId),
            )
        } catch (error: TdlibRequestException) {
            if (error.code != 404) throw error
            mediaDao.recordReconciliationObservation(
                chatId = chatId,
                passId = passId,
                messageId = candidate.messageId,
                item = null,
                isMedia = false,
            )
            confirmedRemovalMessageIds += candidate.messageId
            continue
        }
        requireClientGeneration(id)
        if (message.optLong("chat_id", 0L) != chatId ||
            message.optLong("id", 0L) != candidate.messageId
        ) {
            throw IllegalStateException("TDLib returned a different channel message during cleanup.")
        }
        val item = mapGalleryMessageForSync(id, message, chatId)
        val galleryMessage = isGalleryMessage(message)
        val knownNonGallery = isKnownNonGalleryMessage(message)
        mediaDao.recordReconciliationObservation(
            chatId = chatId,
            passId = passId,
            messageId = candidate.messageId,
            item = item,
            // Unknown, malformed, and gallery payloads are not deletion proof. Protect the
            // row and let a later complete pass refresh or explicitly remove it.
            isMedia = item != null || galleryMessage || !knownNonGallery,
        )
        if (item == null && !galleryMessage && knownNonGallery) {
            confirmedRemovalMessageIds += candidate.messageId
        }
    }
    return confirmedRemovalMessageIds
}

internal suspend fun AndroidTdlibController.fetchReconciliationPage(
    id: Int,
    chatId: Long,
    filter: String,
    fromMessageId: Long,
    passId: String,
    requestedCursors: Set<Long>,
): ChannelReconciliationCursorEntity {
    val previousCursor = mediaDao.reconciliationCursors(chatId).first { it.filter == filter }
    require(
        previousCursor.passId == passId && !previousCursor.complete &&
            previousCursor.nextFromMessageId == fromMessageId,
    )
    val requestCursor = nextTdlibServerMessageId(fromMessageId)
    val attemptedCursors = requestedCursors + requestCursor
    // Commit the attempt before network I/O. If this page is interrupted, the next pass must
    // start a fresh observation snapshot rather than assume the uncommitted page was seen.
    mediaDao.recordReconciliationRequest(
        chatId = chatId,
        passId = passId,
        filter = filter,
        expectedNextFromMessageId = previousCursor.nextFromMessageId,
        expectedRequestedCursors = previousCursor.requestedCursors,
        requestedCursors = encodeRequestedCursors(attemptedCursors),
    )
    val response = request(
        id,
        historyRequest(chatId, requestCursor, PAGE_SIZE, filter),
    )
    requireClientGeneration(id)
    val messageArray = response.optJSONArray("messages")
        ?: throw IllegalStateException("TDLib history response is missing messages.")
    val nextCursorValue = response.opt("next_from_message_id")
    if (nextCursorValue !is Number) {
        throw IllegalStateException("TDLib history response has an invalid next cursor.")
    }
    val nextFromMessageId = response.optLong("next_from_message_id", 0L)
    val messages = messageArray.messages()
    if (messages.size != messageArray.length()) {
        throw IllegalStateException("TDLib history response contains an invalid message.")
    }
    val items = mutableListOf<MediaItemEntity>()
    val seenMessages = mutableListOf<ChannelReconciledMessageEntity>()
    val messageIds = mutableSetOf<Long>()
    messages.forEach { message ->
        val messageChatId = message.optLong("chat_id", 0L)
        val messageId = message.optLong("id", 0L)
        if (messageChatId != chatId || !isPersistentTdlibMessageId(messageId) ||
            message.optJSONObject("content") == null
        ) {
            throw IllegalStateException("TDLib returned an invalid persistent channel message.")
        }
        if (!messageIds.add(messageId)) {
            throw IllegalStateException("TDLib returned a duplicate message in one history page.")
        }
        val galleryMessage = isGalleryMessage(message)
        val knownNonGallery = isKnownNonGalleryMessage(message)
        val item = mapGalleryMessageForSync(id, message, chatId)
        if (item == null && (galleryMessage || !knownNonGallery)) {
            // Incomplete, unknown, and malformed gallery evidence is not deletion proof.
            // Record media evidence and retain any existing row for a later verified refresh.
            seenMessages += ChannelReconciledMessageEntity(
                passId = passId,
                chatId = chatId,
                messageId = messageId,
                isMedia = true,
            )
            return@forEach
        }
        item?.let { items += it }
        seenMessages += ChannelReconciledMessageEntity(
            passId = passId,
            chatId = chatId,
            messageId = messageId,
            isMedia = item != null,
        )
    }
    val position = resolveReconciliationCursor(
        nextFromMessageId = nextFromMessageId,
        requestedCursors = attemptedCursors,
    )
    val updatedCursor = previousCursor.copy(
        nextFromMessageId = position.nextFromMessageId,
        complete = position.complete,
        requestedCursors = encodeRequestedCursors(attemptedCursors),
        updatedAt = System.currentTimeMillis(),
    )
    requireClientGeneration(id)
    mediaDao.saveReconciliationPage(
        chatId = chatId,
        passId = passId,
        filter = filter,
        requestedFromMessageId = fromMessageId,
        items = items,
        seenMessages = seenMessages,
        nextCursor = position.nextFromMessageId,
        complete = position.complete,
        requestedCursors = updatedCursor.requestedCursors,
    )
    items.forEach { item ->
        failedDownloads.remove(item.tdlibFileId)
        failedDownloads.remove(item.thumbnailFileId)
    }
    seenMessages.filter { it.isMedia }.forEach { seen ->
        // A protected/incomplete item may become refreshable on the next visible snapshot.
        refreshAttemptedMediaIds.remove("$chatId:${seen.messageId}")
    }
    phase5WorkScheduler.scheduleSmartIndex()
    faceIndexingController.schedule()
    // Indexing is deliberately separate from downloading. The visible grid supplies
    // the download window so thousands of history pages do not saturate TDLib.
    val total = response.optInt("total_count", -1).takeIf { it >= 0 }
    mutableSyncState.value = mutableSyncState.value.copy(
        status = ChannelSyncStatus.SYNCING,
        chatId = chatId,
        indexedCount = mediaDao.count(),
        totalMessages = total,
        message = "Indexed ${items.size} messages from this page.",
    )
    return updatedCursor
}

internal fun AndroidTdlibController.historyRequest(
    chatId: Long,
    fromMessageId: Long,
    limit: Int,
    filter: String,
): JSONObject = JSONObject()
    .put("@type", "searchChatMessages")
    .put("chat_id", chatId)
    .put("topic_id", JSONObject.NULL)
    .put("query", "")
    .put("sender_id", JSONObject.NULL)
    .put("from_message_id", fromMessageId)
    .put("offset", 0)
    .put("limit", limit)
    .put("filter", JSONObject().put("@type", filter))

internal fun AndroidTdlibController.onNewMessage(message: JSONObject, expectedClientId: Int) {
    if (clientId != expectedClientId) return
    scope.launch {
        if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return@launch
        try {
            indexMessage(message, expectedClientId)
        } catch (error: Exception) {
            // A malformed live update must not stop the receive loop or background sync.
        }
    }
}

internal fun AndroidTdlibController.onMessageChanged(chatId: Long, messageId: Long, expectedClientId: Int) {
    if (chatId == 0L || messageId == 0L || chatId != channelId ||
        clientId != expectedClientId
    ) return
    scope.launch {
        if (clientId != expectedClientId) return@launch
        try {
            val message = request(
                expectedClientId,
                JSONObject()
                    .put("@type", "getMessage")
                    .put("chat_id", chatId)
                    .put("message_id", messageId),
            )
            if (clientId != expectedClientId) return@launch
            if (message.optLong("chat_id", 0L) != chatId ||
                message.optLong("id", 0L) != messageId
            ) {
                throw IllegalStateException("TDLib returned a different channel message.")
            }
            indexMessage(message, expectedClientId)
        } catch (error: TdlibRequestException) {
            // A missing remote message is reconciled only after a complete clean pass.
            if (error.code == 404 && clientId == expectedClientId) {
                try {
                    mediaDao.markReconciliationDirty(chatId, System.currentTimeMillis())
                } catch (_: Exception) {
                    return@launch
                }
                if (clientId == expectedClientId) syncChannel()
            }
        } catch (error: Exception) {
            // The next sync/page or a subsequent update can retry this refresh.
        }
    }
}

internal suspend fun AndroidTdlibController.indexMessage(message: JSONObject, expectedClientId: Int) {
    if (clientId != expectedClientId || closeRequested.get() || logoutInProgress.get()) return
    val chatId = channelId ?: return
    if (message.optLong("chat_id", 0L) != chatId) return
    val messageId = message.optLong("id", 0L)
    if (!isPersistentTdlibMessageId(messageId)) return
    val item = mapGalleryMessageForSync(expectedClientId, message, chatId)
    if (item == null) {
        // Invalidate any active snapshot before scheduling a fresh full pass. Invalid
        // gallery payloads are protected by that pass rather than written over cached rows.
        if (clientId != expectedClientId) return
        mediaDao.saveLiveMessage(chatId, messageId, null)
        if (clientId == expectedClientId) syncChannel()
        return
    }
    if (clientId != expectedClientId) return
    val invalidatedPass = mediaDao.saveLiveMessage(chatId, messageId, item)
    if (clientId != expectedClientId) return
    if (invalidatedPass) syncChannel()
    phase5WorkScheduler.scheduleSmartIndex()
    faceIndexingController.schedule()
}
