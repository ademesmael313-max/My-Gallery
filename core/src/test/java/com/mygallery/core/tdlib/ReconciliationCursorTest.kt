package com.mygallery.core.tdlib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ReconciliationCursorTest {
    private val cursor100 = 100L shl 20
    private val cursor120 = 120L shl 20
    private val cursor80 = 80L shl 20
    private val cursor81 = 81L shl 20

    @Test
    fun `zero cursor completes a full pass`() {
        val position = resolveReconciliationCursor(0L, setOf(cursor100))

        assertTrue(position.complete)
        assertEquals(0L, position.nextFromMessageId)
    }

    @Test
    fun `new cursor continues a full pass`() {
        val position = resolveReconciliationCursor(cursor80, setOf(cursor100))

        assertFalse(position.complete)
        assertEquals(cursor80, position.nextFromMessageId)
    }

    @Test
    fun `repeated cursor fails instead of authorizing deletion`() {
        try {
            resolveReconciliationCursor(cursor100, setOf(cursor100, cursor80))
            fail("A repeated cursor must not complete reconciliation")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("did not advance"))
        }
    }

    @Test
    fun `an unresolved requested cursor requires a fresh observation pass`() {
        assertTrue(isReconciliationCursorAmbiguous(cursor100, complete = false, requestedCursors = setOf(cursor100)))
        assertFalse(isReconciliationCursorAmbiguous(cursor100, complete = true, requestedCursors = setOf(cursor100)))
        assertFalse(isReconciliationCursorAmbiguous(cursor120, complete = false, requestedCursors = setOf(cursor100)))
    }

    @Test
    fun `raw ids are normalized to the boundary used by the next request`() {
        val position = resolveReconciliationCursor(cursor80 + 1L, setOf(cursor80))

        assertEquals(cursor81, position.nextFromMessageId)
        assertFalse(position.complete)
    }

    @Test
    fun `different raw ids cannot disguise a repeated request boundary`() {
        try {
            resolveReconciliationCursor(cursor80 + 2L, setOf(cursor80 + 1L))
            fail("A rounded repeated cursor must not authorize deletion")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("did not advance"))
        }
    }

    @Test
    fun `malformed durable cursors are rejected at the persistence boundary`() {
        assertTrue(runCatching { parseRequestedCursors("not-a-cursor") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { parseRequestedCursors("-1") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { parseRequestedCursors(" 1048576") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { parseRequestedCursors("+1048576") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { parseRequestedCursors("1048576,1048576") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { encodeRequestedCursors(setOf(3L)) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `requested cursors survive a process restart`() {
        val cursors = setOf(cursor100, cursor80)

        assertEquals(cursors, parseRequestedCursors(encodeRequestedCursors(cursors)))
        assertEquals(emptySet<Long>(), parseRequestedCursors(""))
    }
}
