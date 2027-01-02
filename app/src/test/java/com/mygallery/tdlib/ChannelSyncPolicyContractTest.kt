package com.mygallery.tdlib

import androidx.work.ExistingWorkPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelSyncPolicyContractTest {
    @Test
    fun `channel sync drops failed and cancelled prerequisites`() {
        assertEquals(
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            CHANNEL_SYNC_EXISTING_WORK_POLICY,
        )
    }
}
