package com.mygallery.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PeopleDao {
    @Query("SELECT * FROM people WHERE hidden = 0")
    fun peopleFlow(): Flow<List<PersonEntity>>

    @Query("SELECT * FROM people")
    suspend fun allPeople(): List<PersonEntity>

    @Query("SELECT * FROM faces")
    fun facesFlow(): Flow<List<FaceEntity>>

    @Query("SELECT * FROM people WHERE id = :id LIMIT 1")
    suspend fun personById(id: String): PersonEntity?

    @Query("SELECT * FROM faces WHERE person_id = :personId ORDER BY media_id, face_key")
    suspend fun facesForPerson(personId: String): List<FaceEntity>

    @Query("SELECT * FROM faces WHERE media_id = :mediaId ORDER BY face_key")
    suspend fun facesForMedia(mediaId: String): List<FaceEntity>

    @Query("SELECT * FROM face_corrections")
    suspend fun corrections(): List<FaceCorrectionEntity>

    @Query("SELECT * FROM face_corrections WHERE media_id = :mediaId")
    suspend fun correctionsForMedia(mediaId: String): List<FaceCorrectionEntity>

    @Query("SELECT person_id FROM face_corrections WHERE media_id = :mediaId AND face_key = :faceKey LIMIT 1")
    suspend fun correctionFor(mediaId: String, faceKey: String): String?

    @Query("SELECT * FROM faces WHERE media_id = :mediaId AND face_key = :faceKey LIMIT 1")
    suspend fun faceByKey(mediaId: String, faceKey: String): FaceEntity?

    /** A durable assignment outranks automatic grouping on subsequent indexing. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCorrection(correction: FaceCorrectionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCorrections(corrections: List<FaceCorrectionEntity>)

    @Query("DELETE FROM face_corrections WHERE media_id = :mediaId AND face_key = :faceKey")
    suspend fun deleteCorrection(mediaId: String, faceKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putFaces(faces: List<FaceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putFace(face: FaceEntity)

    @Query("UPDATE faces SET person_id = :personId, manual = 1 WHERE media_id = :mediaId AND face_key = :faceKey")
    suspend fun updateFacePerson(mediaId: String, faceKey: String, personId: String)

    @Query("DELETE FROM faces WHERE media_id = :mediaId AND face_key = :faceKey")
    suspend fun deleteFace(mediaId: String, faceKey: String)

    @Query("DELETE FROM faces WHERE media_id = :mediaId")
    suspend fun deleteFacesForMedia(mediaId: String)

    @Query("DELETE FROM face_corrections WHERE media_id = :mediaId")
    suspend fun deleteCorrectionsForMedia(mediaId: String)

    @Query("DELETE FROM faces WHERE person_id = :personId")
    suspend fun deleteFacesForPerson(personId: String)

    @Query("DELETE FROM people WHERE id = :personId")
    suspend fun deletePerson(personId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPerson(person: PersonEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPeople(people: List<PersonEntity>)

    @Query("UPDATE people SET name_ciphertext = :ciphertext, name_iv = :iv, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateName(id: String, ciphertext: ByteArray, iv: ByteArray, updatedAt: Long)

    @Query("UPDATE people SET hidden = :hidden, updated_at = :updatedAt WHERE id = :id")
    suspend fun setHidden(id: String, hidden: Boolean, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putIndexState(state: FaceIndexStateEntity)

    @Query("SELECT * FROM face_index_state WHERE media_id = :mediaId LIMIT 1")
    suspend fun indexState(mediaId: String): FaceIndexStateEntity?

    @Query(
        "SELECT remote_file_id || '|' || local_path || '|' || edit_date " +
            "FROM media_items WHERE id = :mediaId LIMIT 1",
    )
    suspend fun mediaSourceSignature(mediaId: String): String?

    @Query(
        "UPDATE face_index_state SET status = CASE WHEN attempts < :maxAttempts THEN 'PENDING' ELSE 'SKIPPED' END, " +
            "next_attempt_at = 0, error = CASE WHEN attempts >= :maxAttempts THEN 'Interrupted after final face indexing attempt' ELSE error END " +
            "WHERE status = 'INDEXING'",
    )
    suspend fun recoverInterruptedFaceIndexes(maxAttempts: Int)

    /**
     * A missing row, a changed source, or due retry work is eligible. INDEXED rows with the same
     * source signature are not recomputed. The caller persists the same signature on completion.
     */
    @Query(
        "SELECT m.* FROM media_items m LEFT JOIN face_index_state s ON s.media_id = m.id " +
            "WHERE m.local_path IS NOT NULL AND m.is_locked = 0 AND m.trashed_at = 0 AND (" +
            "s.media_id IS NULL OR " +
            "s.source_signature != (m.remote_file_id || '|' || m.local_path || '|' || m.edit_date) OR " +
            "(s.status IN ('PENDING', 'FAILED') AND s.attempts < :maxAttempts AND " +
            "s.next_attempt_at <= :now) OR s.model_version != :modelVersion) " +
            "ORDER BY s.next_attempt_at ASC, m.taken_at DESC, m.id ASC LIMIT :limit",
    )
    suspend fun faceIndexCandidates(
        limit: Int,
        maxAttempts: Int,
        now: Long,
        modelVersion: String,
    ): List<MediaItemEntity>

    @Query(
        "SELECT EXISTS(SELECT 1 FROM media_items m LEFT JOIN face_index_state s ON s.media_id = m.id " +
            "WHERE m.local_path IS NOT NULL AND m.is_locked = 0 AND m.trashed_at = 0 AND (" +
            "s.media_id IS NULL OR " +
            "s.source_signature != (m.remote_file_id || '|' || m.local_path || '|' || m.edit_date) OR " +
            "(s.status IN ('PENDING', 'FAILED') AND s.attempts < :maxAttempts) OR " +
            "s.model_version != :modelVersion))",
    )
    suspend fun hasFaceIndexWork(maxAttempts: Int, modelVersion: String): Boolean

    /** Earliest future backoff for an otherwise unchanged, retryable item. */
    @Query(
        "SELECT MIN(s.next_attempt_at) FROM media_items m " +
            "JOIN face_index_state s ON s.media_id = m.id " +
            "WHERE m.local_path IS NOT NULL AND m.is_locked = 0 AND m.trashed_at = 0 " +
            "AND s.status IN ('PENDING', 'FAILED') AND s.attempts < :maxAttempts " +
            "AND s.next_attempt_at > :now " +
            "AND s.source_signature = (m.remote_file_id || '|' || m.local_path || '|' || m.edit_date) " +
            "AND s.model_version = :modelVersion",
    )
    suspend fun nextFaceIndexRetryAt(
        maxAttempts: Int,
        now: Long,
        modelVersion: String,
    ): Long?

    @Query("DELETE FROM face_index_state WHERE media_id = :mediaId")
    suspend fun deleteIndexState(mediaId: String)

    @Query("DELETE FROM face_corrections WHERE person_id = :personId")
    suspend fun deleteCorrectionsForPerson(personId: String)

    @Query("SELECT DISTINCT media_id FROM faces WHERE person_id = :personId")
    suspend fun mediaIdsForPerson(personId: String): List<String>

    @Query("SELECT COUNT(*) FROM faces WHERE person_id = :personId")
    suspend fun personFaceCount(personId: String): Int

    @Transaction
    suspend fun replaceMediaFaces(mediaId: String, faces: List<FaceEntity>) {
        deleteFacesForMedia(mediaId)
        putFaces(faces)
    }

    @Transaction
    suspend fun saveIndexedItem(
        createdPeople: List<PersonEntity>,
        faces: List<FaceEntity>,
        corrections: List<FaceCorrectionEntity>,
        state: FaceIndexStateEntity,
        mediaId: String,
        preserveExistingCorrections: Boolean,
        expectedSourceSignature: String?,
    ) {
        if (expectedSourceSignature != null) {
            require(mediaSourceSignature(mediaId) == expectedSourceSignature) {
                "The media source changed during face indexing."
            }
        }
        putPeople(createdPeople)
        val validPersonIds = allPeople().map { it.id }.toSet()
        // A correction written by the UI while inference was running is newer than the
        // indexing snapshot and must win. Invalid/deleted-person rows are never resurrected.
        val currentCorrections = if (preserveExistingCorrections) {
            correctionsForMedia(mediaId).associate { it.faceKey to it }
        } else {
            emptyMap()
        }
        val mergedCorrections = currentCorrections.values
            .filter { it.personId in validPersonIds }
            .associateBy { it.faceKey }
            .toMutableMap()
        corrections.filter { it.personId in validPersonIds && it.faceKey !in mergedCorrections }
            .forEach { mergedCorrections[it.faceKey] = it }
        val resolvedFaces = faces.map { face ->
            val correction = mergedCorrections[face.faceKey]
            when {
                correction != null -> face.copy(personId = correction.personId, manual = true)
                face.personId in validPersonIds -> face
                else -> throw IllegalStateException("A person was deleted during face indexing.")
            }
        }
        deleteCorrectionsForMedia(mediaId)
        putCorrections(mergedCorrections.values.toList())
        replaceMediaFaces(mediaId, resolvedFaces)
        putIndexState(state)
    }

    @Transaction
    suspend fun assignFace(mediaId: String, faceKey: String, personId: String, updatedAt: Long) {
        putCorrection(FaceCorrectionEntity(mediaId, faceKey, personId, updatedAt))
        if (faceByKey(mediaId, faceKey) != null) {
            updateFacePerson(mediaId, faceKey, personId)
        }
    }

    /** Deleting a person preserves no automatic mapping; explicit face corrections are removed with it. */
    @Transaction
    suspend fun deletePersonCascade(personId: String) {
        deleteFacesForPerson(personId)
        deleteCorrectionsForPerson(personId)
        deletePerson(personId)
    }

    @Transaction
    suspend fun clearPeopleData() {
        deleteAllFaceCorrections()
        deleteAllFaces()
        deleteAllIndexStates()
        deleteAllPeople()
    }

    @Query("DELETE FROM face_corrections")
    suspend fun deleteAllFaceCorrections()

    @Query("DELETE FROM faces")
    suspend fun deleteAllFaces()

    @Query("DELETE FROM face_index_state")
    suspend fun deleteAllIndexStates()

    @Query("DELETE FROM people")
    suspend fun deleteAllPeople()
}
