package com.mygallery.backup

import android.graphics.Bitmap
import com.mygallery.core.domain.normalizeEmbedding
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/** Runs only the verified 112×112 RGB AuraFace contract on-device. */
@Singleton
class TfliteFaceEmbedder @Inject constructor(
    private val modelStore: FaceModelStore,
) {
    private var interpreter: Interpreter? = null
    private var interpreterVersion: String? = null
    private var interpreterFileStamp: Long = -1L
    private var interpreterFileLength: Long = -1L

    @Synchronized
    fun embed(bitmap: Bitmap, model: VerifiedFaceModel): FloatArray {
        require(bitmap.width == INPUT_SIZE && bitmap.height == INPUT_SIZE) {
            "Face alignment must produce a 112×112 bitmap."
        }
        val current = interpreterFor(model)
        val input = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3 * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder())
        val values = input.asFloatBuffer()
        for (y in 0 until INPUT_SIZE) {
            for (x in 0 until INPUT_SIZE) {
                val pixel = bitmap.getPixel(x, y)
                val red = (((pixel ushr 16) and 0xff) - 127.5f) / 127.5f
                val green = (((pixel ushr 8) and 0xff) - 127.5f) / 127.5f
                val blue = ((pixel and 0xff) - 127.5f) / 127.5f
                values.put(red).put(green).put(blue)
            }
        }
        input.position(0)
        val output = Array(1) { FloatArray(OUTPUT_SIZE) }
        current.run(input, output)
        return normalizeEmbedding(output[0])
    }

    private fun interpreterFor(model: VerifiedFaceModel): Interpreter {
        // The batch obtained this model from FaceModelStore. Reuse its verified interpreter
        // without hashing the file again for every face. If the file changed, the old loaded
        // interpreter remains safe; a version change takes the validating path below.
        val fileStamp = model.file.lastModified()
        val fileLength = model.file.length()
        interpreter?.let { existing ->
            if (interpreterVersion == model.version && interpreterFileStamp == fileStamp &&
                interpreterFileLength == fileLength
            ) return existing
        }
        val verified = try {
            modelStore.verifiedModel()
                ?: throw IllegalStateException("The face model is no longer verified.")
        } catch (error: Exception) {
            resetInterpreter()
            throw error
        }
        if (verified.sha256 != model.sha256 || verified.version != model.version) {
            resetInterpreter()
            throw IllegalStateException("The face model changed during indexing.")
        }
        resetInterpreter()
        val options = Interpreter.Options().setNumThreads(2)
        val created = try {
            Interpreter(verified.file, options)
        } catch (error: Exception) {
            throw IllegalStateException("The verified TFLite model could not be loaded.", error)
        }
        try {
            require(created.getInputTensorCount() == 1 && created.getOutputTensorCount() == 1) {
                "Face model must have exactly one input and one output."
            }
            require(created.getInputTensor(0).dataType() == DataType.FLOAT32) {
                "Face model input must be FLOAT32."
            }
            require(created.getInputTensor(0).shape().contentEquals(intArrayOf(1, 112, 112, 3))) {
                "Face model input must be [1,112,112,3]."
            }
            require(created.getOutputTensor(0).dataType() == DataType.FLOAT32) {
                "Face model output must be FLOAT32."
            }
            require(created.getOutputTensor(0).shape().contentEquals(intArrayOf(1, 512))) {
                "Face model output must be [1,512]."
            }
        } catch (error: Exception) {
            created.close()
            throw error
        }
        interpreter = created
        interpreterVersion = verified.version
        interpreterFileStamp = verified.file.lastModified()
        interpreterFileLength = verified.file.length()
        return created
    }

    private fun resetInterpreter() {
        val existing = interpreter
        interpreter = null
        interpreterVersion = null
        interpreterFileStamp = -1L
        interpreterFileLength = -1L
        try {
            existing?.close()
        } catch (_: Exception) {
            // The cache is already detached; do not keep using a partially closed interpreter.
        }
    }

    @Synchronized
    fun close() {
        resetInterpreter()
    }

    private companion object {
        const val INPUT_SIZE = 112
        const val OUTPUT_SIZE = 512
    }
}
