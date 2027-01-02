package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoDurationTest {
    @Test
    fun `duration labels handle minutes hours and unknown values`() {
        assertEquals("00:00", formatVideoDuration(0L))
        assertEquals("00:00", formatVideoDuration(-1L))
        assertEquals("01:05", formatVideoDuration(65L))
        assertEquals("12:34", formatVideoDuration(754L))
        assertEquals("1:00:00", formatVideoDuration(3_600L))
        assertEquals("1:01:01", formatVideoDuration(3_661L))
    }
}
