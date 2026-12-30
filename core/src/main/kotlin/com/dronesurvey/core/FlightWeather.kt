package com.dronesurvey.core

import java.util.Locale

/** An answer fetched from the internet, with the place it was asked for and when. */
data class Saved<T>(val value: T, val at: LatLon, val fetchedMs: Long) {
    /** True only when it is recent and for about this place. A clock that went backwards counts as old. */
    fun current(here: LatLon?, nowMs: Long, maxAgeMs: Long, maxMoveM: Double): Boolean =
        nowMs - fetchedMs in 0..maxAgeMs && here != null && Geo.distanceM(at, here) <= maxMoveM

    /** "5 min ago", plus how far away it was asked for when that matters. */
    fun ageText(here: LatLon?, nowMs: Long, maxMoveM: Double): String {
        val min = (nowMs - fetchedMs) / 60_000
        val age = when {
            nowMs < fetchedMs -> "at an unknown time"
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 48 * 60 -> "${min / 60} h ago"
            else -> "${min / (24 * 60)} days ago"
        }
        val d = here?.let { Geo.distanceM(at, it) }
        return age + if (d != null && d > maxMoveM) ", for a place ${Units.distance(d)} away" else ""
    }
}

enum class Verdict(val label: String) { GO("Go"), CAUTION("Caution"), NO_GO("No-go"), UNKNOWN("Unknown") }

/** The worst of now and the next two hours. Metres per second, degrees C, percent and metres; null when the forecast left it out. */
data class Weather(
    val tempC: Double?, val precipMm: Double?, val code: Int?, val windLowMs: Double?, val gustMs: Double?,
    val wind80Ms: Double?, val wind120Ms: Double?, val rainPct: Double?, val visibilityM: Double?,
)

data class WeatherCall(val verdict: Verdict, val reasons: List<String>) {
    val line: String get() = "Weather: ${verdict.label}"
}

/** Flight weather from Open-Meteo, and the go / no-go line. Advice only: nothing here blocks or sends anything. */
object FlightWeather {
    const val WIND_LIMIT_MS = 10.5
    const val WIND_CAUTION_MS = WIND_LIMIT_MS * 0.7

    /** The drone's wind limit: the low end of DJI's figure for it (DroneSpecs), [WIND_LIMIT_MS] for a drone the app doesn't know. */
    fun windLimitMs(model: DroneModel): Double = DroneSpecs.of(model)?.windLimitMs ?: WIND_LIMIT_MS
    const val MAX_AGE_MS = 60 * 60_000L
    const val MAX_MOVE_M = 10_000.0
    private const val THREE_MILES_M = 4828.0

    // two decimals (about 1 km) is plenty for a forecast, and tells the weather service less about where the pilot is
    fun url(p: LatLon): String = String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f", p.lat, p.lon) +
        "&current=temperature_2m,precipitation,weather_code,wind_speed_10m,wind_gusts_10m" +
        "&hourly=wind_speed_80m,wind_speed_120m,precipitation_probability,visibility" +
        "&wind_speed_unit=ms&timeformat=unixtime&forecast_hours=3"

    /** Null when the answer isn't a forecast (an error page or an error message). */
    fun parse(body: String): Weather? = runCatching {
        val o = MiniJson.parse(body) as Map<*, *>
        val now = o["current"] as Map<*, *>
        val hours = o["hourly"] as Map<*, *>
        fun cur(k: String) = (now[k] as? Number)?.toDouble()
        // Open-Meteo's chance of rain is for the hour before each time, so three times cover the next two hours.
        // every hour has to be there: one missing hour is missing data, not a calm one
        fun hourly(k: String): List<Double>? = (hours[k] as? List<*>)?.map { (it as? Number)?.toDouble() ?: return null }?.takeIf { it.isNotEmpty() }
        Weather(cur("temperature_2m"), cur("precipitation"), cur("weather_code")?.toInt(), cur("wind_speed_10m"), cur("wind_gusts_10m"),
            hourly("wind_speed_80m")?.max(), hourly("wind_speed_120m")?.max(), hourly("precipitation_probability")?.max(), hourly("visibility")?.min())
    }.getOrNull()

    fun call(saved: Saved<Weather>?, here: LatLon?, nowMs: Long, model: DroneModel): WeatherCall {
        if (saved == null) return WeatherCall(Verdict.UNKNOWN, listOf("No weather data."))
        if (!saved.current(here, nowMs, MAX_AGE_MS, MAX_MOVE_M))
            return WeatherCall(Verdict.UNKNOWN, listOf("The saved weather is old or for another place (checked ${saved.ageText(here, nowMs, MAX_MOVE_M)})."))
        val w = saved.value
        val no = ArrayList<String>(); val care = ArrayList<String>()

        val high = listOfNotNull(w.windLowMs, w.wind80Ms, w.wind120Ms).maxOrNull()
        val limit = windLimitMs(model)
        for ((name, v) in listOf("Wind" to high, "Gusts" to w.gustMs)) when {
            v == null -> {}
            v > limit -> no += "$name ${Units.mph(v)}, over the drone's ${Units.mph(limit)} limit."
            v >= limit * 0.7 -> care += "$name ${Units.mph(v)}, close to the drone's ${Units.mph(limit)} limit."
        }
        val code = w.code ?: 0
        // WMO weather codes: 45 and 48 are fog, 51 and up are drizzle, rain, snow and storms
        if ((w.precipMm ?: 0.0) > 0.0 || code >= 51) no += "Rain or snow now."
        else w.rainPct?.let { r -> if (r >= 60) no += "Rain likely (${r.toInt()}%)." else if (r >= 30) care += "Rain possible (${r.toInt()}%)." }
        if (code == 45 || code == 48) care += "Fog."
        w.tempC?.let { c ->
            // like the rest of the app, an unknown drone gets the narrower range (0 C)
            val low = DroneSpecs.of(model)?.lowTempC ?: 0.0
            if (c < low || c > 40.0) care += "${temp(c)} is outside the drone's range (${temp(low)} to ${temp(40.0)})."
            else if (c < 5.0) care += "Cold (${temp(c)}): the battery won't last as long."
        }
        w.visibilityM?.let { if (it < THREE_MILES_M) care += "Visibility ${Units.distance(it)}, under 3 miles." }

        val missing = listOf("wind near the ground" to w.windLowMs, "gusts" to w.gustMs, "wind at 260 ft" to w.wind80Ms, "wind at 400 ft" to w.wind120Ms,
            "temperature" to w.tempC, "rain" to w.precipMm, "conditions" to w.code, "chance of rain" to w.rainPct, "visibility" to w.visibilityM)
            .filter { it.second == null }.map { it.first }
        return when {
            no.isNotEmpty() -> WeatherCall(Verdict.NO_GO, no + care)
            missing.isNotEmpty() -> WeatherCall(Verdict.UNKNOWN, listOf("Not reported: ${missing.joinToString(", ")}.") + care)
            care.isNotEmpty() -> WeatherCall(Verdict.CAUTION, care)
            else -> WeatherCall(Verdict.GO, emptyList())
        }
    }

    fun temp(c: Double): String = String.format(Locale.US, "%.0f °F (%.0f °C)", c * 9 / 5 + 32, c)
}
