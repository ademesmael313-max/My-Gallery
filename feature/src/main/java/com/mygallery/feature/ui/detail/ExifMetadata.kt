package com.mygallery.feature.ui.detail

import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

data class ExifMetadata(
    val camera: String? = null,
    val lens: String? = null,
    val exposure: String? = null,
    val aperture: String? = null,
    val iso: Int? = null,
    val focalLength: String? = null,
    val dateTime: String? = null,
) {
    val hasValues: Boolean
        get() = camera != null || lens != null || exposure != null || aperture != null ||
            iso != null || focalLength != null || dateTime != null
}

/** Read metadata off the main thread; Telegram often strips EXIF, so absence is a normal result. */
fun readExifMetadata(path: String?): ExifMetadata? {
    if (path.isNullOrBlank()) return null
    val file = File(path)
    if (!file.isFile) return null
    return try {
        file.inputStream().use { input ->
            val exif = ExifInterface(input)
            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()
            val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()
            val camera = when {
                make.isNullOrBlank() -> model?.takeIf { it.isNotBlank() }
                model.isNullOrBlank() || model.equals(make, ignoreCase = true) -> make
                else -> "$make $model"
            }
            val exposureSeconds = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
            val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
            val focalLength = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
            val iso = exif.getAttributeInt("ISOSpeedRatings", 0).takeIf { it > 0 }
            ExifMetadata(
                camera = camera?.takeIf { it.isNotBlank() },
                lens = exif.getAttribute("LensModel")?.trim()?.takeIf { it.isNotBlank() }
                    ?: exif.getAttribute("LensInfo")?.trim()?.takeIf { it.isNotBlank() },
                exposure = if (exposureSeconds > 0.0) {
                    if (exposureSeconds >= 1.0) {
                        "%.1f s".format(Locale.US, exposureSeconds)
                    } else {
                        "1/%d s".format(Locale.US, (1.0 / exposureSeconds).roundToInt())
                    }
                } else {
                    null
                },
                aperture = if (aperture > 0.0) "f/%.1f".format(Locale.US, aperture) else null,
                iso = iso,
                focalLength = if (focalLength > 0.0) {
                    "%.0f mm".format(Locale.US, focalLength)
                } else {
                    null
                },
                dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?.trim()?.takeIf { it.isNotBlank() },
            )
        }
    } catch (_: Exception) {
        null
    }?.takeIf { it.hasValues }
}
