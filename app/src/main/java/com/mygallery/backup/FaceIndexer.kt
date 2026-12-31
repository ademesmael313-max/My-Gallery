package com.mygallery.backup

import com.mygallery.core.domain.FACE_INDEX_MAX_ATTEMPTS
import com.mygallery.core.domain.FaceEmbedding
import com.mygallery.core.domain.cosineSimilarity
import com.mygallery.core.domain.faceIndexRetryDelay
import com.mygallery.core.domain.groupFaces
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.data.local.FaceCorrectionEntity
import com.mygallery.data.local.FaceDataCipher
import com.mygallery.data.local.FaceEntity
import com.mygallery.data.local.FaceIndexStateEntity
import com.mygallery.data.local.MediaItemEntity
import com.mygallery.data.local.PeopleDao
import com.mygallery.data.local.PersonEntity
import com.mygallery.data.local.embeddingValues
import com.mygallery.data.local.toFaceBytes
import com.mygallery.data.local.toPerson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FaceIndexer @Inject constructor(
    private val pipeline: OnDeviceFacePipeline,
    private val modelStore: FaceModelStore,
    private val peopleDao: PeopleDao,
    private val cipher: FaceDataCipher,
) {
    /** Processes one due batch; durable state drives WorkManager retries after process death. */
    suspend fun indexPending(now: Long = System.currentTimeMillis()): Int {
        val model = modelStore.verifiedModel() ?: return 0
        peopleDao.recoverInterruptedFaceIndexes(FACE_INDEX_MAX_ATTEMPTS)
        val candidates = peopleDao.faceIndexCandidates(
            limit = 10,
            maxAttempts = FACE_INDEX_MAX_ATTEMPTS,
            now = now,
            modelVersion = model.version,
        )
        var processed = 0
        for (item in candidates) {
            currentCoroutineContext().ensureActive()
            val path = item.localPath ?: continue
            val signature = sourceSignature(item)
            val previous = peopleDao.indexState(item.id)
            val sameSource = previous != null && previous.sourceSignature == signature
            val sameModel = previous != null && previous.modelVersion == model.version
            val attempts = if (previous != null && sameSource && sameModel) previous.attempts + 1 else 1
            processed++
            peopleDao.putIndexState(
                FaceIndexStateEntity(
                    mediaId = item.id,
                    status = "INDEXING",
                    attempts = attempts,
                    indexedAt = previous?.indexedAt ?: 0L,
                    sourceSignature = signature,
                    modelVersion = model.version,
                ),
            )
            try {
                val detected = withContext(Dispatchers.IO) {
                    pipeline.extract(item.id, File(path), model)
                }
                saveDetected(
                    item = item,
                    detected = detected,
                    model = model,
                    signature = signature,
                    attempts = attempts,
                    now = now,
                    sameSource = sameSource,
                    matchEmbeddings = sameSource && sameModel,
                )
            } catch (error: Exception) {
                // A pipeline timeout is also a CancellationException, but the worker is still
                // active. Only an actually cancelled worker should leave INDEXING untouched.
                if (error is CancellationException && !currentCoroutineContext().isActive) {
                    throw error
                }
                fail(item, previous, signature, model.version, attempts, now, error)
            }
        }
        return processed
    }

    suspend fun hasFaceIndexWork(): Boolean {
        val model = modelStore.verifiedModel() ?: return false
        return peopleDao.hasFaceIndexWork(FACE_INDEX_MAX_ATTEMPTS, model.version)
    }

    /** Returns a positive delay only when durable work is waiting for its backoff. */
    suspend fun nextFaceIndexRetryDelay(now: Long = System.currentTimeMillis()): Long? {
        val model = modelStore.verifiedModel() ?: return null
        val nextAt = peopleDao.nextFaceIndexRetryAt(
            maxAttempts = FACE_INDEX_MAX_ATTEMPTS,
            now = now,
            modelVersion = model.version,
        ) ?: return null
        return (nextAt - now).coerceAtLeast(1L)
    }

    private suspend fun saveDetected(
        item: MediaItemEntity,
        detected: List<FaceEmbedding>,
        model: VerifiedFaceModel,
        signature: String,
        attempts: Int,
        now: Long,
        sameSource: Boolean,
        matchEmbeddings: Boolean,
    ) {
        val allPeople = peopleDao.allPeople()
        val knownPersonIds = allPeople.map { it.id }.toSet()
        val previousFaces = peopleDao.facesForMedia(item.id)
        val exactCorrections = if (sameSource) {
            peopleDao.correctionsForMedia(item.id).associate { it.faceKey to it.personId }
        } else {
            emptyMap()
        }
        if (sameSource && detected.isEmpty() && previousFaces.isNotEmpty()) {
            // A transient detector miss must not erase durable manual assignments.
            throw IllegalStateException("No faces were detected; keeping previous face data.")
        }
        // Reuse automatic identity assignments for an unchanged source, including across a
        // model upgrade. New embeddings are still compared only with the same model version.
        val previousAutomaticAssignments = if (sameSource) {
            previousFaces.filter { !it.manual && it.personId in knownPersonIds }
                .associate { it.faceKey to it.personId }
        } else {
            emptyMap()
        }
        val groupingFaces = detected.map { face ->
            previousAutomaticAssignments[face.faceKey]?.let { personId ->
                face.copy(personId = personId)
            } ?: face
        }
        val previousVectors = if (matchEmbeddings) {
            previousFaces.filter { it.modelVersion == model.version }
                .associate { face -> face.faceKey to face.embeddingValues(cipher) }
        } else {
            emptyMap<String, FloatArray>()
        }
        val resolvedCorrections = exactCorrections.toMutableMap()
        val usedPreviousFaces = mutableSetOf<String>()

        // If detection moved a face slightly, match its prior manual assignment by embedding.
        // Matching is one-to-one and conservative; exact key corrections always win.
        if (matchEmbeddings) {
            for (face in detected) {
                if (face.faceKey in resolvedCorrections) {
                    previousFaces.firstOrNull {
                        it.faceKey == face.faceKey && it.manual
                    }?.let { usedPreviousFaces += it.faceKey }
                    continue
                }
                var bestPrevious: FaceEntity? = null
                var bestScore = -1f
                for (previous in previousFaces) {
                    if (previous.modelVersion != model.version || !previous.manual ||
                        previous.personId !in knownPersonIds ||
                        previous.faceKey in usedPreviousFaces
                    ) continue
                    val previousVector = previousVectors[previous.faceKey] ?: continue
                    if (previousVector.size != face.values.size) continue
                    val score = cosineSimilarity(face.values, previousVector)
                    if (score >= MANUAL_MATCH_THRESHOLD && score > bestScore) {
                        bestScore = score
                        bestPrevious = previous
                    }
                }
                bestPrevious?.let { previous ->
                    resolvedCorrections[face.faceKey] = previous.personId
                    usedPreviousFaces += previous.faceKey
                }
            }
        }
        require(resolvedCorrections.values.all { it in knownPersonIds }) {
            "A manual correction refers to a missing person."
        }

        val allPeopleDomain = allPeople.map { it.toPerson(cipher) }
        val visiblePeople = allPeopleDomain.filter { !it.hidden }
        val visiblePersonIds = visiblePeople.map { it.id }.toSet()
        val representatives = mutableMapOf<String, FloatArray>()
        peopleDao.facesFlow().first()
            .filter {
                it.mediaId != item.id && it.modelVersion == model.version &&
                    it.personId in visiblePersonIds
            }
            .sortedBy { it.indexedAt }
            .forEach { face -> representatives[face.personId] = face.embeddingValues(cipher) }

        // Corrected faces bypass grouping entirely and are restored after the automatic pass.
        val automaticFaces = groupingFaces.filter { it.faceKey !in resolvedCorrections }
        val grouping = groupFaces(
            faces = automaticFaces,
            existingPeople = allPeopleDomain,
            representatives = representatives,
            newPersonId = { UUID.randomUUID().toString() },
            newPersonName = { index -> "Person $index" },
        )
        val createdPeople = grouping.createdPeople.map { person ->
            val encrypted = cipher.encryptString(person.name)
            PersonEntity(
                id = person.id,
                nameCiphertext = encrypted.ciphertext,
                nameIv = encrypted.iv,
                createdAt = now,
                updatedAt = now,
            )
        }
        val automaticAssignments = grouping.assignments.associate { it.faceKey to it.personId }
        val entities = detected.map { face ->
            val correction = resolvedCorrections[face.faceKey]
            val personId = correction ?: automaticAssignments[face.faceKey]
                ?: throw IllegalStateException("A detected face has no assignment.")
            val encryptedEmbedding = cipher.encrypt(face.values.toFaceBytes())
            val encryptedThumbnail = cipher.encrypt(face.thumbnail)
            FaceEntity(
                mediaId = item.id,
                faceKey = face.faceKey,
                personId = personId,
                embeddingCiphertext = encryptedEmbedding.ciphertext,
                embeddingIv = encryptedEmbedding.iv,
                thumbnailCiphertext = encryptedThumbnail.ciphertext,
                thumbnailIv = encryptedThumbnail.iv,
                modelVersion = model.version,
                indexedAt = now,
                manual = correction != null,
            )
        }
        val detectedKeys = detected.map { it.faceKey }.toSet()
        val retainedManualFaces = if (sameSource) {
            previousFaces.filter {
                it.manual && it.faceKey !in detectedKeys && it.personId in knownPersonIds
            }
        } else {
            emptyList()
        }
        val correctionRows = detected.mapNotNull { face ->
            resolvedCorrections[face.faceKey]?.let { personId ->
                FaceCorrectionEntity(item.id, face.faceKey, personId, now)
            }
        }
        peopleDao.saveIndexedItem(
            createdPeople = createdPeople,
            faces = entities + retainedManualFaces,
            corrections = correctionRows,
            mediaId = item.id,
            preserveExistingCorrections = sameSource,
            expectedSourceSignature = signature,
            state = FaceIndexStateEntity(
                mediaId = item.id,
                status = "INDEXED",
                attempts = attempts,
                indexedAt = now,
                sourceSignature = signature,
                modelVersion = model.version,
            ),
        )
    }

    private suspend fun fail(
        item: MediaItemEntity,
        previous: FaceIndexStateEntity?,
        signature: String,
        modelVersion: String,
        attempts: Int,
        now: Long,
        error: Exception,
    ) {
        val status = if (attempts >= FACE_INDEX_MAX_ATTEMPTS) "SKIPPED" else "FAILED"
        peopleDao.putIndexState(
            FaceIndexStateEntity(
                mediaId = item.id,
                status = status,
                attempts = attempts,
                nextAttemptAt = if (status == "FAILED") now + faceIndexRetryDelay(attempts) else 0L,
                error = UserErrorMessage.from(error, "Face indexing failed. Cached face data was kept."),
                indexedAt = previous?.indexedAt ?: 0L,
                sourceSignature = signature,
                modelVersion = modelVersion,
            ),
        )
    }

    private fun sourceSignature(item: MediaItemEntity): String =
        "${item.remoteUniqueId}|${item.localPath}|${item.editDate}"

    private companion object {
        const val MANUAL_MATCH_THRESHOLD = 0.95f
    }
}
