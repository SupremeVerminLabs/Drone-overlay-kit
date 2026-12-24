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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.ui.CenterPanel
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

/**
 * One imported 3D result. [file] is the .ply, .las or .obj to open; its textures sit beside it. [cloud] is true for a
 * point cloud (LAS, or a PLY without faces), false for a mesh; it only picks the library row's icon.
 */
data class ModelEntry(val id: String, val name: String, val file: File, val sizeBytes: Long, val importedMs: Long, val kind: String, val cloud: Boolean = false)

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
                .put("cloud", isCloud(main))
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
            "glb", "gltf" -> throw ImportProblem(Model3dReader.GLTF_MESSAGE)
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
                val cloud = if (j.has("cloud")) j.optBoolean("cloud") else isCloud(f) // folders from before pack 04 have no "cloud"
                ModelEntry(d.name, j.optString("name", d.name), f, j.optLong("size", f.length()), j.optLong("imported", d.lastModified()),
                    j.optString("kind", f.extension.uppercase(Locale.US)), cloud)
            } catch (e: Exception) {
                null
            }
        }.sortedByDescending { it.importedMs }
    }

    /** LAS is always points; OBJ always a mesh; a PLY is points unless its header declares faces. */
    private fun isCloud(f: File): Boolean = when (f.extension.lowercase(Locale.US)) {
        "las" -> true
        "ply" -> !plyHasFaces(f)
        else -> false
    }

    /** Reads only the PLY header (at most 64 KB) and looks for "element face N" with N above zero. */
    private fun plyHasFaces(f: File): Boolean = runCatching {
        val buf = ByteArray(64 * 1024)
        val n = f.inputStream().use { input ->
            var got = 0
            while (got < buf.size) { val r = input.read(buf, got, buf.size - got); if (r < 0) break; got += r }
            got
        }
        val header = String(buf, 0, n, Charsets.ISO_8859_1).substringBefore("end_header")
        header.lineSequence().any { line ->
            val parts = line.trim().split(Regex("\\s+"))
            parts.size >= 3 && parts[0] == "element" && parts[1] == "face" && (parts[2].toLongOrNull() ?: 0L) > 0L
        }
    }.getOrDefault(false)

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

private fun dayText(ms: Long): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    val pattern = if (now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)) "MMM d" else "MMM d, yyyy"
    return SimpleDateFormat(pattern, Locale.US).format(Date(ms))
}

@Composable
private fun RowAction(label: String, modifier: Modifier = Modifier, fill: Color, text: Color, onClick: () -> Unit) {
    Box(modifier.height(48.dp).widthIn(min = 72.dp).clip(RoundedCornerShape(8.dp)).background(fill).clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = text, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** The pinned full-width footer button (pack 04 frames 18-21): Import file, or Back to flight while airborne. */
@Composable
private fun WideButton(label: String, icon: ImageVector?, tag: String, onClick: () -> Unit) {
    val pal = LocalPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(pal.accent).clickable(onClick = onClick).testTag(tag)
        .padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = pal.onLight)
        Text(label, color = pal.onLight, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** What the panel's message line is: progress or done (one accent line), a refused format, or another import problem. */
private enum class NoticeKind { INFO, LAZ, GLTF, ERROR }

private fun noticeKind(message: String): NoticeKind = when {
    message == Model3dReader.LAZ_MESSAGE -> NoticeKind.LAZ
    message == Model3dReader.GLTF_MESSAGE -> NoticeKind.GLTF
    message.startsWith("Importing ") || message.startsWith("Imported ") || message.startsWith("Deleted ") -> NoticeKind.INFO
    else -> NoticeKind.ERROR
}

/** An import problem explained inline (frame 20): an icon (shape cue), what happened, and what to pick instead. */
@Composable
private fun ImportProblemBlock(kind: NoticeKind, message: String) {
    val pal = LocalPalette.current
    val (title, sub) = when (kind) {
        NoticeKind.LAZ -> "Compressed LAZ is unsupported" to "Choose an uncompressed LAS or PLY instead."
        NoticeKind.GLTF -> "glTF and GLB are unsupported" to "Choose an OBJ ZIP, a PLY or an uncompressed LAS instead."
        else -> "Couldn't import that file" to message
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(if (kind == NoticeKind.ERROR) DsIcons.Warn else DsIcons.Info, null, Modifier.size(32.dp), tint = pal.caution)
        Column(Modifier.weight(1f)) {
            Text(title, color = pal.text, fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
            Gap(2.dp)
            Text(sub, color = pal.secondary, fontSize = 13.sp, lineHeight = 16.sp)
        }
    }
    if (kind != NoticeKind.ERROR) {
        Gap(8.dp)
        Text("For textures, use an OBJ ZIP with materials and images.", color = pal.secondary, fontSize = 12.sp, lineHeight = 15.sp)
    }
}

/**
 * Imported 3D results (pack 04 frames 18-21): an empty state or one row per model with Open and Delete (Delete needs a
 * second tap), import problems explained inline, and Import file pinned at the bottom. While [flying], Open shows an
 * inline "land first" note with Back to flight instead of opening the full-screen viewer (the caller keeps its own
 * guard as well). [onBackToFlight] defaults to [onClose].
 */
@Composable
fun ModelsPanel(
    modifier: Modifier, models: List<ModelEntry>, message: String?, onImport: () -> Unit, onOpen: (ModelEntry) -> Unit,
    onDelete: (ModelEntry) -> Unit, onClose: () -> Unit,
    flying: Boolean = false, onBackToFlight: () -> Unit = onClose,
) {
    val pal = LocalPalette.current
    var armed by remember { mutableStateOf<String?>(null) }
    var locked by remember { mutableStateOf<ModelEntry?>(null) }
    LaunchedEffect(armed) { if (armed != null) { delay(3000); armed = null } }
    LaunchedEffect(flying) { if (!flying) locked = null }
    val lock = locked?.takeIf { flying }
    CenterPanel("3D results", onClose, modifier.testTag("models-panel"), tag = if (flying) "GROUND ONLY" else "LOCAL FILES",
        footer = {
            if (lock != null) WideButton("Back to flight", null, "models-back-to-flight") { locked = null; onBackToFlight() }
            else WideButton("Import file", ModelIcons04.Import, "models-import") { armed = null; onImport() }
        }) {
        if (lock != null) {
            // frame 21: the viewer fills the screen, so it waits for the ground
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(if (lock.cloud) ModelIcons04.Cloud else ModelIcons04.Cube, null, Modifier.size(36.dp), tint = pal.accent)
                Column(Modifier.weight(1f)) {
                    Text("${lock.name} / ${lock.kind}", color = pal.text, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Gap(4.dp)
                    Text("Land first. The viewer fills the screen.", color = pal.caution, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else LibraryBody(models, message, armed, onOpenRow = { m -> armed = null; if (flying) locked = m else onOpen(m) },
            onDeleteRow = { m -> if (armed == m.id) { armed = null; onDelete(m) } else armed = m.id })
    }
}

/** The library itself: an import notice or problem, the empty state, and the rows (frames 18-20). */
@Composable
private fun LibraryBody(models: List<ModelEntry>, message: String?, armed: String?, onOpenRow: (ModelEntry) -> Unit, onDeleteRow: (ModelEntry) -> Unit) {
    val pal = LocalPalette.current
    val kind = message?.let { noticeKind(it) }
    if (message != null && kind != null && kind != NoticeKind.INFO) {
        ImportProblemBlock(kind, message)
        Gap(10.dp)
    } else if (message != null) {
        Text(message, color = pal.accent, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
        Gap(8.dp)
    }
    if (models.isEmpty() && (kind == null || kind == NoticeKind.INFO)) {
        // frame 18
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Icon(ModelIcons04.Cube, null, Modifier.size(44.dp), tint = pal.accent)
            Column(Modifier.weight(1f)) {
                Text("No 3D results yet", color = pal.text, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                Gap(4.dp)
                Text("Import a WebODM or Meshroom result.", color = pal.text, fontSize = 13.sp, lineHeight = 16.sp)
                Gap(4.dp)
                Text("OBJ / ZIP · PLY · LAS (uncompressed)", color = pal.secondary, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold)
                Gap(4.dp)
                Text("WebODM: Textured model (OBJ zip) or Point cloud as PLY/LAS. Meshroom: zip the texturedMesh folder.",
                    color = pal.secondary, fontSize = 12.sp, lineHeight = 15.sp)
            }
        }
    }
    for (m in models) {
        // frame 19
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                Icon(if (m.cloud) ModelIcons04.Cloud else ModelIcons04.Cube, if (m.cloud) "Point cloud" else "Mesh", Modifier.size(24.dp), tint = pal.accent)
            }
            Column(Modifier.weight(1f)) {
                Text(m.name, color = pal.text, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${m.kind} · ${sizeText(m.sizeBytes)} / ${dayText(m.importedMs)}", color = pal.secondary, fontSize = 12.sp, lineHeight = 15.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            RowAction("Open", Modifier.widthIn(min = 86.dp), fill = pal.raised, text = pal.text) { onOpenRow(m) }
            val isArmed = armed == m.id
            RowAction(if (isArmed) "Tap again to delete" else "Delete", Modifier.widthIn(min = 86.dp, max = if (isArmed) 128.dp else 96.dp),
                fill = if (isArmed) pal.danger else pal.raised, text = pal.text) { onDeleteRow(m) }
        }
        Gap(4.dp)
    }
}
