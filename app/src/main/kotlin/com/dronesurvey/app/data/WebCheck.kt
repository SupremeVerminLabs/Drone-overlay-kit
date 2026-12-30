package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Saved
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * One answer looked up on the internet for a place (weather, airspace). The last good answer is kept on the phone with the
 * time and place it was for, so it can be shown with its age. A failed lookup never replaces it; it sets [problem].
 */
class WebCheck<T : Any>(context: Context, private val name: String, private val parse: (String) -> T?, private val fetch: suspend (LatLon) -> String) {
    private val file = File(context.filesDir, "$name.json")
    private val _saved = MutableStateFlow(load())
    val saved: StateFlow<Saved<T>?> = _saved
    private val _problem = MutableStateFlow<String?>(null)
    /** Why the last try failed; null when it worked. */
    val problem: StateFlow<String?> = _problem
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private fun load(): Saved<T>? = runCatching {
        val o = JSONObject(file.readText())
        parse(o.getString("body"))?.let { Saved(it, LatLon(o.getDouble("lat"), o.getDouble("lon")), o.getLong("ms")) }
    }.getOrNull()

    /** Main thread. */
    suspend fun refresh(at: LatLon) {
        if (_busy.value) return
        // nothing is fetched; the last saved answer stays, with its age
        LocalData.blocked(com.dronesurvey.core.LocalDataMode.lookupName(name))?.let { _problem.value = it; return }
        _busy.value = true
        try {
            val body = withContext(Dispatchers.IO) { fetch(at) }
            val value = parse(body) ?: throw java.io.IOException("unreadable answer")
            val ms = System.currentTimeMillis()
            _saved.value = Saved(value, at, ms)
            _problem.value = null
            withContext(Dispatchers.IO) { file.writeText(JSONObject().put("lat", at.lat).put("lon", at.lon).put("ms", ms).put("body", body).toString()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DroneSurvey/Check", "${file.name}: ${com.dronesurvey.core.CrashScrub.text(e.toString())}")
            _problem.value = if (e.message?.startsWith("HTTP") == true) "The last check didn't work: the service refused it. Try again later." else "The last check didn't work. Is there internet?"
        } finally {
            _busy.value = false
        }
    }

    companion object {
        fun get(url: String): String {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "DroneSurvey Android app")
            return try {
                // the server's own reason, or a refusal looks the same as no internet
                if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode} ${c.errorStream?.bufferedReader()?.use { it.readText().take(200) }}")
                c.inputStream.bufferedReader().use { it.readText() }
            } finally { c.disconnect() }
        }
    }
}
