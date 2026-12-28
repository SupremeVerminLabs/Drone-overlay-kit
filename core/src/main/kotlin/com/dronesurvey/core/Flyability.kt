package com.dronesurvey.core

import kotlin.math.roundToInt

/**
 * The flyability check before a flight: wind (at 10, 80 and 120 m), gusts, rain, temperature, visibility and daylight for
 * the next hours, from Open-Meteo's forecast, judged against the drone's own limits. Advice only: it never blocks a flight
 * or sends anything to the drone. The forecast request carries only a rounded position ([forecastUrl]).
 */
data class ForecastHour(
    val epochSec: Long,
    val wind10Ms: Double?, val wind80Ms: Double?, val wind120Ms: Double?,
    val gust10Ms: Double?,
    val precipProbPct: Int?, val precipMm: Double?,
    val weatherCode: Int?,
    val tempC: Double?,
    val visibilityM: Double?,
    val isDay: Boolean?,
)

enum class Flyable(val label: String) { GOOD("Good"), CAUTION("Caution"), NOT_ADVISED("Not advised") }

data class HourVerdict(val hour: ForecastHour, val level: Flyable, val reasons: List<String>)

/** A drone's weather limits, from DJI's published specs. */
data class WeatherLimits(val maxWindMs: Double, val minTempC: Double, val maxTempC: Double)

object Flyability {
    /**
     * DJI's figures: Mini 2 resists wind up to 10.7 m/s (level 5), 0 to 40 °C; Mavic Air 2 29 to 38 km/h, of which the
     * lower end (8.0 m/s) is used, -10 to 40 °C. Any other drone gets the stricter of the two.
     */
    fun limits(model: DroneModel): WeatherLimits = when (model) {
        DroneModel.MINI_2, DroneModel.DEMO -> WeatherLimits(10.7, 0.0, 40.0)
        DroneModel.MAVIC_AIR_2 -> WeatherLimits(8.0, -10.0, 40.0)
        DroneModel.OTHER -> WeatherLimits(8.0, 0.0, 40.0)
    }

    /** Caution once steady wind passes this share of the limit, or gusts pass [GUST_CAUTION]. */
    const val WIND_CAUTION = 0.7
    const val GUST_CAUTION = 0.8
    /** FAA Part 107's minimum visibility, 3 statute miles. */
    const val MIN_VISIBILITY_M = 4828.0

    private val THUNDER = setOf(95, 96, 99)
    private val SNOW_OR_ICE = setOf(56, 57, 66, 67, 71, 73, 75, 77, 85, 86)
    private val FOG = setOf(45, 48)

    fun judge(h: ForecastHour, lim: WeatherLimits): HourVerdict {
        val no = ArrayList<String>(); val care = ArrayList<String>()
        // the strongest steady wind at any height up to 120 m, since a survey climbs through all of them
        val winds = listOf(10 to h.wind10Ms, 80 to h.wind80Ms, 120 to h.wind120Ms).mapNotNull { (m, v) -> v?.let { m to it } }
        winds.maxByOrNull { it.second }?.let { (m, v) ->
            val line = "Wind ${speed(v)} at $m m (drone's limit ${speed(lim.maxWindMs)})"
            if (v > lim.maxWindMs) no += line else if (v > lim.maxWindMs * WIND_CAUTION) care += line
        }
        h.gust10Ms?.let { g ->
            val line = "Gusts ${speed(g)} near the ground"
            if (g > lim.maxWindMs) no += line else if (g > lim.maxWindMs * GUST_CAUTION) care += line
        }
        val code = h.weatherCode
        when {
            code in THUNDER -> no += "Thunderstorms forecast"
            code in SNOW_OR_ICE -> no += "Snow or freezing rain forecast"
            (h.precipMm ?: 0.0) >= 0.5 -> no += "Rain ${fmt1(h.precipMm!!)} mm in the hour; these drones aren't waterproof"
            (h.precipMm ?: 0.0) > 0.0 -> care += "Light rain ${fmt1(h.precipMm!!)} mm in the hour"
            (h.precipProbPct ?: 0) >= 30 -> care += "${h.precipProbPct}% chance of rain"
        }
        h.tempC?.let { t ->
            when {
                t < lim.minTempC || t > lim.maxTempC -> no += "${fmt1(t)} °C is outside the drone's ${lim.minTempC.roundToInt()} to ${lim.maxTempC.roundToInt()} °C range"
                t < lim.minTempC + 5 -> care += "Cold (${fmt1(t)} °C): batteries drain faster; warm them first"
            }
        }
        if (code in FOG) care += "Fog forecast"
        h.visibilityM?.let { if (it < MIN_VISIBILITY_M) care += "Visibility under 3 miles (${fmt1(it / 1609.344)} mi)" }
        if (h.isDay == false) care += "Dark: night flying needs anti-collision lights"
        val level = if (no.isNotEmpty()) Flyable.NOT_ADVISED else if (care.isNotEmpty()) Flyable.CAUTION else Flyable.GOOD
        return HourVerdict(h, level, no + care)
    }

    /** "8.2 m/s (18 mph)". */
    fun speed(ms: Double): String = "${fmt1(ms)} m/s (${(ms * 2.236936).roundToInt()} mph)"

    private fun fmt1(d: Double) = SurveyRecords.fmt(d, 1)

    const val ATTRIBUTION = "Weather data by Open-Meteo.com (CC BY 4.0)"

    /**
     * The forecast request. Only the position goes out, rounded to 0.01° (about 1 km, finer than the forecast grid), with
     * nothing else about the pilot or the drone.
     */
    fun forecastUrl(at: LatLon, hours: Int = 12): String {
        fun r(d: Double) = SurveyRecords.fmt(Math.round(d * 100) / 100.0, 2)
        return "https://api.open-meteo.com/v1/forecast?latitude=${r(at.lat)}&longitude=${r(at.lon)}" +
            "&hourly=wind_speed_10m,wind_speed_80m,wind_speed_120m,wind_gusts_10m,precipitation_probability,precipitation,weather_code,temperature_2m,visibility,is_day" +
            "&wind_speed_unit=ms&timeformat=unixtime&timezone=GMT&forecast_hours=$hours"
    }

    /** Reads Open-Meteo's hourly answer. Missing values stay null; throws when the answer isn't a forecast. */
    @Suppress("UNCHECKED_CAST")
    fun parse(json: String): List<ForecastHour> {
        val root = MiniJson.parse(json) as? Map<String, Any?> ?: throw IllegalArgumentException("Not a forecast")
        (root["reason"] as? String)?.let { throw IllegalArgumentException(it) }
        val h = root["hourly"] as? Map<String, Any?> ?: throw IllegalArgumentException("No hourly forecast")
        val times = (h["time"] as? List<Any?>)?.map { (it as Number).toLong() } ?: throw IllegalArgumentException("No forecast times")
        fun d(key: String, i: Int) = ((h[key] as? List<Any?>)?.getOrNull(i) as? Number)?.toDouble()
        return times.mapIndexed { i, t ->
            ForecastHour(
                epochSec = t, wind10Ms = d("wind_speed_10m", i), wind80Ms = d("wind_speed_80m", i), wind120Ms = d("wind_speed_120m", i),
                gust10Ms = d("wind_gusts_10m", i), precipProbPct = d("precipitation_probability", i)?.roundToInt(), precipMm = d("precipitation", i),
                weatherCode = d("weather_code", i)?.roundToInt(), tempC = d("temperature_2m", i), visibilityM = d("visibility", i),
                isDay = d("is_day", i)?.let { it >= 0.5 },
            )
        }
    }
}
