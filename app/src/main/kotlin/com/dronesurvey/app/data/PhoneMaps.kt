package com.dronesurvey.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.PhoneMapException
import com.dronesurvey.core.PhoneMapInfo
import com.dronesurvey.core.PhoneMapReader
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One phone map (an overhead picture from the planner, docs/PHONE_MAP.md), kept in the app so it works offline. */
data class PhoneMap(val id: String, val info: PhoneMapInfo, val picture: File, val visible: Boolean)

/** Phone maps opened from .dsmap files: the picture and its description copied into the app's storage. Looking only. */
class PhoneMaps(context: Context) {
    private val dir = File(context.filesDir, "maps").apply { mkdirs() }
    private val index = File(dir, "index.json")
    private val resolver = context.contentResolver
    private val cache = context.cacheDir
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _maps = MutableStateFlow<List<PhoneMap>>(emptyList())
    val maps: StateFlow<List<PhoneMap>> = _maps
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    /** Where to move the map once after a map is opened (a new value each time). */
    private val _focus = MutableStateFlow<Pair<Long, LatLon>?>(null)
    val focus: StateFlow<Pair<Long, LatLon>?> = _focus

    init { scope.launch { load() } }

    private fun load() {
        val list = runCatching { JSONArray(index.readText()) }.getOrNull() ?: JSONArray()
        _maps.value = (0 until list.length()).mapNotNull { i ->
            val o = list.getJSONObject(i); val id = o.getString("id")
            val pic = File(dir, "$id.pic"); val json = File(dir, "$id.json")
            if (!pic.exists() || !json.exists()) return@mapNotNull null
            runCatching { PhoneMap(id, PhoneMapReader.parse(json.readText()).first, pic, o.optBoolean("visible", true)) }.getOrNull()
        }
    }

    private fun saveIndex() {
        val a = JSONArray(); _maps.value.forEach { a.put(JSONObject().put("id", it.id).put("visible", it.visible)) }
        runCatching { index.writeText(a.toString()) }
    }

    fun import(uri: Uri) = scope.launch {
        val tmp = File(cache, "open.${PhoneMapReader.EXTENSION}")
        try {
            resolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024); var total = 0L
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        total += r; if (total > PhoneMapReader.MAX_BYTES) throw PhoneMapException("That file is bigger than a phone map can be (64 MB).")
                        out.write(buf, 0, r)
                    }
                }
            } ?: throw PhoneMapException("Couldn't open that file.")
            val (info, picture) = PhoneMapReader.read(tmp)
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(picture, 0, picture.size, b)
            if (b.outWidth != info.width || b.outHeight != info.height) throw PhoneMapException("The map's picture doesn't decode at the size it says (${info.width} × ${info.height}).")
            val id = UUID.randomUUID().toString().take(8)
            File(dir, "$id.pic").writeBytes(picture)
            File(dir, "$id.json").writeText(withContext(Dispatchers.IO) { zipJson(tmp) })
            _maps.value = _maps.value + PhoneMap(id, info, File(dir, "$id.pic"), true)
            saveIndex()
            _focus.value = System.nanoTime() to info.centre
            _message.value = "Added ${info.name}: ${info.box.sizeText()}" + if (info.metresPerPixel > 0) ", ${"%.0f".format(info.metresPerPixel * 100)} cm per pixel." else "."
        } catch (e: PhoneMapException) {
            _message.value = e.message
        } catch (e: Exception) {
            _message.value = "Couldn't read that file: ${e.message ?: displayName(uri)}"
        } finally {
            tmp.delete()
        }
    }

    private fun zipJson(f: File): String = java.util.zip.ZipFile(f).use { z -> z.getInputStream(z.getEntry("map.json")).use { String(it.readBytes(), Charsets.UTF_8) } }

    fun setVisible(id: String, visible: Boolean) { _maps.value = _maps.value.map { if (it.id == id) it.copy(visible = visible) else it }; saveIndex() }

    fun show(id: String) { _maps.value.firstOrNull { it.id == id }?.let { _focus.value = System.nanoTime() to it.info.centre } }

    fun remove(id: String) {
        _maps.value = _maps.value.filterNot { it.id == id }
        File(dir, "$id.pic").delete(); File(dir, "$id.json").delete(); saveIndex()
    }

    fun clearMessage() { _message.value = null }

    /** The screen has moved the map: don't move it again when the screen is rebuilt. */
    fun focusDone() { _focus.value = null }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
}
