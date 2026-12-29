package com.mygallery.backup

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.mygallery.core.domain.FaceEmbedding
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/** ML Kit detection and local five-point alignment; no face image leaves this class. */
@Singleton
class OnDeviceFacePipeline @Inject constructor(
    private val embedder: TfliteFaceEmbedder,
) {
    private val detector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                // Prefer consistent landmarks for five-point alignment and embedding quality.
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .setMinFaceSize(0.10f)
                .build(),
        )
    }

    suspend fun extract(mediaId: String, file: File, model: VerifiedFaceModel): List<FaceEmbedding> {
        require(file.isFile) { "Local photo is unavailable." }
        val bitmap = decodeOriented(file)
        val aligned = mutableListOf<AlignedFace>()
        try {
            val faces = withTimeout(30_000L) {
                detector.process(InputImage.fromBitmap(bitmap, 0)).await()
            }.sortedWith(compareBy<Face> { it.boundingBox?.top ?: Int.MAX_VALUE }
                .thenBy { it.boundingBox?.left ?: Int.MAX_VALUE })
            val keyOccurrences = mutableMapOf<String, Int>()
            for (face in faces) {
                val candidate = try {
                    alignFace(bitmap, face)
                } catch (_: IllegalArgumentException) {
                    // A single unalignable detection must not discard other usable faces.
                    continue
                } catch (_: IllegalStateException) {
                    continue
                }
                val occurrence = keyOccurrences.getOrDefault(candidate.faceKey, 0) + 1
                keyOccurrences[candidate.faceKey] = occurrence
                aligned += if (occurrence == 1) candidate else candidate.copy(
                    faceKey = "${candidate.faceKey}#$occurrence",
                )
            }
            return aligned.map { face ->
                val values = embedder.embed(face.bitmap, model)
                val thumbnail = ByteArrayOutputStream().use { output ->
                    check(face.bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)) {
                        "Could not encode the local face thumbnail."
                    }
                    output.toByteArray()
                }
                FaceEmbedding(
                    mediaId = mediaId,
                    faceKey = face.faceKey,
                    values = values,
                    thumbnail = thumbnail,
                )
            }
        } finally {
            aligned.forEach { it.bitmap.recycle() }
            bitmap.recycle()
        }
    }

    private fun decodeOriented(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Photo could not be decoded." }
        var sampleSize = 1
        val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (longestSide / (sampleSize * 2) >= MAX_DECODE_SIDE) sampleSize *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options)
            ?: throw IllegalStateException("Photo could not be decoded.")
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = orientationMatrix(orientation)
        if (matrix.isIdentity) return decoded
        val oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (oriented !== decoded) decoded.recycle()
        return oriented
    }

    private fun orientationMatrix(orientation: Int): Matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                setRotate(180f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            else -> Unit
        }
    }

    private fun alignFace(source: Bitmap, face: Face): AlignedFace {
        val box = face.boundingBox ?: throw IllegalStateException("Face bounds are unavailable.")
        // The ArcFace template is ordered left-to-right in image space. ML Kit's left/right
        // names are subject-relative, so swap each pair to avoid a reflected alignment.
        val points = listOf(
            landmark(face, FaceLandmark.RIGHT_EYE),
            landmark(face, FaceLandmark.LEFT_EYE),
            landmark(face, FaceLandmark.NOSE_BASE),
            landmark(face, FaceLandmark.MOUTH_RIGHT),
            landmark(face, FaceLandmark.MOUTH_LEFT),
        )
        val reference = listOf(
            PointF(38.2946f, 51.6963f),
            PointF(73.5318f, 51.5014f),
            PointF(56.0252f, 71.7366f),
            PointF(41.5493f, 92.3655f),
            PointF(70.7299f, 92.2041f),
        )
        val transform = similarityTransform(points, reference)
        val aligned = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(aligned)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(source, transform, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return AlignedFace(stableFaceKey(box, source.width, source.height), aligned)
    }

    private fun landmark(face: Face, type: Int): PointF =
        face.getLandmark(type)?.position
            ?: throw IllegalStateException("Face landmarks are unavailable; alignment was skipped.")

    /** Least-squares similarity transform from detected landmarks to the reference face. */
    private fun similarityTransform(source: List<PointF>, destination: List<PointF>): Matrix {
        require(source.size == destination.size && source.size >= 3)
        val sourceCenter = centroid(source)
        val destinationCenter = centroid(destination)
        var denominator = 0.0
        var a = 0.0
        var b = 0.0
        for (index in source.indices) {
            val sx = source[index].x - sourceCenter.x
            val sy = source[index].y - sourceCenter.y
            val dx = destination[index].x - destinationCenter.x
            val dy = destination[index].y - destinationCenter.y
            denominator += sx * sx + sy * sy
            a += dx * sx + dy * sy
            b += dy * sx - dx * sy
        }
        require(denominator > 0.0) { "Face landmarks are degenerate." }
        a /= denominator
        b /= denominator
        val tx = destinationCenter.x - (a * sourceCenter.x - b * sourceCenter.y)
        val ty = destinationCenter.y - (b * sourceCenter.x + a * sourceCenter.y)
        return Matrix().apply {
            setValues(
                floatArrayOf(
                    a.toFloat(), (-b).toFloat(), tx.toFloat(),
                    b.toFloat(), a.toFloat(), ty.toFloat(),
                    0f, 0f, 1f,
                ),
            )
        }
    }

    private fun centroid(points: List<PointF>): PointF = PointF(
        points.sumOf { it.x.toDouble() }.div(points.size).toFloat(),
        points.sumOf { it.y.toDouble() }.div(points.size).toFloat(),
    )

    private fun stableFaceKey(box: Rect, width: Int, height: Int): String {
        fun coordinate(value: Int, total: Int): Int = (value.toFloat() / total * 100f).roundToInt()
        return listOf(
            coordinate(box.left, width),
            coordinate(box.top, height),
            coordinate(box.right, width),
            coordinate(box.bottom, height),
        ).joinToString(":")
    }

    private data class AlignedFace(val faceKey: String, val bitmap: Bitmap)

    private companion object {
        const val MAX_DECODE_SIDE = 2048
    }
}
