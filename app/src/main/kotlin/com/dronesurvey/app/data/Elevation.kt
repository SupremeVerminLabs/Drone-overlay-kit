package com.dronesurvey.app.data

import android.content.Context
import android.util.Log
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.Usgs3dep
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Ground heights above sea level from USGS 3DEP (1 m lidar where flown), one point at a time. Answers are kept on the phone,
 * so pins checked once keep their heights with no signal. US only; elsewhere the answer is null and pins sit on the takeoff ground.
 * Areas saved in Going offline ([offline]) answer first, from the phone, with or without signal.
 */
class Elevation(context: Context, private val offline: OfflineHeights? = null) {
    private val file = File(context.filesDir, "elevation-cache.json")
    private val cache = ConcurrentHashMap<String, Double>()
    private val misses = ConcurrentHashMap<String, Long>()
    private val gate = Semaphore(4)

    init {
        runCatching { val o = JSONObject(file.readText()); o.keys().forEach { k -> cache[k] = o.getDouble(k) } }
    }

    private fun key(p: LatLon) = String.format(Locale.ROOT, "%.5f,%.5f", p.lat, p.lon)   // about 1 m

    fun cached(p: LatLon): Double? = cache[key(p)] ?: offline?.heightAt(p)

    suspend fun height(p: LatLon): Double? {
        val k = key(p)
        cache[k]?.let { return it }
        offline?.let { o -> withContext(Dispatchers.IO) { o.heightAt(p) } }?.let { return it }
        misses[k]?.let { if (System.currentTimeMillis() - it < 10 * 60_000) return null }   // don't hammer USGS after a failure
        if (LocalData.on.value) return null   // saved heights only
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                try {
                    val c = URL(Usgs3dep.pointQueryUrl(p)).openConnection() as HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 10000
                    c.setRequestProperty("User-Agent", "DroneSurvey Android app")
                    val body = c.inputStream.bufferedReader().use { it.readText() }
                    val v = Usgs3dep.parsePointQuery(body)
                    if (v != null) { cache[k] = v; save() } else misses[k] = System.currentTimeMillis()
                    v
                } catch (e: Exception) {
                    misses[k] = System.currentTimeMillis()
                    Log.w("DroneSurvey/Elev", "height lookup failed: ${e.message}")
                    null
                }
            }
        }
    }

    @Synchronized private fun save() {
        runCatching {
            val o = JSONObject(); cache.entries.take(20_000).forEach { (k, v) -> o.put(k, v) }
            file.writeText(o.toString())
        }
    }
}
