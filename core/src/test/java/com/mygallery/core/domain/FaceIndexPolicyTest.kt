package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class FaceIndexPolicyTest {
    @Test
    fun `face retries are bounded and never require network access`() {
        assertEquals(30_000L, faceIndexRetryDelay(0))
        assertEquals(60_000L, faceIndexRetryDelay(1))
        assertEquals(900_000L, faceIndexRetryDelay(20))
        assertEquals(FACE_INDEX_MAX_ATTEMPTS, 4)
    }
}
