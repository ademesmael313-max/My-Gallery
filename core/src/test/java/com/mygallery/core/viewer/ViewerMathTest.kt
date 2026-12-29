package com.mygallery.core.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerMathTest {
    @Test
    fun `pager direction uses distance and fling velocity at edges`() {
        assertEquals(1, pagerDirection(-30f, 100f, 0f, true, true))
        assertEquals(-1, pagerDirection(30f, 100f, 0f, true, true))
        assertEquals(1, pagerDirection(-2f, 100f, -900f, true, true))
        assertEquals(0, pagerDirection(-30f, 100f, 0f, true, false))
        assertEquals(0, pagerDirection(0f, 100f, 0f, true, true))
    }

    @Test
    fun `pager and pan resistance is bounded and only resists outer edges`() {
        assertEquals(20f, resistPagerOffset(20f, 100f, true, true), 0.001f)
        assertEquals(-30f, resistPagerOffset(-30f, 100f, false, true), 0.001f)
        val edgeResistance = resistPagerOffset(30f, 100f, false, true)
        assertTrue(edgeResistance in 0f..30f)
        assertTrue(edgeResistance < 30f)
        val resisted = resistPagerOffset(-1_000f, 100f, true, true)
        assertTrue(resisted < -100f)
        assertTrue(resisted > -200f)
        assertEquals(20f, resistPan(20f, 20f), 0.001f)
        val panEdge = resistPan(30f, 20f)
        assertTrue(panEdge in 20f..30f)
        assertTrue(panEdge < 30f)
        assertEquals(20f, panFlingTarget(0f, 1_000f, 20f), 0.001f)
        assertTrue(resistPan(Float.MAX_VALUE, 20f).isFinite())
        assertTrue(resistPagerOffset(Float.MAX_VALUE, 100f, true, true).isFinite())
    }

    @Test
    fun `window contains current photo and neighbors without crossing boundaries`() {
        val ids = (0 until 10).map { "id-$it" }
        assertEquals(listOf("id-2", "id-3", "id-4", "id-5", "id-6"), viewerWindow(ids, "id-4"))
        assertEquals(listOf("id-0", "id-1", "id-2"), viewerWindow(ids, "id-0"))
        assertEquals(listOf("missing"), viewerWindow(ids, "missing"))
        assertEquals(listOf("only"), viewerWindow(emptyList(), "only"))
        assertEquals(ids, viewerWindow(ids, "id-4", Int.MAX_VALUE))
        assertEquals(listOf("id-4"), viewerWindow(ids, "id-4", -10))
    }

    @Test
    fun `zoom and dismiss values reject non finite input`() {
        assertEquals(MIN_VIEWER_ZOOM, clampViewerZoom(Float.NaN), 0f)
        assertEquals(MAX_VIEWER_ZOOM, clampViewerZoom(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, clamp01(Float.NaN), 0f)
        assertEquals(0.72f, dismissScale(1f), 0.001f)
        assertEquals(1f, dismissScale(-10f), 0.001f)
        assertTrue(rubberBand(Float.MAX_VALUE, Float.MAX_VALUE).isFinite())
        assertEquals(1f, rubberBand(Float.MAX_VALUE, 1f), 0.001f)
    }

    @Test
    fun `fit size preserves aspect ratio and average color ignores transparency`() {
        val (width, height) = fitViewerSize(200f, 100f, 400, 200)
        assertEquals(200f, width, 0.001f)
        assertEquals(100f, height, 0.001f)
        val portrait = fitViewerSize(200f, 100f, 100, 400)
        assertEquals(25f, portrait.first, 0.001f)
        assertEquals(100f, portrait.second, 0.001f)
        val extreme = fitViewerSize(200f, 100f, 1, 100_000)
        assertEquals(1f / 100_000f, extreme.first / extreme.second, 0.000001f)
        assertTrue(extreme.first <= 200f && extreme.second <= 100f)

        val average = averageArgb(intArrayOf(0x00ffffff.toInt(), 0xffff0000.toInt(), 0xff0000ff.toInt()))
        assertEquals(0xff7f007f.toInt(), average)
        assertNull(averageArgb(intArrayOf(0x00ffffff.toInt())))
    }
}
