package com.mygallery.backup

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.mygallery.core.error.UserErrorMessage
import com.mygallery.core.people.FaceModelController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class VerifiedFaceModel(
    val file: File,
    val version: String,
    val sha256: String,
)

private data class ModelCertificate(
    val sha256: String,
)

/**
 * Local-only model installation. The certificate records provenance for review; it is not a
 * substitute for legal clearance. No model bytes are bundled in this repository.
 */
@Singleton
class FaceModelStore @Inject constructor(
    @ApplicationContext private val context: Context,
) : FaceModelController {
    private val directory = File(context.filesDir, "verified-face-model")
    // Legacy installations used a fixed model name. New installs use immutable hash-named
    // files so replacing the provenance cannot invalidate the previous model.
    private val legacyModelFile = File(directory, "auraface_v1.tflite")
    private val provenanceFile = File(directory, "provenance.json")
    private val mutableReady = MutableStateFlow(false)
    override val ready: StateFlow<Boolean> = mutableReady.asStateFlow()
    @Volatile
    private var contractValidatedSha256: String? = null

    /** Verifies the pinned artifact before an interpreter can be created. */
    @Synchronized
    fun verifiedModel(): VerifiedFaceModel? {
        val model = validateExisting() ?: run {
            mutableReady.value = false
            return null
        }
        mutableReady.value = true
        return model
    }

    @Synchronized
    fun refresh() {
        mutableReady.value = verifiedModel() != null
    }

    override suspend fun install(modelUri: Uri, provenanceUri: Uri): String? =
        installBlocking(modelUri, provenanceUri)

    @Synchronized
    private fun installBlocking(modelUri: Uri, provenanceUri: Uri): String? {
        return try {
            val certificateBytes = readCertificate(provenanceUri)
                ?: throw IllegalArgumentException("Provenance certificate is unavailable.")
            require(certificateBytes.size <= MAX_CERTIFICATE_BYTES) { "Provenance certificate is too large." }
            val certificate = parseCertificate(JSONObject(String(certificateBytes, Charsets.UTF_8)))
            require(directory.isDirectory || directory.mkdirs()) {
                "The private face-model directory could not be created."
            }
            val modelTemp = File(directory, "model-${System.nanoTime()}.tmp")
            try {
                val actualSha256 = copyAndHash(modelUri, modelTemp)
                require(actualSha256.equals(certificate.sha256, ignoreCase = true)) {
                    "TFLite SHA-256 does not match the certificate."
                }
                require(isTflite(modelTemp)) { "The selected file is not a TFLite flatbuffer." }
                require(hasSupportedContract(modelTemp)) {
                    "The TFLite tensor contract must be float32 [1,112,112,3] to [1,512]."
                }
                val storedModel = modelFile(actualSha256)
                val storedModelIsComplete = storedModel.isFile &&
                    sha256(storedModel).equals(actualSha256, ignoreCase = true)
                if (!storedModelIsComplete) {
                    // A hash-named file can be an orphan from an interrupted earlier install.
                    // It is safe to replace only when it is not a valid copy of this artifact.
                    if (storedModel.exists() && !storedModel.delete()) {
                        throw IllegalStateException("Could not replace the stored face model.")
                    }
                    if (!modelTemp.renameTo(storedModel)) {
                        throw IllegalStateException("Could not store the face model.")
                    }
                }
                // AtomicFile replaces the small provenance document only after the complete
                // model is in place. A crash therefore leaves either the old or new pair,
                // never a provenance reference to a partially copied model.
                writeProvenanceAtomically(certificateBytes)
                verifiedModel()
                    ?: throw IllegalStateException("The installed model could not be verified.")
                null
            } finally {
                modelTemp.delete()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Keep a previously valid installation usable if the new candidate was rejected.
            refresh()
            UserErrorMessage.from(error, "The model or provenance certificate is invalid.")
        }
    }

    private fun readCertificate(uri: Uri): ByteArray? {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        return input.use { source ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val count = source.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                output.write(buffer, 0, count)
                require(output.size() <= MAX_CERTIFICATE_BYTES) { "Provenance certificate is too large." }
            }
            output.toByteArray()
        }
    }

    private fun validateExisting(): VerifiedFaceModel? {
        val atomic = AtomicFile(provenanceFile)
        // openRead performs the existence check and recovers a legacy .bak file when present.
        return try {
            // openRead also recovers the legacy .bak file left by an interrupted replacement.
            val certificateBytes = atomic.openRead().use { it.readBytes() }
            val certificate = parseCertificate(JSONObject(String(certificateBytes, Charsets.UTF_8)))
            val expectedSha256 = certificate.sha256
            val hashedModel = modelFile(expectedSha256)
            // Accept the fixed-name file only for installations created by an earlier draft.
            val storedModel = when {
                hashedModel.isFile -> hashedModel
                legacyModelFile.isFile -> legacyModelFile
                else -> return null
            }
            val actualSha256 = sha256(storedModel)
            require(actualSha256.equals(expectedSha256, ignoreCase = true)) {
                "Stored TFLite checksum does not match."
            }
            require(isTflite(storedModel)) { "Stored model is not TFLite." }
            if (contractValidatedSha256 != actualSha256) {
                require(hasSupportedContract(storedModel)) {
                    "Stored model tensor contract is unsupported."
                }
                contractValidatedSha256 = actualSha256
            }
            VerifiedFaceModel(
                file = storedModel,
                version = "auraface-v1-${actualSha256.take(16)}",
                sha256 = actualSha256,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseCertificate(json: JSONObject): ModelCertificate {
        require(json.getString("format") == FORMAT) { "Unsupported face-model format." }
        require(json.getString("source") == OFFICIAL_SOURCE) { "Unexpected model source." }
        require(json.getString("sourceRevision") == OFFICIAL_REVISION) { "Unexpected model revision." }
        require(json.getString("sourceArtifact") == "glintr100.onnx") { "Unexpected source artifact." }
        require(json.getString("sourceSha256") == OFFICIAL_ONNX_SHA256) { "Source checksum mismatch." }
        require(json.getString("license") == "Apache-2.0") { "Source license must be Apache-2.0." }
        require(json.getString("conversionLicense") == "Apache-2.0") {
            "Converted model license must be Apache-2.0."
        }
        val trainingData = json.getString("trainingData").trim()
        val normalizedTrainingData = trainingData.lowercase()
        require(
            trainingData.length >= 16 &&
                normalizedTrainingData !in setOf("unknown", "unspecified") &&
                !normalizedTrainingData.contains("name the actual") &&
                !normalizedTrainingData.contains("placeholder") &&
                !normalizedTrainingData.contains("todo") &&
                !normalizedTrainingData.contains("tbd"),
        ) { "Named training-data provenance is required." }
        val conversion = json.getString("conversion").trim()
        require(conversion.isNotBlank() && !conversion.lowercase().contains("describe the conversion")) {
            "Conversion attribution is required."
        }
        val convertedBy = json.getString("convertedBy").trim()
        require(
            convertedBy.isNotBlank() &&
                convertedBy.lowercase() !in setOf("name or organization", "unknown", "todo", "tbd"),
        ) { "Converter identity is required." }
        require(json.getString("inputLayout") == "NHWC") { "Face model must use NHWC input." }
        require(json.getString("colorOrder") == "RGB") { "Face model must use RGB input." }
        require(json.getString("normalization") == "(pixel - 127.5) / 127.5") {
            "Face model normalization does not match the interpreter."
        }
        require(json.getString("outputShape") == "[1,512]") { "Unexpected face-model output shape." }
        val sha256 = json.getString("sha256").lowercase()
        require(Regex("[0-9a-f]{64}").matches(sha256)) { "Invalid TFLite SHA-256." }
        return ModelCertificate(sha256)
    }

    private fun copyAndHash(uri: Uri, destination: File): String {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("TFLite file is unavailable.")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        input.use { source ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    total += count
                    require(total <= MAX_MODEL_BYTES) { "TFLite file is too large." }
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                }
            }
        }
        require(total > 0L) { "TFLite file is empty." }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun hasSupportedContract(file: File): Boolean {
        val interpreter = try {
            Interpreter(file)
        } catch (_: Exception) {
            return false
        } catch (_: LinkageError) {
            return false
        }
        return try {
            val input = interpreter.getInputTensor(0)
            val output = interpreter.getOutputTensor(0)
            interpreter.getInputTensorCount() == 1 &&
                interpreter.getOutputTensorCount() == 1 &&
                input.dataType() == DataType.FLOAT32 &&
                input.shape().contentEquals(intArrayOf(1, 112, 112, 3)) &&
                output.dataType() == DataType.FLOAT32 &&
                output.shape().contentEquals(intArrayOf(1, 512))
        } catch (_: Exception) {
            false
        } finally {
            try {
                interpreter.close()
            } catch (_: Exception) {
                // Best-effort cleanup after the tensor validation result is determined.
            }
        }
    }

    private fun isTflite(file: File): Boolean {
        if (file.length() < 8L) return false
        return FileInputStream(file).use { input ->
            val header = ByteArray(8)
            if (input.read(header) != header.size) return false
            header[4] == 'T'.code.toByte() && header[5] == 'F'.code.toByte() &&
                header[6] == 'L'.code.toByte() && header[7] == '3'.code.toByte()
        }
    }

    private fun modelFile(sha256: String): File = File(directory, "model-$sha256.tflite")

    private fun writeProvenanceAtomically(certificateBytes: ByteArray) {
        val atomic = AtomicFile(provenanceFile)
        val output = atomic.startWrite()
        try {
            output.write(certificateBytes)
            atomic.finishWrite(output)
        } catch (error: Exception) {
            try {
                atomic.failWrite(output)
            } catch (_: Exception) {
                // Preserve the original installation error; openRead will recover any backup.
            }
            throw error
        }
    }

    private companion object {
        const val FORMAT = "auraface-v1-tflite-v1"
        const val OFFICIAL_SOURCE = "https://huggingface.co/fal/AuraFace-v1"
        const val OFFICIAL_REVISION = "af6d057c9b0ec4071d4c49c80e3539258798b609"
        const val OFFICIAL_ONNX_SHA256 = "a7933ea5330113b01c9b60351d8f4c33003f145d8470ac5f0e52ee2effe25c60"
        const val MAX_CERTIFICATE_BYTES = 16 * 1024
        const val MAX_MODEL_BYTES = 512L * 1024 * 1024
    }
}
