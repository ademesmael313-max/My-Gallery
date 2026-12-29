package com.mygallery.data.local

import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleEntitiesTest {
    @Test
    fun `embedding bytes round trip in little endian float format`() {
        val values = floatArrayOf(1f, -2.5f, 0.25f, Float.NaN)
        val decoded = values.toFaceBytes().toFloatArray()

        assertTrue(decoded.indices.all { decoded[it].toRawBits() == values[it].toRawBits() })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid embedding byte count is rejected`() {
        ByteArray(3).toFloatArray()
    }
}
