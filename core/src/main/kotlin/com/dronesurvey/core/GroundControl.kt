package com.dronesurvey.core

import java.util.Locale
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * A position averaged from many GPS fixes taken while standing still (FieldSurveyCamera's PointAverage, for the phone's GPS
 * here). [spreadM] is how far the used fixes scatter round the mean; [estimateM] is the stated one-sigma error of the mean.
 * GPS errors stay alike for tens of seconds, so fixes aren't counted as independent: one per [PointAverager.DECORRELATION_S]
 * seconds, never better than [PointAverager.FLOOR_M], nor than the phone's own accuracy over that count.
 */
data class AveragedPoint(
    val position: LatLon, val used: Int, val rejected: Int, val durationS: Double,
    val spreadM: Double, val estimateM: Double, val singleFixM: Double?,
)

class PointAverager(private val maxAccuracyM: Double = 30.0) {
    private data class Fix(val lat: Double, val lon: Double, val accuracyM: Double, val timeMs: Long)
    private val fixes = ArrayList<Fix>()
    private var skipped = 0
    private var sinceMs = Long.MIN_VALUE

    val count: Int get() = fixes.size

    /** Adds a fix; false when it repeats the last one or is too poor ([maxAccuracyM]) to use. */
    fun add(p: LatLon, accuracyM: Double?, timeMs: Long): Boolean {
        if (fixes.lastOrNull()?.timeMs == timeMs || timeMs < sinceMs) return false
        if (accuracyM == null || !accuracyM.isFinite() || accuracyM <= 0 || accuracyM > maxAccuracyM || !p.valid) { skipped++; return false }
        fixes += Fix(p.lat, p.lon, accuracyM, timeMs)
        return true
    }

    /** Starts over; fixes older than [sinceMs] (the last one from before Start, which may be minutes old) are not used. */
    fun clear(sinceMs: Long = Long.MIN_VALUE) { fixes.clear(); skipped = 0; this.sinceMs = sinceMs }

    fun result(): AveragedPoint? {
        if (fixes.size < 2) return null
        var used = fixes.toList()
        var mean = weightedMean(used)
        // drop fixes far from the rest (a jump off a wall), then average again
        val d = used.map { dist(it, mean) }
        val cut = maxOf(5.0, 3.0 * d.sorted()[d.size / 2])
        val kept = used.filterIndexed { i, _ -> d[i] <= cut }
        if (kept.size >= 2 && kept.size < used.size) { used = kept; mean = weightedMean(used) }
        val spread = sqrt(used.sumOf { val x = dist(it, mean); x * x } / used.size)
        val duration = (used.maxOf { it.timeMs } - used.minOf { it.timeMs }) / 1000.0
        val independent = maxOf(1.0, minOf(used.size.toDouble(), duration / DECORRELATION_S))
        val accs = used.map { it.accuracyM }.sorted()
        val single = accs.getOrNull(accs.size / 2)
        // the scatter alone can look tiny when the receiver holds one solution; the phone's own accuracy over the independent count is the other floor
        val estimate = maxOf(FLOOR_M, spread / sqrt(independent), (single ?: 0.0) / sqrt(independent))
        return AveragedPoint(LatLon(mean.first, mean.second), used.size, fixes.size - used.size + skipped, duration, spread, estimate, single)
    }

    private fun weightedMean(list: List<Fix>): Pair<Double, Double> {
        var w = 0.0; var la = 0.0; var lo = 0.0
        val lon0 = list.first().lon
        for (f in list) {
            val wi = 1.0 / (f.accuracyM * f.accuracyM)
            w += wi; la += wi * f.lat; lo += wi * Geo.norm180(f.lon - lon0)
        }
        return la / w to Geo.norm180(lon0 + lo / w)
    }

    private fun dist(f: Fix, m: Pair<Double, Double>): Double {
        val dy = (f.lat - m.first) * M_PER_DEG
        val dx = Geo.norm180(f.lon - m.second) * M_PER_DEG * cos(Math.toRadians(m.first))
        return sqrt(dx * dx + dy * dy)
    }

    companion object {
        const val DECORRELATION_S = 30.0
        const val FLOOR_M = 0.5
        private const val M_PER_DEG = 111_320.0
    }
}

/**
 * A ground control point placed by standing on it with the phone ([AveragedPoint]). [id] is the printed marker's number
 * (tools/gcp's ArUco markers); [groundMslM] the USGS ground height there, when known.
 */
data class ControlPoint(
    val id: Int, val name: String, val position: LatLon, val estimateM: Double, val used: Int, val durationS: Double,
    val groundMslM: Double?, val epochMs: Long,
)

object GroundControl {
    /** The next marker number: one above the highest so far, from 0. */
    fun nextId(points: List<ControlPoint>): Int = (points.maxOfOrNull { it.id } ?: -1) + 1

    /** A name with no spaces (the points file splits on them). */
    fun cleanName(s: String, id: Int): String = s.trim().replace(Regex("\\s+"), "_").filter { it.isLetterOrDigit() || it in "_-." }.take(32).ifEmpty { "gcp$id" }

    /**
     * The points as tools/gcp's points.txt ("EPSG:4326", then "id lon lat z name" per line), for find_markers.py and the
     * planner's control file. A point with no ground height gets z 0 and a comment that says so; a mapping program must be
     * told those heights are missing.
     */
    /**
     * points.txt for tools/gcp and the planner. A marker with no known ground height is left out (with a comment line): a
     * made-up z of 0 would be read as a real height and pull the model's heights down.
     */
    fun pointsTxt(points: List<ControlPoint>): String = buildString {
        append("EPSG:4326\n")
        append("# from DroneSurvey Full survey mode: phone GPS averaged on each marker; heights are USGS ground heights (m above sea level)\n")
        for (p in points.sortedBy { it.id }) {
            val z = p.groundMslM
            if (z == null) { append("# ${cleanName(p.name, p.id)} (${p.id}) left out: no ground height was known for it\n"); continue }
            append(String.format(Locale.US, "%d %.8f %.8f %.3f %s  # within %.1f m (1 sigma), %d fixes over %.0f s\n",
                p.id, p.position.lon, p.position.lat, z, cleanName(p.name, p.id), p.estimateM, p.used, p.durationS))
        }
    }

    /** How many markers [pointsTxt] leaves out for want of a ground height. */
    fun leftOut(points: List<ControlPoint>): Int = points.count { it.groundMslM == null }

    fun toJson(p: ControlPoint): String = "{" + listOf(
        "\"id\":${p.id}", "\"name\":" + SurveyRecords.jsonString(p.name), "\"lat\":" + SurveyRecords.fmt(p.position.lat, 8),
        "\"lon\":" + SurveyRecords.fmt(p.position.lon, 8), "\"estimate_m\":" + SurveyRecords.fmt(p.estimateM, 2), "\"used\":${p.used}",
        "\"duration_s\":" + SurveyRecords.fmt(p.durationS, 1), "\"ground_msl_m\":" + (p.groundMslM?.let { SurveyRecords.fmt(it, 2) } ?: "null"),
        "\"epoch_ms\":${p.epochMs}").joinToString(",") + "}"

    fun fromJson(line: String): ControlPoint? = runCatching {
        @Suppress("UNCHECKED_CAST") val m = MiniJson.parse(line) as Map<String, Any?>
        fun d(k: String) = (m[k] as? Number)?.toDouble()
        ControlPoint((m["id"] as Number).toInt(), m["name"] as? String ?: "", LatLon(d("lat")!!, d("lon")!!), d("estimate_m") ?: 0.0,
            (m["used"] as? Number)?.toInt() ?: 0, d("duration_s") ?: 0.0, d("ground_msl_m"), (m["epoch_ms"] as? Number)?.toLong() ?: 0)
    }.getOrNull()
}
