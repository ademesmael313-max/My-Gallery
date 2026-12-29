package com.mygallery.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.mygallery.core.domain.FaceAssignment
import com.mygallery.core.domain.FaceEmbedding
import com.mygallery.core.domain.Person
import com.mygallery.core.domain.PersonFace
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Entity(
    tableName = "people",
    indices = [Index(value = ["hidden"])],
)
data class PersonEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "name_ciphertext") val nameCiphertext: ByteArray,
    @ColumnInfo(name = "name_iv") val nameIv: ByteArray,
    @ColumnInfo(defaultValue = "0") val hidden: Boolean = false,
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0L,
)

@Entity(
    tableName = "faces",
    primaryKeys = ["media_id", "face_key"],
    foreignKeys = [
        ForeignKey(
            entity = MediaItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["media_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["person_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["person_id"]),
        Index(value = ["media_id"]),
    ],
)
data class FaceEntity(
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "face_key") val faceKey: String,
    @ColumnInfo(name = "person_id") val personId: String,
    @ColumnInfo(name = "embedding_ciphertext") val embeddingCiphertext: ByteArray,
    @ColumnInfo(name = "embedding_iv") val embeddingIv: ByteArray,
    @ColumnInfo(name = "thumbnail_ciphertext") val thumbnailCiphertext: ByteArray,
    @ColumnInfo(name = "thumbnail_iv") val thumbnailIv: ByteArray,
    @ColumnInfo(name = "model_version", defaultValue = "''") val modelVersion: String = "",
    @ColumnInfo(name = "indexed_at", defaultValue = "0") val indexedAt: Long = 0L,
    /** Manual assignments are also retained in face_corrections for re-indexing. */
    @ColumnInfo(defaultValue = "0") val manual: Boolean = false,
)

@Entity(
    tableName = "face_corrections",
    foreignKeys = [
        ForeignKey(
            entity = MediaItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["media_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PersonEntity::class,
            parentColumns = ["id"],
            childColumns = ["person_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    primaryKeys = ["media_id", "face_key"],
    indices = [Index(value = ["media_id"])],
)
data class FaceCorrectionEntity(
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "face_key") val faceKey: String,
    @ColumnInfo(name = "person_id") val personId: String,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0L,
)

@Entity(
    tableName = "face_index_state",
    foreignKeys = [
        ForeignKey(
            entity = MediaItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["media_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
)
data class FaceIndexStateEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(defaultValue = "'PENDING'") val status: String = "PENDING",
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
    @ColumnInfo(name = "next_attempt_at", defaultValue = "0") val nextAttemptAt: Long = 0L,
    @ColumnInfo(defaultValue = "''") val error: String = "",
    @ColumnInfo(name = "indexed_at", defaultValue = "0") val indexedAt: Long = 0L,
    /** Changing a downloaded source invalidates only this item's face index. */
    @ColumnInfo(name = "source_signature", defaultValue = "''") val sourceSignature: String = "",
    @ColumnInfo(name = "model_version", defaultValue = "''") val modelVersion: String = "",
)

fun PersonEntity.toPerson(
    cipher: FaceDataCipher,
    mediaIds: List<String> = emptyList(),
    thumbnail: ByteArray? = null,
    faceCount: Int = mediaIds.size,
): Person = Person(
    id = id,
    name = cipher.decryptString(FaceDataCipher.Encrypted(nameCiphertext, nameIv)),
    hidden = hidden,
    mediaIds = mediaIds,
    thumbnail = thumbnail,
    faceCount = faceCount,
)

fun FaceEntity.toAssignment(): FaceAssignment = FaceAssignment(mediaId, faceKey, personId)

fun FaceEntity.toPersonFace(cipher: FaceDataCipher): PersonFace = PersonFace(
    personId = personId,
    mediaId = mediaId,
    faceKey = faceKey,
    thumbnail = cipher.decrypt(thumbnailCiphertext, thumbnailIv),
)

fun FaceEntity.toEmbedding(cipher: FaceDataCipher): FaceEmbedding = FaceEmbedding(
    mediaId = mediaId,
    faceKey = faceKey,
    values = embeddingValues(cipher),
    thumbnail = cipher.decrypt(thumbnailCiphertext, thumbnailIv),
    personId = personId,
)

fun FaceEntity.embeddingValues(cipher: FaceDataCipher): FloatArray =
    cipher.decrypt(embeddingCiphertext, embeddingIv).toFloatArray()

fun FloatArray.toFaceBytes(): ByteArray = ByteBuffer.allocate(size * Float.SIZE_BYTES)
    .order(ByteOrder.LITTLE_ENDIAN)
    .apply { forEach { putFloat(it) } }
    .array()

fun ByteArray.toFloatArray(): FloatArray {
    require(size % Float.SIZE_BYTES == 0) { "Invalid face embedding byte count." }
    val buffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    return FloatArray(size / Float.SIZE_BYTES) { buffer.getFloat() }
}
