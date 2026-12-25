package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyClipsTest {
    private val here = LatLon(38.9071, -120.8388)
    private val t0 = 1_766_600_000_000L
    private val ground = SurveyGround(0.0, 830.0, 825.0)
    private val meta = ClipRecorder.Meta(demo = false, appVersion = "0.2.99", cameraSetting = "VIDEO_NORMAL", ground = ground)

    private fun tel(recording: Boolean = true, recSec: Int = 0, connected: Boolean = true, fresh: Boolean = true, position: LatLon? = here,
                    pitch: Double? = -35.0, reported: Boolean = true, roll: Double? = null, height: Double? = 40.0) = Telemetry(
        connected = connected, stateFresh = fresh, model = DroneModel.MAVIC_AIR_2, modelName = "Mavic Air 2", position = position, heightM = height,
        home = here, homeSet = true, aircraftYawDeg = 49.0, aircraftPitchDeg = -2.0, aircraftRollDeg = 1.0, gpsLevel = if (position != null) 5 else null,
        satellites = 18, gimbalPitchDeg = pitch, gimbalPitchReported = reported, gimbalYawDeg = 52.0, gimbalRollDeg = roll,
        cameraMode = CameraMode.VIDEO, recording = recording, recordingSec = recSec,
    )

    private var n = 0
    private fun recorder() = ClipRecorder { "clip-${++n}" }

    /** Feeds the recorder every [stepMs] from [fromMs] to [toMs] (relative to t0) and collects what it did. */
    private fun run(r: ClipRecorder, fromMs: Long, toMs: Long, stepMs: Long = 250, saving: Boolean = true, age: Long? = 50,
                    t: (Long) -> Telemetry): List<ClipEvent> {
        val out = ArrayList<ClipEvent>()
        var at = fromMs
        while (at <= toMs) { out += r.observe(t0 + at, t(at), age, saving, meta); at += stepMs }
        return out
    }

    private fun ended(events: List<ClipEvent>) = events.filterIsInstance<ClipEvent.Ended>().map { it.clip }

    // ---- sampling

    @Test fun aSeenStartGivesOneSampleASecondFromTheConfirmedStart() {
        val r = recorder()
        run(r, 0, 1000) { tel(recording = false) }
        val ev = run(r, 1250, 4500) { at -> tel(recSec = ((at - 1250) / 1000).toInt()) }
        val started = ev.filterIsInstance<ClipEvent.Started>().single().clip
        assertTrue(started.startSeen)
        assertEquals(t0 + 1250, started.startEpochMs)
        val offs = ev.filterIsInstance<ClipEvent.Sampled>().map { it.sample.offsetMs }
        assertEquals(listOf(0L, 1000L, 2000L, 3000L), offs)
        val done = ended(run(r, 4750, 4750) { tel(recording = false) }).single()
        assertEquals(ClipState.DONE, done.state)
        assertEquals(SurveyClips.END_RECORDING_STOPPED, done.endReason)
        assertEquals(3500L, done.endOffsetMs)
        assertEquals(4, done.samples.size)
        assertFalse(done.partial)
    }

    @Test fun aClipAlreadyRecordingWhenFirstSeenIsPartial() {
        val r = recorder()
        val ev = run(r, 0, 0) { tel(recSec = 42) }
        val c = ev.filterIsInstance<ClipEvent.Started>().single().clip
        assertTrue(c.partial)
        assertEquals(42, c.cameraElapsedAtStartSec)
    }

    @Test fun aRecordingStartedDuringALinkLossIsPartial() {
        val r = recorder()
        run(r, 0, 500) { tel(recording = false) }
        run(r, 750, 2000) { tel(recording = false, connected = false) }
        val c = run(r, 2250, 2250) { tel(recSec = 1) }.filterIsInstance<ClipEvent.Started>().single().clip
        assertTrue("start wasn't seen on a live link", c.partial)
    }

    @Test fun staleTelemetryIsAnExplicitGapWithNoSamplesOrCarriedValues() {
        val r = recorder()
        run(r, 0, 0) { tel(recording = false) }
        run(r, 250, 2000) { at -> tel(recSec = (at / 1000).toInt()) }
        // connected but the flight controller went quiet for 3 s
        val gapEv = run(r, 2250, 5000) { at -> tel(fresh = false, recSec = (at / 1000).toInt()) }
        assertTrue(gapEv.none { it is ClipEvent.Sampled })
        val opened = gapEv.filterIsInstance<ClipEvent.GapOpened>().single()
        assertEquals(SurveyClips.GAP_TELEMETRY_STALE, opened.gap.reason)
        assertEquals(2000L, opened.gap.startMs)
        val back = run(r, 5250, 7000) { at -> tel(recSec = (at / 1000).toInt(), height = 55.0) }
        val closed = back.filterIsInstance<ClipEvent.GapClosed>().single()
        assertEquals(5000L, closed.endMs)
        val after = back.filterIsInstance<ClipEvent.Sampled>().map { it.sample }
        assertEquals(5000L, after.first().offsetMs)
        assertTrue("samples after the gap carry the new reading", after.all { it.heightAboveTakeoffM == 55.0 })
        val c = r.clip!!
        assertTrue(c.samples.none { it.offsetMs in 2000 until 5000 })
        assertEquals(1, c.gaps.size)
    }

    @Test fun oldTelemetryCountsAsAGapToo() {
        val r = recorder()
        run(r, 0, 0) { tel(recording = false) }
        run(r, 250, 1000) { tel() }
        val ev = run(r, 1250, 3000, age = SurveyClips.FRESH_MS + 1) { tel() }
        assertEquals(SurveyClips.GAP_TELEMETRY_STALE, ev.filterIsInstance<ClipEvent.GapOpened>().single().gap.reason)
        assertTrue(ev.none { it is ClipEvent.Sampled })
        assertTrue(run(r, 3250, 3250, age = null) { tel() }.none { it is ClipEvent.Sampled })
    }

    @Test fun aLinkLossInTheSameRecordingKeepsOneClipWithAGap() {
        val r = recorder()
        run(r, 0, 0) { tel(recording = false) }
        run(r, 250, 3000) { at -> tel(recSec = (at / 1000).toInt()) }
        val lost = run(r, 3250, 9000) { tel(connected = false, recording = false) }
        assertEquals(SurveyClips.GAP_LINK_LOST, lost.filterIsInstance<ClipEvent.GapOpened>().single().gap.reason)
        assertTrue("an unknown state while unlinked doesn't end the clip", ended(lost).isEmpty())
        val back = run(r, 9250, 10_000) { at -> tel(recSec = (at / 1000).toInt()) }
        assertTrue(ended(back).isEmpty())
        assertEquals(1, back.filterIsInstance<ClipEvent.GapClosed>().size)
        assertEquals(SurveyClips.GAP_LINK_LOST, r.clip!!.gaps.single().reason)
    }

    @Test fun aDifferentRecordingAfterALinkLossIsNeverMergedIn() {
        val r = recorder()
        run(r, 0, 0) { tel(recording = false) }
        run(r, 250, 3000) { at -> tel(recSec = (at / 1000).toInt()) }
        run(r, 3250, 30_000) { tel(connected = false, recording = false) }
        // the camera says it has recorded 4 s, but 30 s went by: a new recording
        val back = run(r, 30_250, 30_250) { tel(recSec = 4) }
        val old = ended(back).single()
        assertEquals(SurveyClips.END_RECORDING_CHANGED, old.endReason)
        assertEquals(30_000L, old.endOffsetMs)
        assertEquals("the old clip's gap runs to its end", old.endOffsetMs, old.gaps.single().endMs)
        val fresh = back.filterIsInstance<ClipEvent.Started>().single().clip
        assertTrue(fresh.partial)
        assertTrue(fresh.id != old.id)
    }

    @Test fun theCameraSayingItStoppedEndsTheClipEvenWithStaleFlightData() {
        val r = recorder()
        run(r, 0, 0) { tel(recording = false) }
        run(r, 250, 2000) { tel() }
        run(r, 2250, 2500) { tel(fresh = false) }
        val e = ended(run(r, 2750, 2750) { tel(fresh = false, recording = false) }).single()
        assertEquals(SurveyClips.END_RECORDING_STOPPED, e.endReason)
        assertEquals(2500L, e.gaps.single().endMs)
    }

    @Test fun savingOffStartsNothingAndEndsARunningClipWithoutDeleting() {
        val r = recorder()
        run(r, 0, 0, saving = false) { tel(recording = false) }
        assertTrue(run(r, 250, 2000, saving = false) { tel() }.isEmpty())
        assertNull(r.clip)
        val r2 = recorder()
        run(r2, 0, 0) { tel(recording = false) }
        run(r2, 250, 2000) { tel() }
        val e = ended(run(r2, 2250, 2250, saving = false) { tel() }).single()
        assertEquals(SurveyClips.END_LOGGING_OFF, e.endReason)
        assertEquals(2, e.samples.size)
    }

    @Test fun aStorageErrorPausesSamplingAndLeavesAGap() {
        val r = recorder()
        run(r, 0, 0) { tel(recording = false) }
        run(r, 250, 2000) { tel() }
        val failed = r.storageFailed(t0 + 2100)
        assertEquals(SurveyClips.GAP_STORAGE, failed.filterIsInstance<ClipEvent.GapOpened>().single().gap.reason)
        assertTrue(run(r, 2250, 6000) { tel() }.none { it is ClipEvent.Sampled })
        val resumed = r.storageResumed(t0 + 6100)
        assertEquals(1, resumed.filterIsInstance<ClipEvent.GapClosed>().size)
        val after = run(r, 6250, 8000) { tel() }.filterIsInstance<ClipEvent.Sampled>().map { it.sample.offsetMs }
        assertEquals(listOf(6000L, 7000L), after)
        val c = r.clip!!
        assertEquals(ClipGap(1850, 5850, SurveyClips.GAP_STORAGE), c.gaps.single())
    }

    @Test fun aSampleWithoutAFixHasNoPositionGroundOrAgl() {
        val s = SurveyClips.sample(1000, t0, tel(position = null, pitch = -35.0, reported = false), 40, ground)
        assertNull(s.position); assertNull(s.groundBelowM); assertNull(s.heightAboveGroundM)
        assertEquals(40.0, s.heightAboveTakeoffM!!, 1e-9)
        assertEquals("commanded", s.gimbalPitchSource)
        assertNull("unknown roll stays unknown", s.gimbalRollDeg)
        val ok = SurveyClips.sample(0, t0, tel(roll = 0.5), 40, ground)
        assertEquals(45.0, ok.heightAboveGroundM!!, 1e-9)
        assertEquals(52.0, ok.cameraHeadingDeg!!, 1e-9)
        assertEquals("gimbal", ok.headingSource)
        assertEquals(0.5, ok.gimbalRollDeg!!, 1e-9)
    }

    // ---- the file

    private fun sampleClip(): SurveyClip {
        val r = recorder()
        run(r, 0, 0) { tel(recording = false) }
        run(r, 250, 2000) { at -> tel(recSec = (at / 1000).toInt(), roll = if (at == 1250L) 0.25 else null) }
        run(r, 2250, 4000) { tel(fresh = false) }
        run(r, 4250, 6000) { at -> tel(recSec = (at / 1000).toInt(), position = if (at > 5000) null else here) }
        return ended(run(r, 6250, 6250) { tel(recording = false) }).single()
    }

    @Test fun aClipFileReadsBackTheSame() {
        val c = sampleClip()
        val back = SurveyClips.parse(SurveyClips.lines(c))
        assertEquals(c, back)
        assertNull("missing roll survives the round trip", back!!.samples.first().gimbalRollDeg)
        assertNull(back.samples.last().position)
    }

    @Test fun aFileWithNoEndIsUnfinishedAndNotJoinedToAnything() {
        val c = sampleClip()
        val lines = SurveyClips.lines(c).filterNot { it.contains("\"type\":\"end\"") }
        val back = SurveyClips.parse(lines + "{\"type\":\"sample\",\"offset_ms\":99")!!    // the last line cut off by a crash
        assertEquals(ClipState.UNFINISHED, back.state)
        assertNull(back.endOffsetMs)
        assertEquals(c.samples, back.samples)
    }

    @Test fun anOpenGapStaysOpenAndSamplesInsideGapsAreDropped() {
        val c = SurveyClip("x", t0, true, 0, false, null, "Mavic Air 2", null, 0.0, null, null)
        val s0 = SurveyClips.sample(0, t0, tel(), 10, ground)
        val lines = listOf(
            SurveyClips.headerLine(c), SurveyClips.sampleLine(s0), SurveyClips.gapOpenLine(0, ClipGap(1500, null, SurveyClips.GAP_LINK_LOST)),
            SurveyClips.sampleLine(s0.copy(offsetMs = 2000, epochMs = t0 + 2000)),
        )
        val back = SurveyClips.parse(lines)!!
        assertEquals(ClipState.UNFINISHED, back.state)
        assertNull(back.gaps.single().endMs)
        assertEquals(listOf(0L), back.samples.map { it.offsetMs })
        assertEquals(1500L, back.durationMs)
    }

    @Test fun theTimelineShowsNoSampleInsideOrAcrossAGap() {
        val c = sampleClip()
        val g = c.gaps.single()
        assertNull(SurveyClips.sampleAt(c, (g.startMs + g.endMs!!) / 2))
        assertNotNull(SurveyClips.gapAt(c, g.startMs + 10))
        assertEquals(1000L, SurveyClips.sampleAt(c, 1100)!!.offsetMs)
        assertNull("a sample on the far side of the gap isn't this moment", SurveyClips.sampleAt(c, g.startMs - 1))
        assertEquals(4000L, SurveyClips.sampleAt(c, g.endMs!! + 200)!!.offsetMs)
    }

    // ---- exports

    private fun photo(position: LatLon? = here) = SurveyRecords.build("p1", t0 - 5000, CaptureKind.PHOTO,
        tel(recording = false, position = position).copy(cameraMode = CameraMode.PHOTO), ground, false, "PHOTO_SINGLE", "0.2.99")
            .copy(droneFiles = listOf("DCIM/100MEDIA/DJI_0018.JPG"))

    @Test fun aPrivateCsvHasNoCoordinatesOrPaths() {
        val c = sampleClip()
        val csv = SurveyExport.csv(listOf(photo()), listOf(c), includeLocation = false)
        val lines = csv.split("\r\n").filter { it.isNotEmpty() }
        val header = lines.first().split(",")
        assertFalse(header.any { it.contains("lat") || it.contains("lon") })
        assertFalse(csv.contains("38.9071") || csv.contains("120.8388") || csv.contains("DCIM"))
        assertTrue(csv.contains("DJI_0018.JPG"))
        // header + photo + clip row + every sample + every gap
        assertEquals(1 + 1 + 1 + c.samples.size + c.gaps.size, lines.size)
        val rows = lines.drop(1).map { it.split(",") }
        val type = header.indexOf("row_type")
        assertEquals(listOf("photo", "clip"), rows.take(2).map { it[type] })
        val gap = rows.single { it[type] == "gap" }
        assertEquals(c.gaps.single().startMs.toString(), gap[header.indexOf("offset_ms")])
        assertEquals(SurveyClips.GAP_TELEMETRY_STALE, gap[header.indexOf("reason")])
        assertEquals("", gap[header.indexOf("height_above_takeoff_m")])
        assertEquals("unknown roll is an empty cell", "", rows.first { it[type] == "sample" }[header.indexOf("gimbal_roll_deg")])
    }

    @Test fun aCsvWithLocationHasCoordinatesAndEmptyCellsForNoFix() {
        val c = sampleClip()
        val csv = SurveyExport.csv(emptyList(), listOf(c), includeLocation = true)
        val lines = csv.split("\r\n").filter { it.isNotEmpty() }
        val header = lines.first().split(",")
        assertTrue("lat" in header && "lon" in header)
        assertTrue(csv.contains("38.9071"))
        val samples = lines.drop(1).map { it.split(",") }.filter { it[0] == "sample" }
        assertEquals("", samples.last()[header.indexOf("lat")])
    }

    @Test fun aPrivateJsonLeavesLocationKeysOutAndKeepsNulls() {
        val c = sampleClip()
        val text = SurveyExport.json(listOf(photo()), listOf(c), includeLocation = false, exportedAtMs = t0, appVersion = "0.2.99")
        @Suppress("UNCHECKED_CAST")
        val doc = MiniJson.parse(text.trim()) as Map<String, Any?>
        assertEquals(false, doc["location_included"])
        assertFalse(Regex("\"(lat|lon|home_lat|home_lon|ground_center_lat|ground_center_lon|footprint)\"").containsMatchIn(text))
        assertFalse(text.contains("38.9071") || text.contains("DCIM"))
        @Suppress("UNCHECKED_CAST")
        val clip = (doc["clips"] as List<Map<String, Any?>>).single()
        @Suppress("UNCHECKED_CAST")
        val first = (clip["samples"] as List<Map<String, Any?>>).first()
        assertTrue("roll is present as null", first.containsKey("gimbal_roll_deg") && first["gimbal_roll_deg"] == null)
        @Suppress("UNCHECKED_CAST")
        assertEquals(SurveyClips.GAP_TELEMETRY_STALE, (clip["gaps"] as List<Map<String, Any?>>).single()["reason"])
        // the private record still reads back, with no position
        @Suppress("UNCHECKED_CAST")
        val rec = (doc["records"] as List<Map<String, Any?>>).single()
        assertFalse(rec.containsKey("lat"))
    }

    @Test fun aJsonWithLocationHasCoordinates() {
        val text = SurveyExport.json(listOf(photo()), listOf(sampleClip()), includeLocation = true, exportedAtMs = t0, appVersion = null)
        assertTrue(text.contains("\"location_included\":true"))
        assertTrue(text.contains("\"lat\":38.9071"))
        assertTrue(text.contains("\"footprint\""))
    }

    @Test fun aPrivateRecordJsonStillReads() {
        val r = SurveyRecords.fromJson(SurveyRecords.toJson(photo(), includeLocation = false))!!
        assertNull(r.position); assertNull(r.home); assertNull(r.groundCenter); assertTrue(r.footprint.isEmpty())
        assertEquals(listOf("DJI_0018.JPG"), r.droneFiles)
        assertNotNull(r.heightAboveTakeoffM)
    }

    // ---- the strip

    @Test fun theStripShowsDashesNotGuesses() {
        val gone = SurveyStripValues.of(tel(connected = false), 20, ground)
        assertFalse(gone.live); assertNull(gone.position); assertNull(gone.heightAboveTakeoffM); assertNull(gone.gimbalPitchDeg)
        val stale = SurveyStripValues.of(tel(), SurveyClips.FRESH_MS + 500, ground)
        assertFalse(stale.live); assertNull(stale.cameraHeadingDeg)
        val noFix = SurveyStripValues.of(tel(position = null, reported = false), 20, ground)
        assertTrue(noFix.live); assertNull(noFix.position); assertNull(noFix.groundBelowM); assertNull(noFix.heightAboveGroundM)
        assertEquals(40.0, noFix.heightAboveTakeoffM!!, 1e-9)
        assertTrue(noFix.pitchApproximate)
        assertNull(noFix.gimbalRollDeg)
        assertEquals("38.90710° N 120.83880° W", SurveyStripValues.latLon(here))
    }

    @Test fun clockFormatsOffsets() {
        assertEquals("0:34", SurveyClips.clock(34_000))
        assertEquals("2:16", SurveyClips.clock(136_999))
        assertEquals("1:02:05", SurveyClips.clock(3_725_000))
    }

    @Test fun samplesKeepTheConfirmedZoomAndNullWhileItIsUncertain() {
        val r = recorder()
        var zoom: Double? = 2.0
        val out = ArrayList<ClipEvent>()
        out += r.observe(t0, tel(recording = false), 50, true, meta)
        for (at in listOf(250L, 1250L, 2250L)) {
            if (at == 2250L) zoom = null
            out += r.observe(t0 + at, tel(recSec = (at / 1000).toInt()), 50, true, meta.copy(zoomFactor = zoom))
        }
        val samples = out.filterIsInstance<ClipEvent.Sampled>().map { it.sample }
        assertEquals(listOf(2.0, 2.0, null), samples.map { it.zoomFactor })
        val c = ended(listOf(*r.observe(t0 + 2500, tel(recording = false), 50, true, meta).toTypedArray())).single()
        val back = SurveyClips.parse(SurveyClips.lines(c))!!
        assertEquals(listOf(2.0, 2.0, null), back.samples.map { it.zoomFactor })
        val csv = SurveyExport.csv(emptyList(), listOf(c), includeLocation = false).split("\r\n")
        val col = SurveyExport.csvColumns(false).indexOf("zoom_factor")
        assertTrue(col >= 0)
        assertEquals(listOf("2", "2", ""), csv.drop(2).filter { it.startsWith("sample,") }.map { it.split(",")[col] })
    }

    @Test fun aLateTickOrAResumeNeverBunchesSamplesUp() {
        val r = recorder()
        r.observe(t0, tel(recording = false), 50, true, meta)
        val out = ArrayList<ClipEvent>()
        // ticks every 250 ms from 100 ms, with one 1.6 s stall (a busy phone) after 3.1 s
        val times = (0..12).map { 100L + it * 250 } + listOf(4750L) + (0..8).map { 5000L + it * 250 }
        for (at in times) out += r.observe(t0 + at, tel(recSec = (at / 1000).toInt()), 50, true, meta)
        var offs = out.filterIsInstance<ClipEvent.Sampled>().map { it.sample.offsetMs }
        assertTrue("samples closer than ${SurveyClips.MIN_SPACING_MS} ms: $offs", offs.zipWithNext().all { (a, b) -> b - a >= SurveyClips.MIN_SPACING_MS })
        assertEquals(0L, offs.first())
        // a storage error, then a resume just after a sample was due: the first sample after it keeps its distance too
        val before = offs.last()
        r.storageFailed(t0 + 7100)
        r.storageResumed(t0 + 100 + before + 300)
        val more = ArrayList<ClipEvent>()
        for (k in 0..12) more += r.observe(t0 + 100 + before + 300 + k * 250, tel(), 50, true, meta)
        offs = (out + more).filterIsInstance<ClipEvent.Sampled>().map { it.sample.offsetMs }
        assertTrue("samples closer than ${SurveyClips.MIN_SPACING_MS} ms after a resume: $offs", offs.zipWithNext().all { (a, b) -> b - a >= SurveyClips.MIN_SPACING_MS })
        assertTrue(offs.size > out.filterIsInstance<ClipEvent.Sampled>().size)
    }
}
