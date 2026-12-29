package com.mygallery.data.repository

import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.Person
import com.mygallery.core.domain.PersonFace
import com.mygallery.core.domain.SearchFilter
import com.mygallery.data.local.FaceDataCipher
import com.mygallery.data.local.PeopleDao
import com.mygallery.data.local.PersonEntity
import com.mygallery.data.local.MediaDao
import com.mygallery.data.local.toMediaItem
import com.mygallery.data.local.toPerson
import com.mygallery.data.local.toPersonFace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

interface PeopleRepository {
    fun observePeople(): Flow<List<Person>>
    fun observePerson(id: String): Flow<Person?> = observePeople().map { people -> people.firstOrNull { it.id == id } }
    fun observePersonFaces(id: String): Flow<List<PersonFace>>
    fun observePersonMedia(id: String): Flow<List<MediaItem>>

    fun searchMedia(
        query: String,
        personIds: List<String> = emptyList(),
        fromTime: Long = 0L,
        toTime: Long = 0L,
    ): Flow<List<MediaItem>> = searchMediaWithPeople(
        query = query,
        personIds = personIds,
        fromTime = fromTime,
        toTime = toTime,
        filter = SearchFilter.ALL,
    )

    fun searchMediaWithPeople(
        query: String,
        personIds: List<String>,
        fromTime: Long = 0L,
        toTime: Long = 0L,
        filter: SearchFilter = SearchFilter.ALL,
    ): Flow<List<MediaItem>>

    suspend fun createPerson(name: String): String
    suspend fun renamePerson(id: String, name: String)
    suspend fun deletePerson(id: String)
    suspend fun assignFace(mediaId: String, faceKey: String, personId: String)
}

@Singleton
class RoomPeopleRepository @Inject constructor(
    private val peopleDao: PeopleDao,
    private val mediaDao: MediaDao,
    private val cipher: FaceDataCipher,
) : PeopleRepository {
    override fun observePeople(): Flow<List<Person>> = combine(
        peopleDao.peopleFlow(),
        peopleDao.facesFlow(),
        mediaDao.observeLibraryItems(),
    ) { people, faces, visibleMedia ->
        val visibleIds = visibleMedia.map { it.id }.toSet()
        people.filter { !it.hidden }.map { entity ->
            val personFaces = faces.filter { face ->
                face.personId == entity.id && face.mediaId in visibleIds
            }
            val mediaIds = personFaces.map { it.mediaId }.distinct()
            val thumbnail = personFaces.firstOrNull()?.let { face ->
                cipher.decrypt(face.thumbnailCiphertext, face.thumbnailIv)
            }
            entity.toPerson(
                cipher = cipher,
                mediaIds = mediaIds,
                thumbnail = thumbnail,
                faceCount = personFaces.size,
            )
        }.sortedWith(
            compareBy<Person> { it.name.lowercase(Locale.ROOT) }.thenBy { it.id },
        )
    }

    override fun observePersonFaces(id: String): Flow<List<PersonFace>> = combine(
        peopleDao.facesFlow(),
        peopleDao.peopleFlow(),
        mediaDao.observeLibraryItems(),
    ) { faces, visiblePeople, visibleMedia ->
        val visibleIds = visibleMedia.map { it.id }.toSet()
        if (visiblePeople.none { it.id == id }) {
            emptyList<PersonFace>()
        } else {
            faces.filter { face -> face.personId == id && face.mediaId in visibleIds }
                .sortedBy { face -> face.mediaId }
                .map { face -> face.toPersonFace(cipher) }
        }
    }

    override fun observePersonMedia(id: String): Flow<List<MediaItem>> = combine(
        peopleDao.facesFlow(),
        peopleDao.peopleFlow(),
        mediaDao.observeLibraryItems(),
    ) { faces, visiblePeople, visibleMedia ->
        if (visiblePeople.none { it.id == id }) {
            emptyList<MediaItem>()
        } else {
            val mediaIds = faces.filter { it.personId == id }.map { it.mediaId }.toSet()
            visibleMedia.filter { it.id in mediaIds }.map { it.toMediaItem() }
        }
    }

    override fun searchMediaWithPeople(
        query: String,
        personIds: List<String>,
        fromTime: Long,
        toTime: Long,
        filter: SearchFilter,
    ): Flow<List<MediaItem>> {
        val trimmed = query.trim()
        val pattern = if (trimmed.isEmpty()) "%%" else "%$trimmed%"
        val results = mediaDao.searchMediaWithFilter(
            query = trimmed,
            pattern = pattern,
            fromTime = fromTime,
            toTime = toTime,
            filter = filter.id,
        )
        if (personIds.isEmpty()) {
            return results.map { entities -> entities.map { it.toMediaItem() } }
        }
        val wantedPeople = personIds.toSet()
        val allowedMedia = combine(peopleDao.facesFlow(), peopleDao.peopleFlow()) { faces, visiblePeople ->
            val visiblePersonIds = visiblePeople.map { it.id }.toSet()
            if (wantedPeople.any { it !in visiblePersonIds }) {
                emptySet<String>()
            } else {
                faces.filter { it.personId in wantedPeople }
                    .groupBy { it.mediaId }
                    .filterValues { grouped ->
                        wantedPeople.all { personId -> grouped.any { it.personId == personId } }
                    }
                    .keys.toSet()
            }
        }
        return combine(results, allowedMedia) { entities, allowedIds ->
            entities.filter { it.id in allowedIds }.map { it.toMediaItem() }
        }
    }

    override suspend fun createPerson(name: String): String {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Person name cannot be empty." }
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val encrypted = cipher.encryptString(cleanName)
        peopleDao.putPerson(
            PersonEntity(
                id = id,
                nameCiphertext = encrypted.ciphertext,
                nameIv = encrypted.iv,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return id
    }

    override suspend fun renamePerson(id: String, name: String) {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Person name cannot be empty." }
        require(peopleDao.personById(id) != null) { "Person does not exist." }
        val encrypted = cipher.encryptString(cleanName)
        peopleDao.updateName(id, encrypted.ciphertext, encrypted.iv, System.currentTimeMillis())
    }

    override suspend fun deletePerson(id: String) {
        peopleDao.deletePersonCascade(id)
    }

    override suspend fun assignFace(mediaId: String, faceKey: String, personId: String) {
        require(peopleDao.personById(personId) != null) { "Person does not exist." }
        // The correction is written even before a face row exists; re-indexing must honor it.
        peopleDao.assignFace(mediaId, faceKey, personId, System.currentTimeMillis())
    }
}
