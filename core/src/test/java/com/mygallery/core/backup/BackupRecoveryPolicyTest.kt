package com.mygallery.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRecoveryPolicyTest {
    @Test
    fun preSendFailureCanRetryButAttemptedSendMustReconcile() {
        assertEquals(
            BackupState.RETRY,
            BackupRecoveryPolicy.retryState(BackupState.FAILED, sendAttempted = false, remoteMessageId = 0L),
        )
        assertEquals(
            BackupState.RECONCILE,
            BackupRecoveryPolicy.retryState(BackupState.FAILED, sendAttempted = true, remoteMessageId = 0L),
        )
        assertEquals(
            BackupState.RECONCILE,
            BackupRecoveryPolicy.retryState(BackupState.PENDING, sendAttempted = false, remoteMessageId = 42L),
        )
    }

    @Test
    fun cancellationNeverTurnsAnAmbiguousAttemptIntoANewSend() {
        assertEquals(
            BackupState.RECONCILE,
            BackupRecoveryPolicy.cancellationState(
                BackupState.UPLOADING,
                sendAttempted = true,
                remoteMessageId = 0L,
                paused = true,
            ),
        )
        assertEquals(
            BackupState.PENDING,
            BackupRecoveryPolicy.cancellationState(
                BackupState.PENDING,
                sendAttempted = false,
                remoteMessageId = 0L,
                paused = true,
            ),
        )
    }

    @Test
    fun permanentFailureAndVerifiedCleanupRemainDistinct() {
        assertEquals(
            BackupState.FAILED,
            BackupRecoveryPolicy.failureState(
                BackupState.RETRY,
                sendAttempted = false,
                remoteMessageId = 0L,
                permanent = true,
            ),
        )
        assertFalse(BackupRecoveryPolicy.canDeleteVerifiedSource(BackupState.UPLOADING, verifiedAt = 10L))
        assertFalse(BackupRecoveryPolicy.canDeleteVerifiedSource(BackupState.VERIFIED, verifiedAt = 0L))
        assertTrue(BackupRecoveryPolicy.canDeleteVerifiedSource(BackupState.VERIFIED, verifiedAt = 10L))
    }
}
