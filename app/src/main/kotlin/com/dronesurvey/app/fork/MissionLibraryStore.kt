package com.dronesurvey.app.fork

import android.content.Context
import android.util.Log
import com.dronesurvey.core.LibraryEntry
import com.dronesurvey.core.Mission
import com.dronesurvey.core.MissionLibraryIndex
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.MissionProgressBook
import com.dronesurvey.core.MissionSource
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The phone's mission library (core/MissionLibrary.kt): each mission's file exactly as it arrived, in the app's own storage
 * (never shared storage), plus a small index. Opening one goes through the same reader and review as the original file.
 */
class MissionLibraryStore(context: Context, private val scope: CoroutineScope) {
    private val dir = File(context.filesDir, "missions/library").apply { mkdirs() }
    private val indexFile = File(dir, "index.txt")
    private val lock = Mutex()
    private val _entries = MutableStateFlow<List<LibraryEntry>>(emptyList())
    /** Saved first, then newest first. */
    val entries: StateFlow<List<LibraryEntry>> = _entries

    init {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { MissionLibraryIndex.decode(indexFile.takeIf { it.exists() }?.readText() ?: "") }.getOrDefault(emptyList()).filter { file(it.id).exists() }
            }
            if (_entries.value.isEmpty()) _entries.value = MissionLibraryIndex.sorted(list)
        }
    }

    private fun file(id: String) = File(dir, "$id.dsmission")

    private suspend fun write(list: List<LibraryEntry>) {
        _entries.value = MissionLibraryIndex.sorted(list)
        withContext(Dispatchers.IO) {
            runCatching { dir.mkdirs(); File(dir, "index.tmp").apply { writeText(MissionLibraryIndex.encode(list)); renameTo(indexFile) } }.onFailure { Log.w(TAG, "index: ${it.message}") }
        }
    }

    /** Keeps a mission that was just opened; the same file again moves its entry to the top. Returns its entry. */
    suspend fun add(text: String, m: Mission, fileName: String, source: MissionSource, checked: Boolean, sha256: String): LibraryEntry = lock.withLock {
        val now = System.currentTimeMillis()
        val bytes = text.toByteArray(Charsets.UTF_8)
        val e = LibraryEntry(MissionLibraryIndex.newId(sha256, now), m.name, fileName, source, now, bytes.size.toLong(), m.droneName, m.route.size, sha256, checked = checked)
        val (keep, drop) = MissionLibraryIndex.add(_entries.value, e)
        val mine = keep.first()
        withContext(Dispatchers.IO) {
            if (!file(mine.id).exists()) runCatching { dir.mkdirs(); File(dir, "${mine.id}.tmp").apply { writeBytes(bytes); renameTo(file(mine.id)) } }
            drop.forEach { file(it.id).delete() }
        }
        write(keep)
        mine
    }

    suspend fun read(id: String): String? {
        if (!MissionLibraryIndex.validId(id)) return null
        return withContext(Dispatchers.IO) { runCatching { file(id).takeIf { it.exists() }?.readText() }.getOrNull() }
    }

    fun rename(id: String, name: String) = scope.launch { lock.withLock { write(MissionLibraryIndex.rename(_entries.value, id, name)) } }
    fun setSaved(id: String, saved: Boolean) = scope.launch { lock.withLock { write(MissionLibraryIndex.setSaved(_entries.value, id, saved)) } }
    fun delete(id: String) = scope.launch {
        lock.withLock {
            write(_entries.value.filter { it.id != id })
            withContext(Dispatchers.IO) { if (MissionLibraryIndex.validId(id)) file(id).delete() }
        }
    }

    companion object { private const val TAG = "DroneSurvey/Library" }
}

/** Mission progress files (core/MissionProgress.kt), one per mission file and name, in the app's own storage. */
class MissionProgressStore(context: Context) {
    private val dir = File(context.filesDir, "missions/progress").apply { mkdirs() }
    private fun file(key: String) = File(dir, MissionProgressBook.fileName(key))

    fun load(key: String): MissionProgress? = runCatching { file(key).takeIf { it.exists() }?.readText()?.let { MissionProgressBook.decode(it) } }.getOrNull()?.takeIf { it.key == key }

    fun save(p: MissionProgress) {
        runCatching { dir.mkdirs(); File(dir, "progress.tmp").apply { writeText(MissionProgressBook.encode(p)); renameTo(file(p.key)) } }.onFailure { Log.w("DroneSurvey/Progress", "save: ${it.message}") }
    }

    fun delete(key: String) { runCatching { file(key).delete() } }
}
