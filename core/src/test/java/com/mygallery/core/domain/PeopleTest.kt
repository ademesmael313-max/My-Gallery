package com.mygallery.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleTest {
    @Test
    fun `cosine and normalization handle identity vectors and zero vectors`() {
        assertEquals(1f, cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(2f, 0f)), 0.0001f)
        assertEquals(-1f, cosineSimilarity(floatArrayOf(1f, 0f), floatArrayOf(-2f, 0f)), 0.0001f)
        assertEquals(0f, cosineSimilarity(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f)), 0f)
        assertTrue(normalizeEmbedding(floatArrayOf(3f, 4f)).contentEquals(floatArrayOf(0.6f, 0.8f)))
        assertTrue(normalizeEmbedding(floatArrayOf(0f, 0f)).contentEquals(floatArrayOf(0f, 0f)))
    }

    @Test
    fun `grouping returns string assignments and persists created people separately`() {
        val result = groupFaces(
            faces = listOf(
                face("m1", "f1", 1f, 0f),
                face("m2", "f2", 0.99f, 0.01f),
                face("m3", "f3", 0f, 1f),
            ),
            threshold = 0.90f,
            newPersonId = { index -> "p$index" },
            newPersonName = { index -> "Person $index" },
        )

        assertEquals(listOf("p1", "p1", "p2"), result.assignments.map { it.personId })
        assertEquals(listOf("p1", "p2"), result.createdPeople.map { it.id })
        assertEquals(listOf("Person 1", "Person 2"), result.createdPeople.map { it.name })
        assertTrue(result.assignments.all { it.personId.isNotEmpty() })
    }

    @Test
    fun `existing representatives are reused and hidden people are not selected`() {
        val result = groupFaces(
            faces = listOf(face("m1", "f1", 1f, 0f), face("m2", "f2", 0f, 1f)),
            existingPeople = listOf(
                Person("visible", "Alice"),
                Person("hidden", "Hidden", hidden = true),
            ),
            representatives = mapOf(
                "visible" to floatArrayOf(1f, 0f),
                "hidden" to floatArrayOf(0f, 1f),
            ),
            threshold = 0.90f,
            newPersonId = { "new-${it}" },
        )

        assertEquals("visible", result.assignments[0].personId)
        assertTrue(result.assignments[1].personId.startsWith("new-"))
        assertTrue(result.createdPeople.none { it.id == "hidden" })
    }

    @Test
    fun `prior automatic assignment survives without another representative`() {
        val result = groupFaces(
            faces = listOf(
                face("m1", "f1", 1f, 0f).copy(personId = "existing"),
                face("m1", "f2", 0f, 1f).copy(personId = "existing"),
            ),
            existingPeople = listOf(Person("existing", "Alice")),
        )

        assertEquals(listOf("existing", "existing"), result.assignments.map { it.personId })
        assertTrue(result.createdPeople.isEmpty())
    }

    @Test
    fun `hidden prior assignment is preserved without automatic matching to hidden people`() {
        val result = groupFaces(
            faces = listOf(
                face("m1", "f1", 1f, 0f).copy(personId = "hidden"),
                face("m1", "f2", 0f, 1f),
            ),
            existingPeople = listOf(Person("hidden", "Hidden", hidden = true)),
            representatives = mapOf("hidden" to floatArrayOf(1f, 0f)),
            threshold = 0.90f,
            newPersonId = { "new-${it}" },
        )

        assertEquals("hidden", result.assignments[0].personId)
        assertTrue(result.assignments[1].personId.startsWith("new-"))
        assertTrue(result.createdPeople.none { it.id == "hidden" })
    }

    @Test
    fun `people query ANDs full names and leaves remaining photo text`() {
        val people = listOf(Person("a", "Alice"), Person("b", "Bob"))
        val query = parsePeopleQuery("Alice and Bob beach", people)

        assertEquals(setOf("a", "b"), query.personIds.toSet())
        assertEquals("beach", query.remainingQuery)
        assertEquals(listOf("Alice"), personNameMatches("ali", people).map { it.name })
        assertEquals("Ali", parsePeopleQuery("Ali", people).remainingQuery)
    }

    private fun face(mediaId: String, key: String, x: Float, y: Float) = FaceEmbedding(
        mediaId = mediaId,
        faceKey = key,
        values = floatArrayOf(x, y),
        thumbnail = byteArrayOf(1),
    )
}
