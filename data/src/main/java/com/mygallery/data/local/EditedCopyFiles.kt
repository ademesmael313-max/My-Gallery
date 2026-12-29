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
