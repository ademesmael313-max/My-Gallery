package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class StoryPlaybackTest {
    @Test
    fun `story taps and swipes wrap in both directions`() {
        assertEquals(1, storyDestination(0, 1, 3))
        assertEquals(2, storyDestination(1, 1, 3))
        assertEquals(0, storyDestination(2, 1, 3))
        assertEquals(2, storyDestination(0, -1, 3))
        assertEquals(0, storyDestination(2, -2, 3))
        assertEquals(2, storyDestination(2, -3, 3))
    }

    @Test
    fun `a single story remains on its only item`() {
        assertEquals(0, storyDestination(0, 1, 1))
        assertEquals(0, storyDestination(0, -1, 1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an empty story is rejected`() {
        storyDestination(0, 1, 0)
    }
}
