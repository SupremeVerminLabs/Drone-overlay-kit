package com.dronesurvey.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.dronesurvey.core.SurveyRecords
import java.io.File

/**
 * The drone's small photo previews that the field check reads after landing, kept on the phone (files/survey/previews) so
 * Full survey mode's repeat-a-photo guide can show the old picture next to the live one. Only what the field check already
 * read; nothing is copied from the card for this.
 */
object PhotoPreviews {
    @Volatile var dir: File? = null

    private fun fileFor(droneFile: String): File? {
        val name = SurveyRecords.baseName(droneFile).replace(Regex("[^A-Za-z0-9._-]"), "_").takeIf { it.isNotBlank() } ?: return null
        return dir?.let { File(it, "$name.jpg") }
    }

    /** Saves a preview (any thread). A failure only means no picture for the guide. */
    fun save(droneFile: String, preview: Bitmap) {
        val f = fileFor(droneFile) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".part")
            tmp.outputStream().use { preview.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }.onFailure { Log.w("DroneSurvey/Previews", "save", it) }
    }

    /** The saved preview of [droneFile], or null. */
    fun load(droneFile: String?): Bitmap? = droneFile?.let { fileFor(it) }?.takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
}
