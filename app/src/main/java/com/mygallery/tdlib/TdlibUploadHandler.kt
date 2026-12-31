package com.mygallery.tdlib

import com.mygallery.core.backup.backupIdempotencyTokenFromCaption
import com.mygallery.core.domain.PortableArchiveCodec
import com.mygallery.core.tdlib.DOCUMENT_POSTING_PERMISSION_MESSAGE
import com.mygallery.core.tdlib.isExpectedRemoteFile
import com.mygallery.core.tdlib.isExpectedRemoteUniqueFile
import com.mygallery.core.tdlib.isDownloadableRemoteId
import com.mygallery.core.tdlib.isValidRemoteUniqueId
import com.mygallery.core.tdlib.paginateGetChatHistory
import com.mygallery.core.tdlib.SavedMessagesArchive
import com.mygallery.core.tdlib.UploadedDocument
import com.mygallery.core.tdlib.isPersistentTdlibMessageId
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

/** Internal document and portable-archive upload/recovery handling. */

internal suspend fun AndroidTdlibController.canPostDocumentsImpl(): Boolean {
    val id = requireClient()
    val chatId = channelId ?: return false
    return hasDocumentPostingPermission(id, chatId)
}

/** Shared by the rights preview and the send boundary; ordinary member permissions do not apply. */

internal suspend fun AndroidTdlibController.hasDocumentPostingPermission(id: Int, chatId: Long): Boolean {
    val chat = request(id, JSONObject().put("@type", "getChat").put("chat_id", chatId))
    return supergroupAllowsDocumentPosting(chat) { supergroupId ->
        request(
            id,
            JSONObject()
                .put("@type", "getSupergroup")
                .put("supergroup_id", supergroupId),
        )
    }
}

internal suspend fun AndroidTdlibController.uploadDocumentImpl(
    path: String,
    fileName: String,
    mimeType: String,
    onProgress: suspend (Int) -> Unit,
    onMessageSent: suspend (Long) -> Unit,
    caption: String,
    onSendStarted: suspend () -> Unit,
): UploadedDocument {
    val source = File(path)
    if (!source.isFile || source.length() <= 0L) {
        throw IllegalArgumentException("The selected photo is not a readable file.")
    }
    val id = requireClient()
    val chatId = channelId
        ?: throw IllegalStateException("Resolve the channel before starting a backup.")
    if (!hasDocumentPostingPermission(id, chatId)) {
        throw SecurityException(DOCUMENT_POSTING_PERMISSION_MESSAGE)
    }

    // v1.8.72 wraps inputFileLocal in inputDocument; using the older direct form silently
    // produces an invalid request. A null thumbnail and disabled type detection keep this an
    // original document upload rather than Telegram's compressed messagePhoto representation.
    val inputDocument = JSONObject()
        .put("@type", "inputDocument")
        .put(
            "document",
            JSONObject().put("@type", "inputFileLocal").put("path", source.absolutePath),
        )
        .put("thumbnail", JSONObject.NULL)
        .put("disable_content_type_detection", true)
    val content = JSONObject()
        .put("@type", "inputMessageDocument")
        .put("document", inputDocument)
        .put(
            "caption",
            JSONObject()
                .put("@type", "formattedText")
                .put("text", caption.ifBlank { fileName.ifBlank { source.name } })
                .put("entities", org.json.JSONArray()),
        )
    // Persist the attempt immediately before the native send. A crash after this callback is
    // recoverable through the caption marker and TDLib's local outgoing-message database.
    onSendStarted()
    val response = request(
        id,
        JSONObject()
            .put("@type", "sendMessage")
            .put("chat_id", chatId)
            .put("topic_id", JSONObject.NULL)
            .put("reply_to", JSONObject.NULL)
            .put("options", JSONObject.NULL)
            .put("reply_markup", JSONObject.NULL)
            .put("input_message_content", content),
        // Never automatically repeat a send after an ambiguous flood/network response.
        allowFloodWait = false,
    )
    val messageId = response.optLong("id", 0L)
    if (messageId == 0L) throw IllegalStateException("TDLib did not return an uploaded message ID.")
    onMessageSent(messageId)
    return awaitVerifiedDocument(
        id, chatId, messageId, source.length(), mimeType, onProgress, onMessageSent,
    )
}

internal suspend fun AndroidTdlibController.findUploadedDocumentImpl(
    idempotencyToken: String,
    expectedSize: Long,
    onProgress: suspend (Int) -> Unit,
    onMessageSent: suspend (Long) -> Unit,
): UploadedDocument? {
    require(idempotencyToken.isNotBlank()) { "A backup idempotency token is required." }
    val id = requireClient()
    val chatId = channelId
        ?: throw IllegalStateException("Resolve the channel before recovering a document.")

    // TDLib's message database restores interrupted sends. only_local also sees an outgoing
    // temporary message before it becomes searchable on the server.
    val localResponse = request(
        id,
        JSONObject()
            .put("@type", "getChatHistory")
            .put("chat_id", chatId)
            .put("from_message_id", 0L)
            .put("offset", 0)
            .put("limit", 100)
            .put("only_local", true),
    )
    val localCandidates = backupCandidates(
        localResponse.optJSONArray("messages")?.messages().orEmpty(),
        chatId,
        idempotencyToken,
    )
    val localCandidate = selectBackupCandidate(localCandidates)
    if (localCandidate != null && !isFailedBackupMessage(localCandidate)) {
        return recoverBackupDocument(
            id, chatId, localCandidate, expectedSize, onProgress, onMessageSent,
        )
    }

    val searchResponse = request(
        id,
        JSONObject()
            .put("@type", "searchChatMessages")
            .put("chat_id", chatId)
            .put("topic_id", JSONObject.NULL)
            .put("query", idempotencyToken)
            .put("sender_id", JSONObject.NULL)
            .put("from_message_id", 0L)
            .put("offset", 0)
            .put("limit", 100)
            .put("filter", JSONObject.NULL),
    )
    val found = searchResponse.optJSONArray("messages")?.messages().orEmpty()
    if (found.size >= 100) {
        // Failing closed is intentional: a truncated search must never authorize a new send.
        throw IllegalStateException("Too many possible backup matches; reconciliation is required.")
    }
    var remoteCandidates = backupCandidates(found, chatId, idempotencyToken)
    if (remoteCandidates.isEmpty()) {
        // This method explicitly searches document file names and captions. It is global, so
        // retain the same chat and exact-marker filters as the chat-scoped search above.
        val outgoingResponse = request(
            id,
            JSONObject()
                .put("@type", "searchOutgoingDocumentMessages")
                .put("query", idempotencyToken)
                .put("limit", 100),
        )
        val outgoing = outgoingResponse.optJSONArray("messages")?.messages().orEmpty()
        if (outgoing.size >= 100) {
            throw IllegalStateException("Too many possible backup matches; reconciliation is required.")
        }
        remoteCandidates = backupCandidates(outgoing, chatId, idempotencyToken)
    }
    val remoteCandidate = selectBackupCandidate(remoteCandidates)
    val candidate = when {
        remoteCandidate != null && !isFailedBackupMessage(remoteCandidate) -> remoteCandidate
        localCandidate != null -> localCandidate
        else -> remoteCandidate
    }
    if (candidate != null) {
        return recoverBackupDocument(
            id, chatId, candidate, expectedSize, onProgress, onMessageSent,
        )
    }
    return null
}

internal fun AndroidTdlibController.backupCandidates(
    messages: List<JSONObject>,
    chatId: Long,
    idempotencyToken: String,
): List<JSONObject> = messages.filter { message ->
    if (message.optLong("chat_id", 0L) != chatId) return@filter false
    val content = message.optJSONObject("content") ?: return@filter false
    if (content.optString("@type", "") != "messageDocument") return@filter false
    val caption = content.optJSONObject("caption")?.optString("text", "").orEmpty()
    backupIdempotencyTokenFromCaption(caption) == idempotencyToken
}

internal fun AndroidTdlibController.selectBackupCandidate(candidates: List<JSONObject>): JSONObject? {
    val usable = candidates.filterNot(::isFailedBackupMessage)
    if (usable.size > 1) {
        throw IllegalStateException("Multiple documents match the backup marker; reconciliation is required.")
    }
    return usable.firstOrNull() ?: candidates.firstOrNull()
}

internal fun AndroidTdlibController.isFailedBackupMessage(message: JSONObject): Boolean =
    message.optJSONObject("sending_state")?.optString("@type", "") ==
        "messageSendingStateFailed"

internal suspend fun AndroidTdlibController.recoverBackupDocument(
    id: Int,
    chatId: Long,
    candidate: JSONObject,
    expectedSize: Long,
    onProgress: suspend (Int) -> Unit,
    onMessageSent: suspend (Long) -> Unit,
): UploadedDocument {
    val messageId = candidate.optLong("id", 0L)
    if (messageId == 0L) throw IllegalStateException("TDLib returned a message without an ID.")
    if (isFailedBackupMessage(candidate)) {
        val state = candidate.optJSONObject("sending_state")
        if (state?.optBoolean("can_retry", false) != true) {
            throw IllegalStateException("TDLib cannot retry the interrupted document automatically.")
        }
        if (state.optBoolean("need_another_sender", false) ||
            state.optBoolean("need_another_reply_quote", false) ||
            state.optBoolean("need_drop_reply", false) ||
            state.optLong("required_paid_message_star_count", 0L) != 0L ||
            state.optDouble("retry_after", 0.0) > 0.0
        ) {
            throw IllegalStateException("TDLib requires new send options before retrying this document.")
        }
        val failure = state.optJSONObject("error")?.optString("message", "").orEmpty().uppercase()
        if (listOf("NETWORK", "TIMEOUT", "CONNECTION", "UNAVAILABLE", "FLOOD_WAIT").any {
                failure.contains(it)
            }
        ) {
            throw IllegalStateException("The interrupted send has an ambiguous network result; reconcile manually.")
        }
        // resendMessages replaces the failed temporary message; it does not create a second
        // posted copy. Do not automatically repeat this request after an ambiguous response.
        val response = request(
            id,
            JSONObject()
                .put("@type", "resendMessages")
                .put("chat_id", chatId)
                .put("message_ids", org.json.JSONArray(listOf(messageId)))
                .put("quote", JSONObject.NULL)
                .put("paid_message_star_count", 0L),
            allowFloodWait = false,
        )
        val resent = response.optJSONArray("messages")?.messages()?.firstOrNull()
            ?: throw IllegalStateException("TDLib did not return the resent document.")
        val resentId = resent.optLong("id", 0L)
        if (resentId == 0L) throw IllegalStateException("TDLib returned an invalid resent message ID.")
        if (resentId != 0L) onMessageSent(resentId)
        return awaitVerifiedDocument(
            id, chatId, resentId, expectedSize, "", onProgress, onMessageSent,
        )
    }
    if (messageId != 0L) onMessageSent(messageId)
    return awaitVerifiedDocument(
        id, chatId, messageId, expectedSize, "", onProgress, onMessageSent,
    )
}

internal suspend fun AndroidTdlibController.verifyDocumentImpl(messageId: Long, expectedSize: Long): UploadedDocument {
    val id = requireClient()
    val chatId = channelId
        ?: throw IllegalStateException("Resolve the channel before verifying a document.")
    return awaitVerifiedDocument(id, chatId, messageId, expectedSize, "", {})
}

internal suspend fun AndroidTdlibController.awaitVerifiedDocument(
    id: Int,
    chatId: Long,
    messageId: Long,
    expectedSize: Long,
    mimeType: String,
    onProgress: suspend (Int) -> Unit,
    onMessageResolved: suspend (Long) -> Unit = {},
): UploadedDocument {
    require(expectedSize > 0L) { "A positive source size is required for verification." }
    var resolvedMessageId = messageId
    var notifiedMessageId = if (isPersistentTdlibMessageId(messageId)) messageId else 0L
    val deadline = System.currentTimeMillis() + 300_000L
    while (System.currentTimeMillis() < deadline) {
        val message = try {
            request(
                id,
                JSONObject()
                    .put("@type", "getMessage")
                    .put("chat_id", chatId)
                    .put("message_id", resolvedMessageId),
            )
        } catch (error: TdlibRequestException) {
            // A temporary outgoing ID can be unresolved until TDLib assigns the server ID.
            if (!isPersistentTdlibMessageId(resolvedMessageId) && error.code == 404) {
                delay(1_000L)
                continue
            }
            throw error
        }
        requireClientGeneration(id)
        if (message.optLong("chat_id", 0L) != chatId) {
            throw IllegalStateException("TDLib returned a document from a different chat.")
        }
        val actualMessageId = message.optLong("id", 0L)
        if (actualMessageId == 0L) {
            throw IllegalStateException("TDLib returned a document without a message ID.")
        }
        val actualIsPersistent = isPersistentTdlibMessageId(actualMessageId)
        val temporaryToPersistent = !isPersistentTdlibMessageId(resolvedMessageId) && actualIsPersistent
        if (actualMessageId != resolvedMessageId && !temporaryToPersistent) {
            throw IllegalStateException("TDLib returned a different document message.")
        }
        if (actualIsPersistent || temporaryToPersistent) {
            resolvedMessageId = actualMessageId
        }
        if (actualIsPersistent && notifiedMessageId != actualMessageId) {
            onMessageResolved(actualMessageId)
            notifiedMessageId = actualMessageId
        }
        val sendingState = message.optJSONObject("sending_state")?.optString("@type", "")
        if (sendingState == "messageSendingStateFailed") {
            throw IllegalStateException("TDLib could not send the document.")
        }
        val file = message.optJSONObject("content")
            ?.optJSONObject("document")
            ?.optJSONObject("document")
        val remote = file?.optJSONObject("remote")
        val remoteFileId = remote?.optString("id", "").orEmpty()
        val remoteUniqueId = remote?.optString("unique_id", "").orEmpty()
        val remoteComplete = remote?.optBoolean("is_uploading_completed", false) == true
        if (remoteComplete && (!isDownloadableRemoteId(remoteFileId) ||
                !isValidRemoteUniqueId(remoteUniqueId))
        ) {
            throw IllegalStateException("TDLib returned an incomplete or unsupported uploaded remote identity.")
        }
        val uploadedSize = remote?.optLong("uploaded_size", 0L) ?: 0L
        val fileSize = file?.optLong("size", 0L) ?: 0L
        val progressBytes = if (uploadedSize > 0L) uploadedSize else if (remoteComplete) fileSize else 0L
        if (progressBytes > 0L) {
            onProgress(((progressBytes.toDouble() / expectedSize.coerceAtLeast(1L)) * 100).toInt()
                .coerceIn(5, 99))
        }
        val sizeMatches = (uploadedSize > 0L || fileSize > 0L) &&
            (uploadedSize <= 0L || uploadedSize == expectedSize) &&
            (fileSize <= 0L || fileSize == expectedSize)
        if (remoteComplete && remoteFileId.isNotEmpty() && remoteUniqueId.isNotEmpty() &&
            sizeMatches && actualIsPersistent
        ) {
            return UploadedDocument(
                messageId = actualMessageId,
                fileId = file.optInt("id", 0),
                remoteUniqueId = remoteUniqueId,
                remoteFileId = remoteFileId,
                byteCount = if (fileSize > 0L) fileSize else uploadedSize,
            )
        }
        delay(1_000L)
    }
    throw IllegalStateException(
        "The document upload could not be verified; the local file was kept. " +
            "Expected $expectedSize bytes${if (mimeType.isBlank()) "" else " ($mimeType)"}.",
    )
}

internal suspend fun AndroidTdlibController.uploadSavedMessagesArchiveImpl(
    path: String,
    archiveId: String,
    sha256: String,
): SavedMessagesArchive {
    val source = File(path)
    require(source.isFile && source.length() > 0L) { "The portable archive is not readable." }
    val marker = PortableArchiveCodec.caption(archiveId, sha256)
    require(PortableArchiveCodec.sha256(source) == sha256) {
        "The local archive hash changed before upload."
    }
    val id = requireClient()
    val chatId = savedMessagesChatId(id)
    val inputDocument = JSONObject()
        .put("@type", "inputDocument")
        .put(
            "document",
            JSONObject().put("@type", "inputFileLocal").put("path", source.absolutePath),
        )
        .put("thumbnail", JSONObject.NULL)
        .put("disable_content_type_detection", true)
    val content = JSONObject()
        .put("@type", "inputMessageDocument")
        .put("document", inputDocument)
        .put(
            "caption",
            JSONObject()
                .put("@type", "formattedText")
                .put("text", marker)
                .put("entities", org.json.JSONArray()),
        )
    val response = request(
        id,
        JSONObject()
            .put("@type", "sendMessage")
            .put("chat_id", chatId)
            .put("topic_id", JSONObject.NULL)
            .put("reply_to", JSONObject.NULL)
            .put("options", JSONObject.NULL)
            .put("reply_markup", JSONObject.NULL)
            .put("input_message_content", content),
        allowFloodWait = false,
    )
    val messageId = response.optLong("id", 0L)
    if (messageId == 0L) throw IllegalStateException("TDLib did not return a Saved Messages ID.")
    val uploaded = awaitVerifiedDocument(
        id = id,
        chatId = chatId,
        messageId = messageId,
        expectedSize = source.length(),
        mimeType = "application/zip",
        onProgress = {},
        onMessageResolved = {},
    )
    val sent = request(
        id,
        JSONObject().put("@type", "getMessage").put("chat_id", chatId).put("message_id", uploaded.messageId),
    )
    val saved = savedArchiveFromMessage(sent, expectedChatId = chatId)
        ?: throw IllegalStateException("The Saved Messages marker could not be verified.")
    require(saved.reference.archiveId == archiveId && saved.reference.sha256 == sha256) {
        "The uploaded Saved Messages marker does not match the archive."
    }
    return saved.copy(
        byteCount = if (saved.byteCount > 0L) saved.byteCount else source.length(),
        remoteUniqueId = uploaded.remoteUniqueId.ifEmpty { saved.remoteUniqueId },
        remoteFileId = uploaded.remoteFileId.ifEmpty { saved.remoteFileId },
    )
}

internal suspend fun AndroidTdlibController.listSavedMessagesArchivesImpl(): List<SavedMessagesArchive> {
    val id = requireClient()
    val chatId = savedMessagesChatId(id)
    val found = linkedMapOf<Long, SavedMessagesArchive>()
    paginateGetChatHistory(
        fetchPage = { cursor ->
            request(
                id,
                JSONObject()
                    .put("@type", "getChatHistory")
                    .put("chat_id", chatId)
                    .put("from_message_id", cursor)
                    .put("offset", 0)
                    .put("limit", 100)
                    .put("only_local", false),
            ).optJSONArray("messages")?.messages().orEmpty()
        },
        messageId = { it.optLong("id", 0L) },
        onPage = { messages ->
            messages.forEach { message ->
                savedArchiveFromMessage(message, expectedChatId = chatId)?.let {
                    found[it.messageId] = it
                }
            }
        },
        maxPages = MAX_SAVED_HISTORY_PAGES,
    )
    return found.values.sortedByDescending { it.messageId }
}

internal suspend fun AndroidTdlibController.downloadSavedMessagesArchiveImpl(archive: SavedMessagesArchive): String {
    val generation = directDownloadGeneration.get()
    return directDownloadMutex.withLock {
        requireDirectDownloadGeneration(generation)
        downloadSavedMessagesArchiveResolved(archive)
    }
}

internal suspend fun AndroidTdlibController.downloadSavedMessagesArchiveResolved(archive: SavedMessagesArchive): String {
    require(archive.chatId != 0L && isPersistentTdlibMessageId(archive.messageId))
    val id = requireClient()
    val message = request(
        id,
        JSONObject()
            .put("@type", "getMessage")
            .put("chat_id", archive.chatId)
            .put("message_id", archive.messageId),
    )
    val saved = savedArchiveFromMessage(message, expectedChatId = archive.chatId)
        ?: throw IllegalStateException("The Saved Messages archive marker is missing or invalid.")
    require(saved.messageId == archive.messageId && saved.reference == archive.reference) {
        "The Saved Messages archive identity changed."
    }
    require(archive.byteCount <= 0L || saved.byteCount <= 0L || saved.byteCount == archive.byteCount) {
        "The Saved Messages archive size changed."
    }
    require(archive.remoteFileId.isEmpty() || saved.remoteFileId.isEmpty() ||
        archive.remoteFileId == saved.remoteFileId) { "The archive remote file ID changed." }
    require(archive.remoteUniqueId.isEmpty() || saved.remoteUniqueId.isEmpty() ||
        archive.remoteUniqueId == saved.remoteUniqueId) { "The archive remote unique ID changed." }
    val documentFile = message.optJSONObject("content")?.optJSONObject("document")
        ?.optJSONObject("document") ?: throw IllegalStateException("The archive document is missing.")
    val documentRemote = documentFile.optJSONObject("remote")
    val expectedRemoteFileId = archive.remoteFileId.takeIf { it.isNotEmpty() }
        ?: saved.remoteFileId.takeIf { it.isNotEmpty() }
        ?: documentRemote?.optString("id", "")?.takeIf { it.isNotEmpty() }
    val expectedRemoteUniqueId = archive.remoteUniqueId.takeIf { it.isNotEmpty() }
        ?: saved.remoteUniqueId.takeIf { it.isNotEmpty() }
        ?: documentRemote?.optString("unique_id", "")?.takeIf { it.isNotEmpty() }
    if (expectedRemoteFileId != null) require(isDownloadableRemoteId(expectedRemoteFileId)) {
        "The archive remote file ID must be a non-URL TDLib download identifier."
    }
    if (expectedRemoteUniqueId != null) require(isValidRemoteUniqueId(expectedRemoteUniqueId)) {
        "The archive remote unique ID is malformed."
    }
    require(expectedRemoteFileId != null) { "The archive has no downloadable remote.id." }
    val fileId = documentFile.optInt("id", 0)
    val resolvedFile = if (fileId > 0) {
        documentFile
    } else {
        request(
            id,
            JSONObject()
                .put("@type", "getRemoteFile")
                .put("remote_file_id", expectedRemoteFileId)
                .put("file_type", JSONObject().put("@type", "fileTypeUnknown")),
        )
    }
    val resolvedRemote = resolvedFile.optJSONObject("remote")
    val actualRemoteFileId = resolvedRemote?.optString("id", "").orEmpty()
    val actualRemoteUniqueId = resolvedRemote?.optString("unique_id", "").orEmpty()
    require(isExpectedRemoteFile(actualRemoteFileId, expectedRemoteFileId)) {
        "TDLib resolved a different archive remote file ID."
    }
    require(isValidRemoteUniqueId(actualRemoteUniqueId)) {
        "TDLib returned an archive without a remote unique ID."
    }
    if (expectedRemoteUniqueId != null) {
        require(isExpectedRemoteUniqueFile(actualRemoteUniqueId, expectedRemoteUniqueId)) {
            "TDLib resolved a different archive remote unique ID."
        }
    }
    val path = downloadFileById(
        id = id,
        fileId = resolvedFile.optInt("id", 0),
        updateGallery = false,
        expectedRemoteFileId = expectedRemoteFileId,
        expectedRemoteUniqueId = expectedRemoteUniqueId ?: actualRemoteUniqueId,
    ) ?: throw IllegalStateException("The Saved Messages archive could not be downloaded completely.")
    val file = File(path)
    requireClientGeneration(id)
    if (archive.byteCount > 0L) require(file.length() == archive.byteCount) {
        "The downloaded archive size does not match its Saved Messages record."
    }
    require(PortableArchiveCodec.sha256(file) == archive.reference.sha256) {
        "The downloaded archive failed SHA-256 verification."
    }
    return path
}

internal suspend fun AndroidTdlibController.savedMessagesChatId(id: Int): Long {
    val me = request(id, JSONObject().put("@type", "getMe"))
    val userId = me.optLong("id", 0L)
    require(userId != 0L) { "TDLib did not return the current user." }
    val chat = request(
        id,
        JSONObject()
            .put("@type", "createPrivateChat")
            .put("user_id", userId)
            .put("force", true),
    )
    return chat.optLong("id", 0L).takeIf { it != 0L }
        ?: throw IllegalStateException("TDLib did not resolve Saved Messages.")
}

internal fun AndroidTdlibController.savedArchiveFromMessage(
    message: JSONObject,
    expectedChatId: Long,
): SavedMessagesArchive? {
    if (message.optLong("chat_id", 0L) != expectedChatId) return null
    val messageId = message.optLong("id", 0L)
    if (!isPersistentTdlibMessageId(messageId)) return null
    val content = message.optJSONObject("content") ?: return null
    if (content.optString("@type", "") != "messageDocument") return null
    val caption = content.optJSONObject("caption")?.optString("text", "").orEmpty()
    val reference = PortableArchiveCodec.parseCaption(caption) ?: return null
    val document = content.optJSONObject("document") ?: return null
    val file = document.optJSONObject("document") ?: return null
    val size = file.optLong("size", 0L).takeIf { it > 0L }
        ?: file.optLong("expected_size", 0L)
    return SavedMessagesArchive(
        chatId = expectedChatId,
        messageId = messageId,
        reference = reference,
        byteCount = size,
        remoteUniqueId = file.optJSONObject("remote")?.optString("unique_id", "").orEmpty(),
        remoteFileId = file.optJSONObject("remote")?.optString("id", "").orEmpty(),
    )
}
