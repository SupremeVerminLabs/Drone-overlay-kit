package com.dronesurvey.app.data

import com.dronesurvey.core.Flyability
import com.dronesurvey.core.ForecastHour
import com.dronesurvey.core.LatLon
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The preflight weather check's forecast, from Open-Meteo (free for non-commercial use, CC BY 4.0). Only a rounded
 * position goes out (core Flyability.forecastUrl). A forecast for the same spot is reused for 30 minutes.
 */
class WeatherCheck {
    data class Forecast(val at: LatLon, val fetchedMs: Long, val hours: List<ForecastHour>)

    @Volatile private var last: Forecast? = null

    suspend fun forecast(at: LatLon, force: Boolean = false): Forecast {
        val url = Flyability.forecastUrl(at)
        last?.let { if (!force && Flyability.forecastUrl(it.at) == url && System.currentTimeMillis() - it.fetchedMs < 30 * 60_000L) return it }
        val text = withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000; c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", "DroneSurvey Android app")
                val code = c.responseCode
                val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299 && body.isEmpty()) throw java.io.IOException("Forecast server answered $code")
                body
            } finally { c.disconnect() }
        }
        return Forecast(at, System.currentTimeMillis(), Flyability.parse(text)).also { last = it }
    }
}
