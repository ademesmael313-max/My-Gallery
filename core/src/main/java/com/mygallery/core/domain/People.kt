package com.mygallery.core.domain

import java.util.Locale

/** A local, user-editable group of face embeddings. Names are never sent to a service. */
data class Person(
    val id: String,
    val name: String,
    val hidden: Boolean = false,
    val mediaIds: List<String> = emptyList(),
    /** Decrypted only in memory for the round thumbnail; Room stores ciphertext. */
    val thumbnail: ByteArray? = null,
    val faceCount: Int = mediaIds.size,
)

data class FaceEmbedding(
    val mediaId: String,
    val faceKey: String,
    val values: FloatArray,
    val thumbnail: ByteArray,
    /** Optional previous automatic assignment; manual corrections live in Room. */
    val personId: String = "",
) {
    init {
        require(values.isNotEmpty()) { "A face embedding cannot be empty." }
    }
}

data class FaceAssignment(
    val mediaId: String,
    val faceKey: String,
    val personId: String,
)

data class PersonFace(
    val personId: String,
    val mediaId: String,
    val faceKey: String,
    val thumbnail: ByteArray?,
)

data class FaceGroupingResult(
    val assignments: List<FaceAssignment>,
    val createdPeople: List<Person>,
)

/** Cosine similarity is used because the selected embedder produces identity vectors. */
fun cosineSimilarity(first: FloatArray, second: FloatArray): Float {
    require(first.size == second.size) { "Embedding dimensions do not match." }
    if (first.isEmpty()) return 0f
    var dot = 0.0
    var firstNorm = 0.0
    var secondNorm = 0.0
    for (index in first.indices) {
        val a = first[index].toDouble()
        val b = second[index].toDouble()
        dot += a * b
        firstNorm += a * a
        secondNorm += b * b
    }
    if (firstNorm == 0.0 || secondNorm == 0.0) return 0f
    return (dot / (kotlin.math.sqrt(firstNorm) * kotlin.math.sqrt(secondNorm))).toFloat()
}

fun normalizeEmbedding(values: FloatArray): FloatArray {
    require(values.isNotEmpty()) { "A face embedding cannot be empty." }
    val norm = kotlin.math.sqrt(values.sumOf { it.toDouble() * it.toDouble() })
    if (norm == 0.0 || !norm.isFinite()) return FloatArray(values.size)
    return FloatArray(values.size) { (values[it] / norm.toFloat()) }
}

/**
 * Conservative greedy grouping. Existing people are never renamed or hidden by this function.
 * The optional representative map lets the caller use the newest stored embedding for each person.
 * Manual corrections are deliberately applied by the storage service after this automatic pass.
 */
fun groupFaces(
    faces: List<FaceEmbedding>,
    existingPeople: List<Person> = emptyList(),
    threshold: Float = 0.60f,
    newPersonId: (Int) -> String = { index -> "person-$index" },
    newPersonName: (Int) -> String = { index -> "Person $index" },
    representatives: Map<String, FloatArray> = emptyMap(),
): FaceGroupingResult {
    require(threshold in -1f..1f)
    val people = existingPeople.toMutableList()
    val vectors = representatives.filterValues { it.isNotEmpty() }.toMutableMap()
    // A caller may supply only people and faces; in that case use the first face for each person.
    for (face in faces) {
        if (face.personId.isNotEmpty() && face.personId !in vectors &&
            people.any { it.id == face.personId }
        ) {
            vectors[face.personId] = face.values
        }
    }
    val result = mutableListOf<FaceAssignment>()
    val createdPeople = mutableListOf<Person>()
    val usedIds = people.map { it.id }.toMutableSet()
    var nextId = people.size + 1

    for (face in faces) {
        val existingId = face.personId.takeIf { id ->
            // A prior assignment is authoritative even when this is the person's first face in
            // the current batch and no representative vector was supplied. Hidden people are
            // still excluded below from automatic matching, but their existing assignments must
            // not be turned into a new visible group during re-indexing.
            id.isNotEmpty() && people.any { it.id == id }
        }
        if (existingId != null) {
            result += FaceAssignment(face.mediaId, face.faceKey, existingId)
            continue
        }

        var bestPersonId: String? = null
        var bestSimilarity = -1f
        for (person in people) {
            if (person.hidden) continue
            val representative = vectors[person.id] ?: continue
            if (representative.size != face.values.size) continue
            val similarity = cosineSimilarity(face.values, representative)
            if (similarity >= threshold && (bestPersonId == null || similarity > bestSimilarity)) {
                bestSimilarity = similarity
                bestPersonId = person.id
            }
        }

        val assignedPersonId = bestPersonId ?: run {
            var index = nextId
            var id = newPersonId(index)
            while (id in usedIds) {
                index++
                id = newPersonId(index)
            }
            nextId = index + 1
            usedIds += id
            val person = Person(id = id, name = newPersonName(index))
            people += person
            createdPeople += person
            vectors[id] = face.values
            id
        }
        result += FaceAssignment(face.mediaId, face.faceKey, assignedPersonId)
    }
    return FaceGroupingResult(result, createdPeople)
}

/** List-returning convenience API for callers that only need assignments. */
fun groupFaceEmbeddings(
    faces: List<FaceEmbedding>,
    existingPeople: List<Person> = emptyList(),
    threshold: Float = 0.60f,
    newPersonId: (Int) -> String = { index -> "person-$index" },
    newPersonName: (Int) -> String = { index -> "Person $index" },
    representatives: Map<String, FloatArray> = emptyMap(),
): List<FaceAssignment> = groupFaces(
    faces = faces,
    existingPeople = existingPeople,
    threshold = threshold,
    newPersonId = newPersonId,
    newPersonName = newPersonName,
    representatives = representatives,
).assignments

data class PeopleQuery(
    val personIds: List<String>,
    val remainingQuery: String,
)

/**
 * Finds known person names in a free-text query. Multiple names are ANDed: "Alice and Bob"
 * means photos containing both people, not photos containing either one.
 */
fun parsePeopleQuery(query: String, people: List<Person>): PeopleQuery {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty() || people.isEmpty()) return PeopleQuery(emptyList(), normalizedQuery)
    val candidates = people.filter { !it.hidden && it.name.isNotBlank() }
        .map { person -> person.id to person.name.trim() }
        .sortedByDescending { it.second.length }
    val matches = mutableListOf<Triple<Int, Int, String>>()
    val occupied = BooleanArray(normalizedQuery.length)
    for ((id, name) in candidates) {
        val regex = Regex(
            "(?<![\\p{L}\\p{N}])" + Regex.escape(name) + "(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE,
        )
        for (match in regex.findAll(normalizedQuery)) {
            val range = match.range
            if ((range.first until range.last + 1).any { occupied[it] }) continue
            for (index in range) occupied[index] = true
            matches += Triple(range.first, range.last + 1, id)
        }
    }
    if (matches.isEmpty()) {
        // In the explicit People filter, a partial name is also a useful query. Full names in
        // ordinary search remain unambiguous and do not hijack caption/file-name searches.
        return PeopleQuery(emptyList(), normalizedQuery)
    }
    val remaining = buildString {
        var cursor = 0
        for ((start, end, _) in matches.sortedBy { it.first }) {
            append(normalizedQuery, cursor, start)
            cursor = end
        }
        append(normalizedQuery, cursor, normalizedQuery.length)
    }
    val cleaned = remaining
        .replace(Regex("(?i)\\b(and|with|plus)\\b|[+&,]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    return PeopleQuery(matches.map { it.third }.distinct(), cleaned)
}

fun personNameMatches(query: String, people: List<Person>): List<Person> {
    val normalized = query.trim().lowercase(Locale.ROOT)
    if (normalized.isEmpty()) return emptyList()
    return people.filter { !it.hidden && it.name.lowercase(Locale.ROOT).contains(normalized) }
}
