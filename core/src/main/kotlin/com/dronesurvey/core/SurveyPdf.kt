package com.dronesurvey.core

import java.io.OutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

enum class Paper(val label: String, val widthPt: Double, val heightPt: Double) { LETTER("Letter", 612.0, 792.0), A4("A4", 595.0, 842.0) }

/**
 * What goes in a survey PDF. [photos] oldest first; [place] writes a place the way the pilot chose; [preview] gives a photo's
 * saved preview JPEG (the field check's), when there is one. Photos themselves stay on the drone's card.
 */
class PdfInput(
    val photos: List<SurveyRecord>, val job: SurveyJob?, val sites: List<SurveySite>, val title: String,
    val place: (LatLon) -> String, val preview: (SurveyRecord) -> ByteArray? = { null }, val madeMs: Long, val appVersion: String? = null,
)

/**
 * The survey PDF (FieldSurveyCamera's Survey PDF, for drone photos): a cover with the job and a plan of where each photo
 * was taken, an index table, two photo sheets to a page (the saved preview where there is one, the reading beside it) and a
 * page per site with its mine form. Written with [PdfWriter], streamed page by page. Heights and places are the drone's
 * readings at the capture, the same as the survey log.
 */
object SurveyPdf {
    private const val M = 42.0            // page margin
    private const val INK = 0x1A1A1A; private const val GREY = 0x666666; private const val LINE = 0xBBBBBB; private const val ACCENT = 0x0A7A6A
    private val UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US).withZone(ZoneOffset.UTC)
    private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US).withZone(ZoneOffset.UTC)
    private const val INDEX_ROWS = 26

    /** The label a photo goes by in the report: its photo number, else its place in the list. */
    fun label(r: SurveyRecord, index: Int): String = r.photoNumber?.let { SurveyMode.label(it) } ?: String.format(Locale.US, "#%d", index + 1)

    /** Writes the report and returns how many pages it has. [cancelled] is checked between pages. */
    fun write(out: OutputStream, input: PdfInput, paper: Paper = Paper.LETTER, cancelled: () -> Boolean = { false }): Int {
        val w = PdfWriter(out)
        cover(w, input, paper)
        val rows = input.photos.chunked(INDEX_ROWS)
        rows.forEachIndexed { i, chunk -> if (!cancelled()) index(w, input, paper, chunk, i * INDEX_ROWS, i + 1, rows.size) }
        input.photos.withIndex().chunked(2).forEach { pair -> if (!cancelled()) sheets(w, input, paper, pair) }
        for (s in input.sites) if (!cancelled() && (Sites.photos(s, input.photos).isNotEmpty() || s.mine != null)) site(w, input, paper, s)
        w.finish(title = input.title, author = input.job?.surveyor?.ifBlank { null }, creator = "DroneSurvey " + (input.appVersion ?: ""))
        return w.pageCount
    }

    private fun footer(pg: PdfPage, input: PdfInput, paper: Paper, n: Int) {
        pg.fill(GREY)
        pg.text(M, paper.heightPt - 24, PdfText.fit(input.title + " · made " + UTC.format(Instant.ofEpochMilli(input.madeMs)) + " UTC", 7.5, paper.widthPt - 2 * M - 40), 7.5)
        pg.textRight(paper.widthPt - M, paper.heightPt - 24, "Page $n", 7.5)
    }

    private fun cover(w: PdfWriter, input: PdfInput, paper: Paper) {
        val pg = w.beginPage(paper.widthPt, paper.heightPt)
        var y = M + 20
        pg.fill(INK); pg.text(M, y, PdfText.fit(input.title, 20.0, paper.widthPt - 2 * M, true), 20.0, true); y += 22
        pg.fill(GREY)
        val photos = input.photos
        val when_ = if (photos.isEmpty()) "No photos" else {
            val a = DAY.format(Instant.ofEpochMilli(photos.first().epochMs)); val b = DAY.format(Instant.ofEpochMilli(photos.last().epochMs))
            "${photos.size} photo${if (photos.size == 1) "" else "s"}, " + if (a == b) a else "$a to $b"
        }
        pg.text(M, y, PdfText.fit(when_ + " (UTC) · drones: " + photos.map { it.droneModel }.distinct().joinToString(", ").ifEmpty { "-" }, 10.0, paper.widthPt - 2 * M), 10.0); y += 18
        input.job?.let { j ->
            for ((k, v) in listOf("Project" to j.project, "Job number" to j.jobNumber, "Surveyor" to j.surveyor, "Organisation" to j.organisation)) {
                if (v.isBlank()) continue
                pg.fill(GREY); pg.text(M, y, k, 10.0); pg.fill(INK); pg.text(M + 90, y, PdfText.fit(v, 10.0, paper.widthPt - 2 * M - 90), 10.0, true); y += 14
            }
        }
        if (photos.any { it.demo }) { pg.fill(0xB04000); pg.text(M, y, "Includes demo photos: pretend readings, not a real flight.", 10.0, true); y += 14 }
        y += 8
        val planH = min(paper.heightPt * 0.5, paper.heightPt - y - 120)
        plan(pg, input, M, y, paper.widthPt - 2 * M, planH)
        y += planH + 24
        if (input.sites.isNotEmpty()) {
            pg.fill(INK); pg.text(M, y, "Sites", 11.0, true); y += 14
            for (s in input.sites.take(6)) { pg.fill(INK); pg.text(M, y, PdfText.fit(s.name + " · " + Sites.summary(s, photos), 9.5, paper.widthPt - 2 * M), 9.5); y += 12 }
        }
        // sign-off lines, as FieldSurveyCamera's sheets have them
        val sy = paper.heightPt - 70
        pg.stroke(LINE); pg.lineWidth(0.7)
        pg.line(M, sy, M + 220, sy); pg.line(paper.widthPt - M - 160, sy, paper.widthPt - M, sy)
        pg.fill(GREY); pg.text(M, sy + 11, "Checked by", 8.0); pg.text(paper.widthPt - M - 160, sy + 11, "Date", 8.0)
        footer(pg, input, paper, w.pageCount + 1)
        pg.end()
    }

    /** A plan of the photo spots: footprints, ground centres with their labels, north and a scale bar. */
    private fun plan(pg: PdfPage, input: PdfInput, x: Double, y: Double, wid: Double, hgt: Double) {
        pg.stroke(LINE); pg.lineWidth(0.8); pg.rect(x, y, wid, hgt)
        val photos = input.photos
        val pts = photos.flatMap { listOfNotNull(it.position, it.groundCenter) + it.footprint }
        if (pts.isEmpty()) { pg.fill(GREY); pg.textCenter(x + wid / 2, y + hgt / 2, "No photo has a position.", 10.0); return }
        val o = LatLon(pts.sumOf { it.lat } / pts.size, pts.sumOf { it.lon } / pts.size)
        val en = pts.map { Geo.toEastNorth(o, it) }
        val minE = en.minOf { it.first }; val maxE = en.maxOf { it.first }; val minN = en.minOf { it.second }; val maxN = en.maxOf { it.second }
        val span = max(max(maxE - minE, maxN - minN), 20.0)
        val pad = 22.0
        val k = min((wid - 2 * pad) / max(maxE - minE, span * 0.2), (hgt - 2 * pad) / max(maxN - minN, span * 0.2))
        val cx = x + wid / 2 - (minE + maxE) / 2 * k; val cy = y + hgt / 2 + (minN + maxN) / 2 * k
        fun at(p: LatLon): Pair<Double, Double> { val (e, n) = Geo.toEastNorth(o, p); return cx + e * k to cy - n * k }
        pg.save(); pg.clip(x, y, wid, hgt)
        pg.stroke(0x7FB8E0); pg.lineWidth(0.5)
        for (r in photos) if (r.footprint.size >= 3) pg.polyline(r.footprint.map(::at), close = true)
        for ((i, r) in photos.withIndex()) {
            val c = (r.groundCenter ?: r.position) ?: continue
            val (px, py) = at(c)
            r.position?.let { d -> val (dx, dy) = at(d); pg.stroke(LINE); pg.line(dx, dy, px, py) }
            pg.fill(ACCENT); pg.circle(px, py, 2.6, fill = true, stroke = false)
            if (photos.size <= 60) { pg.fill(INK); pg.text(px + 4, py - 3, label(r, i), 6.5) }
        }
        pg.restore()
        // north arrow and a scale bar of a round length
        pg.stroke(INK); pg.lineWidth(1.0); pg.line(x + wid - 18, y + 30, x + wid - 18, y + 12); pg.line(x + wid - 22, y + 17, x + wid - 18, y + 12); pg.line(x + wid - 14, y + 17, x + wid - 18, y + 12)
        pg.fill(INK); pg.textCenter(x + wid - 18, y + 40, "N", 8.0, true)
        val want = wid / 5 / k
        val bar = listOf(5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0).lastOrNull { it <= want } ?: 5.0
        pg.line(x + 12, y + hgt - 12, x + 12 + bar * k, y + hgt - 12)
        pg.text(x + 12, y + hgt - 16, Units.distance(bar), 7.5)
    }

    private fun index(w: PdfWriter, input: PdfInput, paper: Paper, chunk: List<SurveyRecord>, first: Int, n: Int, of: Int) {
        val pg = w.beginPage(paper.widthPt, paper.heightPt)
        var y = M + 14
        pg.fill(INK); pg.text(M, y, "Photo index" + if (of > 1) " ($n of $of)" else "", 13.0, true); y += 18
        val cols = listOf("No." to 44.0, "Time (UTC)" to 96.0, "Drone file" to 80.0, "Place" to 150.0, "Height" to 52.0, "Heading / tilt" to 64.0, "Tags" to 0.0)
        val tagW = paper.widthPt - 2 * M - cols.sumOf { it.second }
        fun row(cells: List<String>, bold: Boolean) {
            var x = M
            for ((i, c) in cells.withIndex()) {
                val cw = cols[i].second.takeIf { it > 0 } ?: tagW
                pg.text(x, y, PdfText.fit(c, 8.0, cw - 4, bold), 8.0, bold); x += cw
            }
            y += 4; pg.stroke(LINE); pg.lineWidth(0.4); pg.line(M, y, paper.widthPt - M, y); y += 10
        }
        pg.fill(GREY); row(cols.map { it.first }, true)
        pg.fill(INK)
        for ((i, r) in chunk.withIndex()) row(listOf(
            label(r, first + i), UTC.format(Instant.ofEpochMilli(r.epochMs)), r.droneFiles.firstOrNull()?.let { SurveyRecords.baseName(it) } ?: "-",
            r.position?.let(input.place) ?: "No position", height(r),
            listOf(r.cameraHeadingDeg?.let { String.format(Locale.US, "%03.0f°", it) } ?: "?", r.gimbalPitchDeg?.let { String.format(Locale.US, "%.0f°", it) } ?: "?").joinToString(" / "),
            r.tags.joinToString(" ") { "#$it" }), false)
        footer(pg, input, paper, w.pageCount + 1)
        pg.end()
    }

    private fun height(r: SurveyRecord) = r.heightAboveGroundM?.let { Units.ft(it) + " AGL" } ?: r.heightAboveTakeoffM?.let { Units.ft(it) + " up" } ?: "-"

    private fun sheets(w: PdfWriter, input: PdfInput, paper: Paper, pair: List<IndexedValue<SurveyRecord>>) {
        val pg = w.beginPage(paper.widthPt, paper.heightPt)
        val half = (paper.heightPt - 2 * M - 30) / 2
        for ((slot, iv) in pair.withIndex()) {
            val r = iv.value
            val top = M + slot * (half + 20)
            pg.stroke(LINE); pg.lineWidth(0.8); pg.rect(M, top, paper.widthPt - 2 * M, half)
            val picW = (paper.widthPt - 2 * M) * 0.48
            val jpeg = runCatching { input.preview(r) }.getOrNull()
            // a preview the PDF can't carry (not a plain JPEG) gets the placeholder instead
            val img = jpeg?.let { runCatching { w.addJpeg(it) }.getOrNull() }?.takeIf { it.widthPx > 0 }
            if (img != null) {
                val pw = picW - 10
                pg.image(img, M + 10, top + 10, pw, min(half - 20, pw * img.heightPx / img.widthPx))
            } else {
                pg.fill(0xF2F2F2); pg.rect(M + 10, top + 10, picW - 10, (picW - 10) * 9 / 16, fill = true, stroke = false)
                pg.fill(GREY); pg.textCenter(M + 5 + picW / 2, top + 10 + (picW - 10) * 9 / 32, "Photo on the drone's card", 9.0)
                pg.textCenter(M + 5 + picW / 2, top + 22 + (picW - 10) * 9 / 32, "(no preview read yet)", 8.0)
            }
            var y = top + 22
            val x = M + picW + 12; val tw = paper.widthPt - M - 10 - x
            pg.fill(INK); pg.text(x, y, PdfText.fit(label(r, iv.index) + " · " + (r.droneFiles.firstOrNull()?.let { SurveyRecords.baseName(it) } ?: "no file name"), 12.0, tw, true), 12.0, true); y += 16
            val site = input.sites.firstOrNull { r.id in it.recordIds }
            val lines = listOfNotNull(
                "Taken " + UTC.format(Instant.ofEpochMilli(r.epochMs)) + " UTC" + if (r.demo) " (demo)" else "",
                "Drone at " + (r.position?.let(input.place) ?: "no position"),
                "Looking at " + (r.groundCenter?.let(input.place)?.let { p -> p + (r.groundCenterDistanceM?.let { " (" + Units.distance(it) + " away)" } ?: "") } ?: "no ground point"),
                "Height " + listOfNotNull(r.heightAboveGroundM?.let { Units.ft(it) + " above ground" }, r.heightAboveTakeoffM?.let { Units.ft(it) + " above take-off" }).joinToString(", ").ifEmpty { "unknown" },
                "Camera heading " + (r.cameraHeadingDeg?.let { String.format(Locale.US, "%03.0f°", it) } ?: "unknown") + ", tilt " +
                    (r.gimbalPitchDeg?.let { String.format(Locale.US, "%.0f°", it) } ?: "unknown") + if (r.gimbalPitchSource == "commanded") " (last asked for)" else "",
                listOfNotNull(r.hfovDeg?.let { String.format(Locale.US, "Field of view %.0f° x %.0f°", it, r.vfovDeg ?: 0.0) }, r.zoomFactor?.takeIf { it > 1.0 }?.let { String.format(Locale.US, "zoom %.1fx", it) })
                    .joinToString(", ").ifEmpty { null },
                "GPS level " + (r.gpsLevel?.toString() ?: "unknown") + (r.satellites?.let { ", $it satellites" } ?: ""),
                r.tags.takeIf { it.isNotEmpty() }?.let { "Tags " + it.joinToString(" ") { t -> "#$t" } },
                site?.let { "Site: " + it.name },
                r.flags.filter { it != SurveyRecords.FLAG_DEMO }.takeIf { it.isNotEmpty() }?.let { "Flags: " + it.joinToString(", ") { f -> f.replace('_', ' ') } },
            )
            for (l in lines) for (wl in PdfText.wrap(l, 9.0, tw, maxLines = 2)) {
                if (y > top + half - 10) break
                pg.fill(if (l.startsWith("Flags")) 0xB04000 else INK); pg.text(x, y, wl, 9.0); y += 12
            }
        }
        footer(pg, input, paper, w.pageCount + 1)
        pg.end()
    }

    private fun site(w: PdfWriter, input: PdfInput, paper: Paper, s: SurveySite) {
        val pg = w.beginPage(paper.widthPt, paper.heightPt)
        var y = M + 16
        val tw = paper.widthPt - 2 * M
        pg.fill(INK); pg.text(M, y, PdfText.fit("Site: " + s.name, 15.0, tw, true), 15.0, true); y += 18
        pg.fill(GREY); pg.text(M, y, PdfText.fit(Sites.summary(s, input.photos) + (Sites.centre(s, input.photos)?.let { " · centre " + input.place(it) } ?: ""), 9.5, tw), 9.5); y += 18
        fun para(head: String, text: String, color: Int = INK) {
            if (text.isBlank()) return
            pg.fill(GREY); pg.text(M, y, head, 9.0, true); y += 12
            pg.fill(color); for (l in PdfText.wrap(text, 10.0, tw, maxLines = 12)) { pg.text(M, y, l, 10.0); y += 13 }
            y += 6
        }
        para("What it is", s.description); para("Notes", s.notes)
        s.mine?.let { m -> val ls = Sites.mineLines(m); for (l in ls) para(l.substringBefore(":"), l.substringAfter(": "), if (l.startsWith("Hazards")) 0xB04000 else INK) }
        val ps = Sites.photos(s, input.photos)
        if (ps.isNotEmpty()) {
            pg.fill(GREY); pg.text(M, y, "Photos", 9.0, true); y += 12
            pg.fill(INK)
            for (r in ps) {
                if (y > paper.heightPt - M - 20) { pg.text(M, y, "and ${ps.size - ps.indexOf(r)} more (see the index)", 9.0); break }
                val i = input.photos.indexOf(r)
                pg.text(M, y, PdfText.fit(label(r, i) + "  " + UTC.format(Instant.ofEpochMilli(r.epochMs)) + " UTC  " + (r.droneFiles.firstOrNull()?.let { SurveyRecords.baseName(it) } ?: ""), 9.0, tw), 9.0)
                y += 12
            }
        }
        footer(pg, input, paper, w.pageCount + 1)
        pg.end()
    }
}
