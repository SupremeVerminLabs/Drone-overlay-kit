package com.dronesurvey.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** A box drawn on a picture, as 0..1 of its width and height from the top-left. */
data class PicBox(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val centerX: Double get() = (left + right) / 2
    val centerY: Double get() = (top + bottom) / 2
    /** Big enough to mean something (a stray touch draws a dot). */
    val usable: Boolean get() = right - left >= MIN && bottom - top >= MIN

    companion object {
        const val MIN = 0.02
        /** Two corners in any order, kept inside the picture. */
        fun of(x0: Double, y0: Double, x1: Double, y1: Double): PicBox {
            fun c(v: Double) = v.coerceIn(0.0, 1.0)
            return PicBox(c(minOf(x0, x1)), c(minOf(y0, y1)), c(maxOf(x0, x1)), c(maxOf(y0, y1)))
        }
    }
}

/**
 * One problem marked during an inspection: a box on a still from the drone's video and a short note. [spot] is where the
 * box's middle meets the ground (tap to locate, [TapLocate]); null when it couldn't be placed, then [drone] is all there is.
 * The still itself is kept by the app beside the notes, named by [id].
 */
data class InspectionNote(
    val id: String,
    val epochMs: Long,
    val note: String,
    val box: PicBox,
    val spot: LatLon?,
    val likelyErrorM: Double?,
    /** The spot assumes level ground (no ground heights there). */
    val levelGround: Boolean,
    val drone: LatLon?,
    /** Above the take-off point, as the drone reports it. */
    val heightM: Double?,
    val headingDeg: Double?,
    val tiltDeg: Double?,
    /** The newest survey-log photo taken just before marking: the full-size picture on the drone's card. */
    val droneFile: String?,
    val demo: Boolean,
) {
    /** Where the report and the map put it. */
    val where: LatLon? get() = spot ?: drone
}

object Inspections {
    const val NOTE_MAX = 200
    /** A survey photo this long before marking (or 3 s after, while the drone saves it) is taken to show the same thing. */
    const val PHOTO_BEFORE_MS = 20_000L
    const val PHOTO_AFTER_MS = 3_000L

    fun toJson(n: InspectionNote): String = SurveyClips.Json().apply {
        str("id", n.id); num("t", n.epochMs); str("note", n.note)
        raw("box", listOf(n.box.left, n.box.top, n.box.right, n.box.bottom).joinToString(",", "[", "]") { SurveyRecords.fmt(it, 4) })
        dec("lat", n.spot?.lat, 7); dec("lon", n.spot?.lon, 7); dec("errM", n.likelyErrorM, 1); bool("level", n.levelGround)
        dec("droneLat", n.drone?.lat, 7); dec("droneLon", n.drone?.lon, 7); dec("heightM", n.heightM, 1)
        dec("heading", n.headingDeg, 1); dec("tilt", n.tiltDeg, 1); str("droneFile", n.droneFile); bool("demo", n.demo)
    }.done()

    /** Null when the line is damaged. */
    fun fromJson(line: String): InspectionNote? = runCatching {
        val o = MiniJson.parse(line) as Map<*, *>
        fun d(k: String) = (o[k] as? Number)?.toDouble()
        fun ll(a: String, b: String): LatLon? { val la = d(a); val lo = d(b); return if (la != null && lo != null) LatLon(la, lo) else null }
        val b = (o["box"] as List<*>).map { (it as Number).toDouble() }
        InspectionNote(o["id"] as String, (o["t"] as Number).toLong(), (o["note"] as? String ?: "").take(NOTE_MAX), PicBox.of(b[0], b[1], b[2], b[3]),
            ll("lat", "lon"), d("errM"), o["level"] == true, ll("droneLat", "droneLon"), d("heightM"), d("heading"), d("tilt"),
            o["droneFile"] as? String, o["demo"] == true)
    }.getOrNull()

    /** The drone's file of the newest survey photo taken just before [atMs] (the full-size picture of what was marked), or null. */
    fun droneFileNear(records: List<SurveyRecord>, atMs: Long): String? = records
        .filter { it.kind == CaptureKind.PHOTO && it.droneFiles.isNotEmpty() && it.epochMs in (atMs - PHOTO_BEFORE_MS)..(atMs + PHOTO_AFTER_MS) }
        .maxByOrNull { it.epochMs }
        ?.let { r -> r.droneFiles.firstOrNull { it.endsWith(".JPG", true) || it.endsWith(".JPEG", true) } ?: r.droneFiles.first() }

    /** "Problem 3: cracked tile" for My spots. */
    fun spotLabel(number: Int, n: InspectionNote): String =
        "Problem $number: " + n.note.ifBlank { "no note" }.take(60) + if (n.demo) " (demo)" else ""

    // ---------------------------------------------------------------- report

    /**
     * A one-file HTML report: a map of every marked problem, then each one's still with its box, its note, where it is and the
     * drone's file. Stills are inside the file (base64), so it opens anywhere and prints to PDF from any browser. [photo]
     * gives a note's JPEG still, or null when it is missing.
     */
    fun reportHtml(
        title: String, notes: List<InspectionNote>, photo: (InspectionNote) -> ByteArray?, madeMs: Long,
        zone: ZoneId = ZoneId.systemDefault(), appVersion: String? = null,
    ): String {
        val list = notes.sortedBy { it.epochMs }
        val time = DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a z", Locale.US).withZone(zone)
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        sb.append("<title>").append(h(title)).append("</title><style>").append(CSS).append("</style></head><body>")
        sb.append("<header><h1>").append(h(title)).append("</h1><p class=\"sub\">")
        sb.append(list.size).append(if (list.size == 1) " problem" else " problems").append(" · made ").append(h(time.format(Instant.ofEpochMilli(madeMs))))
        if (list.isNotEmpty()) {
            val first = list.first().epochMs; val last = list.last().epochMs
            sb.append(" · marked ").append(h(time.format(Instant.ofEpochMilli(first))))
            if (last - first > 60_000) sb.append(" to ").append(h(DateTimeFormatter.ofPattern("h:mm a", Locale.US).withZone(zone).format(Instant.ofEpochMilli(last))))
        }
        sb.append("</p>")
        if (list.any { it.demo }) sb.append("<p class=\"demo\">Demo: made in the app's demo mode, with pretend pictures and places.</p>")
        sb.append("</header>")

        if (list.isEmpty()) sb.append("<p>No problems marked.</p>")
        mapSvg(list)?.let { sb.append("<section class=\"map\"><h2>Map</h2>").append(it).append("<p class=\"small\">Numbers are the problems below. ")
            .append("A grey dot is where the drone was when it was marked. No background map is drawn, so the file works with no signal; each problem has a link to an online map.</p></section>") }

        list.forEachIndexed { i, n ->
            val num = i + 1
            sb.append("<section class=\"item\"><h2><span class=\"num\">").append(num).append("</span>").append(h(n.note.ifBlank { "No note" })).append("</h2>")
            val jpeg = photo(n)
            if (jpeg != null) {
                sb.append("<div class=\"pic\"><img alt=\"Problem ").append(num).append("\" src=\"data:image/jpeg;base64,").append(Base64.getEncoder().encodeToString(jpeg)).append("\">")
                sb.append("<div class=\"box\" style=\"left:").append(pct(n.box.left)).append(";top:").append(pct(n.box.top))
                    .append(";width:").append(pct(n.box.right - n.box.left)).append(";height:").append(pct(n.box.bottom - n.box.top)).append("\"><span>").append(num).append("</span></div></div>")
            } else sb.append("<p class=\"small\">The still for this problem is missing from the phone.</p>")
            sb.append("<table>")
            row(sb, "Marked", time.format(Instant.ofEpochMilli(n.epochMs)))
            val spot = n.spot
            if (spot != null) {
                row(sb, "Where", coords(spot) + (n.likelyErrorM?.let { ", likely within " + Units.distance(it) } ?: "") + if (n.levelGround) " (assumes level ground)" else "")
            } else row(sb, "Where", "Couldn't be placed on the ground" + (n.drone?.let { "; the drone was at " + coords(it) } ?: ""))
            val drone = listOfNotNull(n.heightM?.let { Units.ft(it) + " above take-off" }, n.headingDeg?.let { "facing " + compass(it) },
                n.tiltDeg?.let { String.format(Locale.US, "camera %.0f°", it) })
            if (drone.isNotEmpty()) row(sb, "Drone", drone.joinToString(", "))
            n.droneFile?.let { row(sb, "Full photo", "$it on the drone's card") }
            n.where?.let { w ->
                sb.append("<tr><th>Map</th><td><a href=\"").append(h(osm(w))).append("\">Open in OpenStreetMap</a></td></tr>")
            }
            sb.append("</table></section>")
        }
        sb.append("<footer>Made with DroneSurvey").append(appVersion?.let { " " + h(it) } ?: "").append(". Places come from the drone's GPS, compass, ")
            .append("height and camera tilt, so they are approximate: check them on site before acting on them.</footer></body></html>\n")
        return sb.toString()
    }

    /** An SVG sketch of the problems in metres round their middle, with a scale bar and north up; null when none has a place. */
    fun mapSvg(notes: List<InspectionNote>): String? {
        val placed = notes.withIndex().filter { it.value.where != null }
        if (placed.isEmpty()) return null
        val all = placed.flatMap { listOfNotNull(it.value.where, it.value.drone) }
        val lat0 = all.sumOf { it.lat } / all.size; val lon0 = all.sumOf { it.lon } / all.size
        val kx = 111_320.0 * cos(Math.toRadians(lat0)); val ky = 110_540.0
        fun xy(p: LatLon) = (p.lon - lon0) * kx to (p.lat - lat0) * ky
        val pts = all.map(::xy)
        val w = 640.0; val hgt = 360.0; val pad = 40.0
        val spanX = max(pts.maxOf { it.first } - pts.minOf { it.first }, 30.0)
        val spanY = max(pts.maxOf { it.second } - pts.minOf { it.second }, 30.0)
        val scale = minOf((w - 2 * pad) / spanX, (hgt - 2 * pad) / spanY)
        val cx = (pts.maxOf { it.first } + pts.minOf { it.first }) / 2; val cy = (pts.maxOf { it.second } + pts.minOf { it.second }) / 2
        fun sx(p: LatLon) = w / 2 + (xy(p).first - cx) * scale
        fun sy(p: LatLon) = hgt / 2 - (xy(p).second - cy) * scale
        val sb = StringBuilder("<svg viewBox=\"0 0 640 360\" xmlns=\"http://www.w3.org/2000/svg\" role=\"img\" aria-label=\"Map of the problems\">")
        sb.append("<rect width=\"640\" height=\"360\" fill=\"#f3f1ea\"/>")
        for ((i, n) in placed) {
            val wh = n.where!!
            val d = n.drone
            if (d != null && n.spot != null) {
                sb.append(String.format(Locale.US, "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"#9a978d\" stroke-dasharray=\"4 3\"/>", sx(d), sy(d), sx(wh), sy(wh)))
                sb.append(String.format(Locale.US, "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"4\" fill=\"#9a978d\"/>", sx(d), sy(d)))
            }
            sb.append(String.format(Locale.US, "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"11\" fill=\"#d62f2f\" stroke=\"#fff\" stroke-width=\"2\"/>", sx(wh), sy(wh)))
            sb.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%.1f\" font-size=\"12\" font-weight=\"bold\" fill=\"#fff\" text-anchor=\"middle\">%d</text>", sx(wh), sy(wh) + 4, i + 1))
        }
        // scale bar: a round number of feet (or miles) near a quarter of the width, as the rest of the app shows distances
        val quarterFt = w / 4 / scale * FT
        val (barM, barLabel) = if (quarterFt < 5280) niceLength(quarterFt).let { it / FT to String.format(Locale.US, "%.0f ft", it) }
            else niceLength(quarterFt / 5280).let { it * 5280 / FT to String.format(Locale.US, "%s mi", it.toBigDecimal().stripTrailingZeros().toPlainString()) }
        val barPx = barM * scale
        sb.append(String.format(Locale.US, "<line x1=\"16\" y1=\"340\" x2=\"%.1f\" y2=\"340\" stroke=\"#333\" stroke-width=\"3\"/>", 16 + barPx))
        sb.append(String.format(Locale.US, "<text x=\"16\" y=\"332\" font-size=\"12\" fill=\"#333\">%s</text>", h(barLabel)))
        sb.append("<text x=\"616\" y=\"30\" font-size=\"14\" font-weight=\"bold\" fill=\"#333\" text-anchor=\"middle\">N</text>")
        sb.append("<path d=\"M616 36 l-6 14 h12 z\" fill=\"#333\"/></svg>")
        return sb.toString()
    }

    private const val FT = 3.28084

    /** 1, 2 or 5 times a power of ten, at most [m]. */
    internal fun niceLength(m: Double): Double {
        val p = 10.0.pow(floor(log10(m)))
        return listOf(5.0, 2.0, 1.0).first { it * p <= m } * p
    }

    fun coords(p: LatLon) = String.format(Locale.US, "%.6f, %.6f", p.lat, p.lon)
    private fun osm(p: LatLon) = String.format(Locale.US, "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=19/%.6f/%.6f", p.lat, p.lon, p.lat, p.lon)
    private fun pct(v: Double) = String.format(Locale.US, "%.2f%%", v * 100)
    private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    private fun compass(deg: Double) = COMPASS[((Geo.norm360(deg) + 22.5) / 45).toInt() % 8]
    private fun row(sb: StringBuilder, k: String, v: String) { sb.append("<tr><th>").append(h(k)).append("</th><td>").append(h(v)).append("</td></tr>") }
    private fun h(s: String) = SurveyRecords.xml(s)

    private val CSS = """
        body{font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;color:#1c1c1c;max-width:880px;margin:0 auto;padding:16px;line-height:1.4}
        h1{font-size:24px;margin:0 0 4px}h2{font-size:18px;margin:0 0 8px;display:flex;align-items:center;gap:8px}
        .sub,.small,footer{color:#555;font-size:13px}.demo{background:#fff4c2;padding:6px 10px;border-radius:6px;font-size:14px}
        section{margin:20px 0;page-break-inside:avoid;break-inside:avoid}.map svg{width:100%;height:auto;border:1px solid #ccc;border-radius:6px}
        .num{display:inline-block;min-width:26px;height:26px;border-radius:13px;background:#d62f2f;color:#fff;text-align:center;line-height:26px;font-size:14px}
        .pic{position:relative;display:inline-block;max-width:100%}.pic img{display:block;max-width:100%;border-radius:6px}
        .box{position:absolute;border:3px solid #ff3b30;box-shadow:0 0 0 1px #fff;box-sizing:border-box}
        .box span{position:absolute;top:-3px;left:-3px;background:#ff3b30;color:#fff;font-size:12px;font-weight:bold;padding:0 5px}
        table{border-collapse:collapse;margin-top:8px;font-size:14px}th{text-align:left;color:#555;font-weight:600;padding:2px 14px 2px 0;vertical-align:top}td{padding:2px 0}
        footer{margin-top:28px;border-top:1px solid #ddd;padding-top:8px}
        @media print{body{padding:0}a{color:#1c1c1c}}
    """.trimIndent().replace("\n", "")

}
