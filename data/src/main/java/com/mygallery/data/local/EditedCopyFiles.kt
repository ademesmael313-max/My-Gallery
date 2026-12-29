package com.mygallery.data.local

import android.content.Context
import java.io.File

/** Only direct children of the editor's private output directory are safe deletion targets. */
fun isAppOwnedEditedCopy(context: Context, path: String): Boolean {
    val file = File(path).canonicalFile
    val directory = File(context.filesDir, "edited-copies").canonicalFile
    return file.parentFile == directory &&
        file.name.endsWith(".jpg", ignoreCase = true) &&
        file.name.contains("-edited-")
}

/** Restored files live in a hash-named archive directory below the app's private media root. */
fun isAppOwnedPortableRestore(context: Context, path: String): Boolean {
    val file = File(path).canonicalFile
    val root = File(context.filesDir, "portable-library/media").canonicalFile
    val archiveDirectory = file.parentFile?.canonicalFile ?: return false
    return archiveDirectory.parentFile == root &&
        archiveDirectory.name.matches(Regex("[a-f0-9]{64}")) &&
        file.parentFile == archiveDirectory &&
        file.name.startsWith("photo-") &&
        file.name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp")
}
