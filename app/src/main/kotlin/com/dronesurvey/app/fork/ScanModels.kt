package com.dronesurvey.app.fork

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.BtnStyle
import com.dronesurvey.app.ui.CenterPanel
import com.dronesurvey.app.ui.DsButton
import com.dronesurvey.app.ui.DsIcons
import com.dronesurvey.app.ui.Gap
import com.dronesurvey.app.ui.LocalPalette
import com.dronesurvey.core.Model3dReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** One imported 3D result. [file] is the .ply, .las or .obj to open; its textures sit beside it. */
data class ModelEntry(val id: String, val name: String, val file: File, val sizeBytes: Long, val importedMs: Long, val kind: String)

/**
 * 3D results the pilot brings back from WebODM or Meshroom, kept in the app's private storage under
 * filesDir/scanmodels/<id>/, each folder with a meta.json beside the model. Nothing here touches the network.
 */
class ScanModels(private val context: Context, private val scope: CoroutineScope) {
    private val root = File(context.filesDir, "scanmodels")
    private val lock = Mutex()
    private val _models = MutableStateFlow<List<ModelEntry>>(emptyList())
    val models: StateFlow<List<ModelEntry>> = _models.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                // half-finished imports from a crash or a killed app
                root.listFiles()?.filter { it.isDirectory && it.name.startsWith(".tmp-") }?.forEach { it.deleteRecursively() }
                _models.value = scan()
            }
        }
    }

    fun clearMessage() { _message.value = null }

    fun import(uri: Uri) {
        scope.launch(Dispatchers.IO) { lock.withLock { doImport(uri) } }
    }

    fun delete(id: String) {
        scope.launch(Dispatchers.IO) {
            lock.withLock {
                val entry = _models.value.firstOrNull { it.id == id } ?: return@withLock
                val dir = File(root, entry.id)
                if (dir.parentFile?.canonicalPath == root.canonicalPath) dir.deleteRecursively()
                _models.value = scan()
                _message.value = "Deleted ${entry.name}"
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ import

    private class ImportProblem(message: String) : Exception(message)

    private fun doImport(uri: Uri) {
        val display = displayName(uri) ?: "model"
        val stem = display.substringBeforeLast('.').ifBlank { "model" }
        _message.value = "Importing $display…"
        val id = "m" + System.currentTimeMillis().toString(36) + (1000..9999).random()
        val tmp = File(root, ".tmp-$id")
        try {
            root.mkdirs()
            tmp.deleteRecursively()
            if (!tmp.mkdirs()) throw ImportProblem("Couldn't make a folder for the model (storage problem).")
            var ext = display.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext !in IMPORTABLE) ext = sniff(uri) ?: ext
            refuse(ext)
            if (ext !in IMPORTABLE) throw ImportProblem("Pick a .ply, .las, .obj or .zip file (\"$display\" isn't one).")
            val mainRel: String
            var note = ""
            if (ext == "zip") {
                mainRel = extractZip(uri, tmp)
            } else {
                val name = safeName(display, ext)
                open(uri).use { input -> FileOutputStream(File(tmp, name)).use { copyCapped(input, it, MAX_TOTAL_BYTES, 0L) } }
                mainRel = name
                if (ext == "obj") note = " (no .mtl or textures came with it: zip the whole folder to keep the photo colours)"
            }
            val dest = File(root, id)
            if (!tmp.renameTo(dest)) throw ImportProblem("Couldn't save the model (storage problem).")
            val main = File(dest, mainRel)
            val size = dest.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val kind = main.extension.uppercase(Locale.US)
            val meta = JSONObject().put("name", stem).put("file", mainRel).put("size", size).put("imported", System.currentTimeMillis()).put("kind", kind)
            File(dest, META).writeText(meta.toString())
            _models.value = scan()
            _message.value = "Imported $stem$note"
        } catch (e: ImportProblem) {
            tmp.deleteRecursively()
            _message.value = e.message
        } catch (e: ZipException) {
            tmp.deleteRecursively()
            _message.value = "The zip is damaged or has an unsafe file path, so it wasn't imported."
        } catch (e: Exception) {
            tmp.deleteRecursively()
            _message.value = "Couldn't import $display: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun refuse(ext: String) {
        when (ext) {
            "laz" -> throw ImportProblem(Model3dReader.LAZ_MESSAGE)
            "glb", "gltf" -> throw ImportProblem("glTF/GLB isn't supported yet: download the OBJ zip (Textured model) or the point cloud as PLY instead.")
        }
    }

    private fun open(uri: Uri): InputStream = context.contentResolver.openInputStream(uri) ?: throw ImportProblem("Couldn't open that file.")

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/')

    /** When the name has no useful extension, look at the first bytes. */
    private fun sniff(uri: Uri): String? = runCatching {
        open(uri).use { input ->
            val b = ByteArray(4)
            var n = 0
            while (n < 4) { val r = input.read(b, n, 4 - n); if (r < 0) break; n += r }
            when {
                n >= 3 && b[0] == 'p'.code.toByte() && b[1] == 'l'.code.toByte() && b[2] == 'y'.code.toByte() -> "ply"
                n == 4 && String(b, Charsets.US_ASCII) == "LASF" -> "las"
                n == 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte() -> "zip"
                n == 4 && String(b, Charsets.US_ASCII) == "glTF" -> "glb"
                else -> null
            }
        }
    }.getOrNull()

    /**
     * Unpacks a zip (WebODM "Textured model", or a zipped Meshroom texturedMesh folder) and returns the path of the main
     * model inside it. Entries that would land outside the folder are refused; at most [MAX_ENTRIES] entries and
     * [MAX_TOTAL_BYTES] unpacked. Every entry is written as a plain file, so a symlink entry can never point anywhere.
     */
    private fun extractZip(uri: Uri, dir: File): String {
        val base = dir.canonicalFile
        var total = 0L
        var entries = 0
        open(uri).use { raw ->
            ZipInputStream(BufferedInputStream(raw, 1 shl 16)).use { zis ->
                while (true) {
                    val e = zis.nextEntry ?: break
                    if (++entries > MAX_ENTRIES) throw ImportProblem("The zip has more than 5,000 files: zip only the model folder.")
                    val name = e.name.replace('\\', '/')
                    if (name.startsWith("/") || name.split('/').any { it == ".." } || (name.length > 1 && name[1] == ':'))
                        throw ImportProblem("The zip has an unsafe file path, so it wasn't imported.")
                    val out = File(base, name).canonicalFile
                    if (out != base && !out.path.startsWith(base.path + File.separator)) throw ImportProblem("The zip has an unsafe file path, so it wasn't imported.")
                    val leaf = name.trimEnd('/').substringAfterLast('/')
                    if (e.isDirectory) { out.mkdirs(); continue }
                    if (name.startsWith("__MACOSX/") || leaf.startsWith("._")) continue // macOS extras, not model files
                    out.parentFile?.mkdirs()
                    FileOutputStream(out).use { total = copyCapped(zis, it, MAX_TOTAL_BYTES, total) }
                }
            }
        }
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        fun ext(f: File) = f.extension.lowercase(Locale.US)
        val objs = files.filter { ext(it) == "obj" }
        val main = PREFERRED_OBJ.firstNotNullOfOrNull { p -> objs.firstOrNull { it.name.equals(p, ignoreCase = true) } }
            ?: objs.maxByOrNull { it.length() }
            ?: files.filter { ext(it) == "ply" || ext(it) == "las" }.maxByOrNull { it.length() }
        if (main == null) {
            files.firstOrNull { ext(it) in setOf("laz", "glb", "gltf") }?.let { refuse(ext(it)) }
            throw ImportProblem("The zip has no .obj, .ply or .las model in it.")
        }
        return main.relativeTo(dir).path
    }

    /** Copies, counting toward [cap]; returns the new running total. */
    private fun copyCapped(input: InputStream, out: FileOutputStream, cap: Long, start: Long): Long {
        val buf = ByteArray(1 shl 16)
        var total = start
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) throw ImportProblem("The model is bigger than 2 GB, which is too much for a phone.")
            out.write(buf, 0, n)
        }
        return total
    }

    private fun safeName(display: String, ext: String): String {
        val stem = display.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().trimStart('.').take(80).ifBlank { "model" }
        return "$stem.$ext"
    }

    // ------------------------------------------------------------------------------------------------ index

    /** Reads each model folder's meta.json; folders without a readable model are left out. Newest first. */
    private fun scan(): List<ModelEntry> {
        val dirs = root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") } ?: return emptyList()
        return dirs.mapNotNull { d ->
            try {
                val j = JSONObject(File(d, META).readText())
                val f = File(d, j.getString("file"))
                if (!f.isFile || !f.canonicalPath.startsWith(d.canonicalPath + File.separator)) return@mapNotNull null
                ModelEntry(d.name, j.optString("name", d.name), f, j.optLong("size", f.length()), j.optLong("imported", d.lastModified()), j.optString("kind", f.extension.uppercase(Locale.US)))
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.importedMs }
    }

    companion object {
        private const val META = "meta.json"
        private const val MAX_ENTRIES = 5000
        private const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
        private val IMPORTABLE = setOf("ply", "las", "obj", "zip")
        /** WebODM's georeferenced and local textured models, and Meshroom's texturing output. */
        private val PREFERRED_OBJ = listOf("odm_textured_model_geo.obj", "odm_textured_model.obj", "texturedMesh.obj")
    }
}

// ---------------------------------------------------------------------------------------------------- panel

private fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format(Locale.US, "%d KB", (bytes + 1023) / 1024)
}

@Composable
private fun RowAction(label: String, modifier: Modifier = Modifier, fill: Color, text: Color, onClick: () -> Unit) {
    Box(modifier.height(48.dp).widthIn(min = 72.dp).clip(RoundedCornerShape(8.dp)).background(fill).clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = text, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** Imported 3D results: Import, a how-to line, and one row per model with Open and Delete (Delete needs a second tap). */
@Composable
fun ModelsPanel(
    modifier: Modifier, models: List<ModelEntry>, message: String?, onImport: () -> Unit, onOpen: (ModelEntry) -> Unit,
    onDelete: (ModelEntry) -> Unit, onClose: () -> Unit,
) {
    val pal = LocalPalette.current
    var armed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(armed) { if (armed != null) { delay(3000); armed = null } }
    CenterPanel("3D results", onClose, modifier.testTag("models-panel"), tag = "TEST BUILD") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DsButton("Import file", DsIcons.File, style = BtnStyle.ACCENT, width = 150.dp, onClick = onImport)
            Text("From WebODM: download the Textured model (OBJ zip) or Point cloud as PLY/LAS. From Meshroom: zip the texturedMesh folder.",
                color = pal.secondary, fontSize = 12.sp, lineHeight = 15.sp, modifier = Modifier.weight(1f))
        }
        if (message != null) {
            Gap(8.dp)
            Text(message, color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Gap(10.dp)
        if (models.isEmpty()) {
            Text("No 3D results yet", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Gap(4.dp)
            Text("Fly a photo grid, process the photos on a PC, then import the result here to look around it.",
                color = pal.secondary, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Gap(8.dp)
        }
        val date = remember { SimpleDateFormat("MMM d, yyyy · h:mm a", Locale.US) }
        for (m in models) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(8.dp)).background(pal.raised.copy(alpha = 0.55f)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(ForkIcons.Model3d, null, Modifier.size(22.dp), tint = pal.accent)
                Column(Modifier.weight(1f)) {
                    Text(m.name, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${m.kind} · ${sizeText(m.sizeBytes)} · ${date.format(Date(m.importedMs))}", color = pal.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                RowAction("Open", fill = pal.accent, text = pal.onLight) { armed = null; onOpen(m) }
                val isArmed = armed == m.id
                RowAction(if (isArmed) "Tap again to delete" else "Delete", Modifier.widthIn(max = if (isArmed) 128.dp else 96.dp), fill = if (isArmed) pal.danger else pal.raised, text = pal.text) {
                    if (isArmed) { armed = null; onDelete(m) } else armed = m.id
                }
            }
            Gap(6.dp)
        }
    }
}
