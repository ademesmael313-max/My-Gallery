package com.mygallery.core.backup

/** Pure recovery decisions shared by the Android backup manager and JVM regression tests. */
object BackupRecoveryPolicy {
    fun mayHaveBeenSent(
        state: BackupState,
        sendAttempted: Boolean,
        remoteMessageId: Long,
    ): Boolean = sendAttempted || remoteMessageId != 0L ||
        state == BackupState.UPLOADING || state == BackupState.RECONCILE

    fun retryState(
        state: BackupState,
        sendAttempted: Boolean,
        remoteMessageId: Long,
    ): BackupState = if (mayHaveBeenSent(state, sendAttempted, remoteMessageId)) {
        BackupState.RECONCILE
    } else {
        BackupState.RETRY
    }

    fun cancellationState(
        state: BackupState,
        sendAttempted: Boolean,
        remoteMessageId: Long,
        paused: Boolean,
    ): BackupState = when {
        mayHaveBeenSent(state, sendAttempted, remoteMessageId) -> BackupState.RECONCILE
        paused -> BackupState.PENDING
        else -> BackupState.RETRY
    }

    fun failureState(
        state: BackupState,
        sendAttempted: Boolean,
        remoteMessageId: Long,
        permanent: Boolean,
    ): BackupState = when {
        mayHaveBeenSent(state, sendAttempted, remoteMessageId) -> BackupState.RECONCILE
        permanent -> BackupState.FAILED
        else -> BackupState.RETRY
    }

    fun canDeleteVerifiedSource(state: BackupState, verifiedAt: Long): Boolean =
        state == BackupState.VERIFIED && verifiedAt > 0L
}
