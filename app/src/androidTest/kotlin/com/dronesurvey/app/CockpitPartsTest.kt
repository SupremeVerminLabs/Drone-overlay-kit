package com.dronesurvey.app

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.fork.AutoSticksView
import com.dronesurvey.app.fork.QuickView
import com.dronesurvey.app.fork.photoEvidence
import com.dronesurvey.app.ui.Cockpit
import com.dronesurvey.app.ui.SurveyControl
import com.dronesurvey.app.ui.cockpitColumn
import com.dronesurvey.app.ui.cockpitEdges
import com.dronesurvey.app.ui.confirmedPhotos
import com.dronesurvey.app.ui.drawerWidth
import com.dronesurvey.app.ui.nextTurnWords
import com.dronesurvey.app.ui.stopSlotState
import com.dronesurvey.app.ui.surveyControl
import com.dronesurvey.app.ui.surveyPasses
import com.dronesurvey.app.ui.surveyPhotos
import com.dronesurvey.core.Authority
import com.dronesurvey.core.CaptureKind
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import com.dronesurvey.core.LegSpec
import com.dronesurvey.core.MissionDemo
import com.dronesurvey.core.MissionFormat
import com.dronesurvey.core.MissionProgress
import com.dronesurvey.core.Motion
import com.dronesurvey.core.ScanCapture
import com.dronesurvey.core.ScanPass
import com.dronesurvey.core.ScanPlan
import com.dronesurvey.core.ScanSession
import com.dronesurvey.core.ScanSettings
import com.dronesurvey.core.ScanSpot
import com.dronesurvey.core.StopKind
import com.dronesurvey.core.SurveyRecord
import com.dronesurvey.core.Telemetry
import com.dronesurvey.core.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The cockpit's plain functions: sizes, what the stop slot says, and the Survey view's counts and words. No screen is opened. */
@RunWith(AndroidJUnit4::class)
class CockpitPartsTest {
    private val home = LatLon(38.9071, -120.8388)
    private fun at(e: Double, n: Double) = Geo.fromEastNorth(home, e, n)
    private fun near(want: Dp, got: Dp, what: String) = assertEquals(what, want.value, got.value, 0.01f)

    // ---------------------------------------------------------------- sizes

    @Test fun drawerStaysUnder42PercentUntilTheTextGrows() {
        for (usable in listOf(600.dp, 756.dp, 770.dp, 852.dp, 1200.dp)) {
            val w = listOf(1.0f, 1.15f, 1.3f, 2.0f).map { drawerWidth(usable, it) }
            for (i in 0..1) assertTrue("$usable at normal text: ${w[i]}", w[i] <= usable * 0.42f + 0.01.dp && w[i] <= Cockpit.DRAWER_W)
            assertTrue("$usable: the drawer shrinks as the text grows: $w", w.zipWithNext().all { (a, b) -> b >= a - 0.01.dp })
            // however large the text, the flight buttons at the other side stay clear of it
            for (x in w) assertTrue("$usable: $x reaches the flight buttons", x <= usable - (Cockpit.EDGE_LEFT + Cockpit.ACTION_W) && x <= usable * 0.55f + 0.01.dp)
        }
        near(Cockpit.DRAWER_W, drawerWidth(1200.dp, 1f), "a wide screen gets the design's width")
        assertTrue("no room at all is never a negative width", drawerWidth(100.dp, 1f) >= 0.dp)
    }

    @Test fun edgesKeepTheLargerOfCutoutAndDesign() {
        for (w in listOf(780.dp, 832.dp)) {
            val wide = if (w < 820.dp) Cockpit.EDGE_NARROW else Cockpit.EDGE_LEFT
            val slim = if (w < 820.dp) Cockpit.EDGE_NARROW else Cockpit.EDGE_RIGHT
            cockpitEdges(w, 0.dp, 0.dp).let { near(wide, it.left, "$w, no cutout, left"); near(slim, it.right, "$w, no cutout, right") }
            for (cut in listOf(10.dp, 30.dp, 60.dp)) {
                val l = cockpitEdges(w, cut, 0.dp); val r = cockpitEdges(w, 0.dp, cut)
                // turned round, the phone shows the same screen in a mirror
                near(l.left, r.right, "$w, cutout $cut, cutout side"); near(l.right, r.left, "$w, cutout $cut, other side")
                // the edge comes on top of the cutout's own padding
                near(maxOf(wide, cut + 4.dp), cut + l.left, "$w, cutout $cut at the left: clear of it")
                near(slim, l.right, "$w, cutout $cut at the left: the other side is the design's")
                near(cut, l.cutLeft, "cutLeft"); near(0.dp, l.cutRight, "cutRight")
            }
        }
    }

    @Test fun columnGivesTheMapInsetWhatTheButtonsLeave() {
        near(Cockpit.INSET_H, cockpitColumn(360.dp, 2).insetH, "two buttons at 360 dp leave the full inset")
        near(156.dp, cockpitColumn(360.dp, 2).actionsBottom, "48 strip, 6, 48, 6, 48")
        val three = cockpitColumn(360.dp, 3)
        near(210.dp, three.actionsBottom, "a third button goes under the two, which don't move")
        near(80.dp, three.insetH, "and the inset shrinks for it")
        for (h in listOf(300.dp, 360.dp, 384.dp, 411.dp)) for (n in 1..3) cockpitColumn(h, n).let { c ->
            assertTrue("$h, $n buttons: inset ${c.insetH}", c.insetH in Cockpit.HIT..Cockpit.INSET_H)
            // it may only run into the buttons where even a 48 dp inset doesn't fit
            if (c.insetH > Cockpit.HIT) assertTrue("$h, $n buttons overlap the inset", c.actionsBottom + Cockpit.GAP + c.insetH <= h - Cockpit.TELEMETRY_H - Cockpit.GAP + 0.01.dp)
        }
    }

    // ---------------------------------------------------------------- the stop slot's words

    private val leg = Motion.Leg(LegSpec(0, "1", home, 30.0, home, 30.0, 0))
    private val idle = QuickView()
    private val running = QuickView(QuickView.Phase.FLYING)

    @Test fun stopSlotNamesWhatItStops() {
        assertNull(stopSlotState(null, AutoSticksView(), idle, false))
        assertNull("nothing to stop, even while a command is being sent", stopSlotState(null, AutoSticksView(), idle, true))
        for ((kind, label, tag) in listOf(Triple(StopKind.LANDING, "Cancel landing", "stop-landing"), Triple(StopKind.RETURN, "Cancel return", "stop-return"))) {
            stopSlotState(kind, AutoSticksView(), idle, false)!!.let { assertEquals(label, it.label); assertEquals(tag, it.tag); assertTrue(it.enabled) }
            stopSlotState(kind, AutoSticksView(), idle, true)!!.let { assertEquals(label, it.label); assertFalse("one cancel at a time", it.enabled) }
        }
        fun auto(v: AutoSticksView, q: QuickView = idle, sending: Boolean = false) = stopSlotState(StopKind.AUTOMATION, v, q, sending)!!
        fun flying(m: Motion) = AutoSticksView(auth = Authority.TRACK, motion = m, stopShown = true)
        assertEquals("Stop leg", auto(flying(leg)).label)
        assertEquals("Stop 2nd phone", auto(flying(Motion.Remote("Phone 2"))).label)
        assertEquals("Stop move", auto(flying(Motion.Hand)).label)
        assertEquals("the mission, not its leg", "Stop mission", auto(flying(leg), running).label)
        assertEquals("between its legs too", "Stop mission", auto(AutoSticksView(auth = Authority.ARRIVED, stopShown = true), running).label)
        // not read back as off yet: it never reads as stopped, and can be pressed again
        for (a in listOf(Authority.LOCKED, Authority.LAND_FIRST)) auto(AutoSticksView(auth = a, motion = leg, stopShown = true)).let {
            assertEquals("Stop sticks", it.label); assertEquals("Not confirmed yet", it.sub)
        }
        // stopping automation never waits for another command's answer, in any state
        for (a in Authority.entries) for (sending in listOf(false, true)) auto(AutoSticksView(auth = a, motion = leg, stopShown = true), sending = sending).let {
            assertTrue("$a", it.enabled); assertEquals("stop-automation", it.tag)
        }
    }

    // ---------------------------------------------------------------- the Survey panel

    /** Three lines of four spots, 10 m apart, flown up and down. */
    private fun grid(capture: ScanCapture = ScanCapture.PHOTOS): ScanPlan {
        val spots = (0 until 12).map { i ->
            val line = i / 4; val k = i % 4
            ScanSpot(i, ScanPass.NADIR, line, at(line * 10.0, (if (line % 2 == 0) k else 3 - k) * 10.0), 30.0, 30.0, 0.0, -90.0, true)
        }
        return ScanPlan(listOf(at(-5.0, -5.0), at(25.0, -5.0), at(25.0, 35.0), at(-5.0, 35.0)), ScanSettings(capture = capture), spots, 0.0)
    }
    private fun session(plan: ScanPlan = grid(), done: Map<Int, Long> = emptyMap(), target: Int = 0) = ScanSession("s", 0, plan, done, target = target)
    private val mission = MissionFormat.parse(MissionDemo.sample(home))
    private fun progress(vararg done: Pair<Int, Long>) = MissionProgress("k", "m", mission.route.size, mapOf(*done))

    private fun record(ms: Long, file: String? = "DJI_$ms.JPG", kind: CaptureKind = CaptureKind.PHOTO) = SurveyRecord(
        id = "r$ms", epochMs = ms, kind = kind, demo = true, appVersion = null, droneModel = "x", cameraMode = "PHOTO", cameraSetting = null, position = home,
        heightAboveTakeoffM = 30.0, heightAboveGroundM = null, takeoffAboveGroundM = 0.0, groundAtHomeM = null, groundBelowM = null, home = home, cameraHeadingDeg = 0.0,
        headingSource = null, gimbalPitchDeg = -90.0, gimbalPitchSource = null, aircraftYawDeg = 0.0, aircraftPitchDeg = null, aircraftRollDeg = null, hfovDeg = null,
        vfovDeg = null, groundCenter = null, groundCenterDistanceM = null, footprint = emptyList(), footprintClipped = null, gpsLevel = 5, satellites = 18, flags = emptyList(),
        droneFiles = listOfNotNull(file))

    @Test fun aPhotoCountsAsConfirmedOnlyWithAFileAtItsOwnMoment() {
        // the sample mission takes photos at spots 1, 2, 3 and 5; spot 4 is a panorama
        val p = progress(0 to 10_000L, 1 to 20_000L, 2 to 30_000L, 3 to 40_000L)
        val records = listOf(
            record(9_100), record(10_300),                       // the nearer of two is the one
            record(20_000, file = null),                         // taken, but the drone never named a file
            record(31_001),                                      // a second off: another photo
            record(40_000),                                      // the panorama isn't a planned photo
            record(30_000, kind = CaptureKind.VIDEO_START),
        )
        assertEquals(listOf(10_300L), confirmedPhotos(mission, null, p, records.shuffled()).map { it.epochMs })
        surveyPhotos(mission, null, p, records).let { assertEquals(4, it.planned); assertEquals(3, it.taken); assertEquals(1, it.confirmed) }
        // survey saving off: nothing to check against is unknown, not zero
        surveyPhotos(mission, null, p, null).let { assertEquals(3, it.taken); assertNull(it.confirmed) }
        surveyPhotos(mission, null, null, emptyList()).let { assertEquals(0, it.taken); assertEquals(0, it.confirmed) }
        // the running route's own counts win over the saved progress
        assertEquals(1, surveyPhotos(mission, session(done = mapOf(0 to 10_000L)), p, records).taken)
        // video has no photos to count, and with nothing open nothing is known
        for (none in listOf(surveyPhotos(mission, session(grid(ScanCapture.VIDEO)), p, records), surveyPhotos(null, null, null, records))) {
            assertNull(none.planned); assertNull(none.taken); assertNull(none.confirmed)
        }
        assertTrue(confirmedPhotos(null, null, null, records).isEmpty())
        assertEquals("a plain scan counts every spot", 12, surveyPhotos(null, session(), null, records).planned)
    }

    private fun areaM2(rings: List<List<LatLon>>) = rings.sumOf { r ->
        val p = r.map { Geo.toEastNorth(home, it) }
        (p.maxOf { it.first } - p.minOf { it.first }) * (p.maxOf { it.second } - p.minOf { it.second })
    }

    @Test fun evidenceNeverCallsTheSameGroundCoveredAndUnknown() {
        fun box(e0: Double, n0: Double, e1: Double, n1: Double) = listOf(at(e0, n0), at(e1, n0), at(e1, n1), at(e0, n1))
        val plan = listOf(box(0.0, 0.0, 40.0, 40.0))
        photoEvidence(plan, emptyList()).let { assertTrue(it.covered.isEmpty()); assertEquals("no photo: all of it is unknown", 1600.0, areaM2(it.unknown), 80.0) }
        photoEvidence(plan, listOf(box(0.0, 0.0, 20.0, 40.0), box(0.0, 0.0, 20.0, 40.0))).let {
            assertEquals("the same ground twice counts once", 800.0, areaM2(it.covered), 60.0)
            assertEquals(800.0, areaM2(it.unknown), 60.0)
            fun mid(r: List<LatLon>) = r.map { p -> Geo.toEastNorth(home, p).first }.average()
            assertTrue("covered ground is under the photos", it.covered.all { r -> mid(r) < 20.5 } && it.unknown.all { r -> mid(r) > 19.5 })
        }
        photoEvidence(plan, listOf(box(0.0, 0.0, 40.0, 40.0))).let { assertEquals(1600.0, areaM2(it.covered), 80.0); assertTrue("fully covered leaves nothing unknown", areaM2(it.unknown) < 40.0) }
        photoEvidence(emptyList(), emptyList()).let { assertTrue(it.covered.isEmpty() && it.unknown.isEmpty()) }
        // a photo placed many miles away is a bad position, so nothing is claimed at all
        photoEvidence(plan, listOf(box(50_000.0, 50_000.0, 50_040.0, 50_040.0))).let { assertTrue(it.covered.isEmpty() && it.unknown.isEmpty()) }
    }

    @Test fun passesOnlyWhereThereAreLines() {
        assertEquals(listOf(4, 4, 4), surveyPasses(grid())!!.map { it.size })
        assertNull(surveyPasses(null))
        val corners = listOf(at(0.0, 0.0), at(40.0, 0.0), at(40.0, 40.0), at(0.0, 40.0)).mapIndexed { i, p -> ScanSpot(i, ScanPass.WAYPOINT, 0, p, 30.0, 30.0, 0.0, -45.0, true) }
        assertNull("four corners are spots, not passes", surveyPasses(grid().copy(spots = corners)))
    }

    private fun fly(e: Double, n: Double, velN: Double = 0.0, velE: Double = 0.0) =
        Telemetry(connected = true, stateFresh = true, flying = true, position = at(e, n), velN = velN, velE = velE)

    @Test fun nextTurnIsTheNextCornerAndATimeOnlyWhileClosingOnIt() {
        val s = session(done = mapOf(0 to 1L), target = 1)
        // on the first line, 5 m up it, with its end at 30 m
        assertEquals("${Units.distance(25.0)} · ~13 s", nextTurnWords(s, fly(0.0, 5.0, velN = 2.0)))
        assertEquals("hovering: no time", Units.distance(25.0), nextTurnWords(s, fly(0.0, 5.0)))
        assertEquals("flying away: no time", Units.distance(25.0), nextTurnWords(s, fly(0.0, 5.0, velN = -3.0)))
        // the last line has no corner left
        val last = session(done = (0..8).associateWith { 1L }, target = 9)
        assertEquals("None · ends in ${Units.distance(25.0)}", nextTurnWords(last, fly(20.0, 5.0, velN = 2.0)))
        // never from a position that isn't live
        for (t in listOf(fly(0.0, 5.0).copy(stateFresh = false), fly(0.0, 5.0).copy(connected = false), fly(0.0, 5.0).copy(flying = false), fly(0.0, 5.0).copy(position = null)))
            assertNull(nextTurnWords(s, t))
        assertNull("all done", nextTurnWords(session(done = (0..11).associateWith { 1L }), fly(0.0, 5.0)))
    }

    @Test fun theSurveyButtonIsPauseOnlyWhileSomethingFlies() {
        val off = AutoSticksView()
        val moving = AutoSticksView(auth = Authority.TRACK, motion = leg, stopShown = true)
        assertEquals(SurveyControl.START, surveyControl(mission, null, null, off, idle))
        assertEquals(SurveyControl.RESUME, surveyControl(mission, null, progress(0 to 1L), off, idle))
        assertNull("all done", surveyControl(mission, null, progress(0 to 1L, 1 to 1L, 2 to 1L, 3 to 1L, 4 to 1L), off, idle))
        assertEquals(SurveyControl.START, surveyControl(mission, session(), null, off, idle))
        assertEquals(SurveyControl.RESUME, surveyControl(mission, session(done = mapOf(0 to 1L)), null, off, idle))
        assertEquals(SurveyControl.PAUSE, surveyControl(mission, session(), null, moving, idle))
        assertEquals("between legs", SurveyControl.PAUSE, surveyControl(mission, session(), null, AutoSticksView(auth = Authority.ARRIVED), running))
        // not confirmed stopped: it says so, and can be pressed again, even during a one-tap mission
        for (a in listOf(Authority.CANCELING, Authority.UNKNOWN, Authority.LOCKED, Authority.LAND_FIRST)) for (q in listOf(idle, running))
            assertEquals("$a", SurveyControl.STOPPING, surveyControl(mission, session(), null, moving.copy(auth = a), q))
        // nothing to start: a plain scan, lines flown by hand, or the pilot already flying with on-screen sticks
        assertNull(surveyControl(null, session(), null, off, idle))
        assertNull(surveyControl(mission, session(grid(ScanCapture.DISTANCE)), null, off, idle))
        assertNull(surveyControl(mission, session(), null, AutoSticksView(auth = Authority.TRACK, motion = Motion.Hand, stopShown = true), idle))
        assertNotNull(surveyControl(mission, session(), null, off, QuickView(QuickView.Phase.STOPPED, "You moved the sticks")))
    }
}
