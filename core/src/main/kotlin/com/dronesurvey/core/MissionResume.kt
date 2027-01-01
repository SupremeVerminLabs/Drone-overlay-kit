package com.dronesurvey.core

import java.util.Locale
import kotlin.math.roundToInt

/*
 * Where a mission's guided route starts (feature fork): from the beginning, carrying on from saved progress, from a spot the
 * pilot picked, or from a battery part's first spot. Only the spot guided (and reviewed) first changes. Nothing is skipped:
 * the takeoff check is made against the spot the run really starts at, and a plan with a safe start climb starts every run
 * with that climb (spot 1, straight above the takeoff) before going on to the picked spot. Every automated-sticks lock stays.
 */

/** How one run of a mission's route begins. */
data class RunStart(
    /** The spot guided first (0-based). */
    val target: Int,
    /** After a safe start climb: the spot to go on to once spot 1 is done; null when the run starts where it was asked to. */
    val then: Int?,
    /** Spots that count as done for this run (only spots before the picked one; the saved progress itself never shrinks). */
    val done: Map<Int, Long>,
    /** The spot the takeoff check compares the drone with (core/TakeoffShift.kt). */
    val takeoffIndex: Int,
    /** The spot the pilot asked for (0-based). */
    val from: Int,
)

object MissionResume {
    /**
     * The run that starts at spot [from] (0-based). Spots before it that [progress] has as done stay done for the run; the
     * picked spot and everything after it are guided again. A plan with a safe start (spot 1 is the climb over the takeoff)
     * goes to that climb first whenever the run starts later in the route.
     */
    fun plan(m: Mission, from: Int, progress: MissionProgress?): RunStart {
        val n = m.route.size
        val f = if (n == 0) 0 else from.coerceIn(0, n - 1)
        val safeFirst = f > 0 && m.settings.safeStartM != null
        val keep = progress?.done.orEmpty().filterKeys { it in 0 until f && !(safeFirst && it == 0) }
        return if (safeFirst) RunStart(0, f, keep, 0, f) else RunStart(f, null, keep, f, f)
    }

    /** Where "Resume" starts: the saved progress's next spot, or the beginning when there is nothing to carry on from. */
    fun resumeFrom(progress: MissionProgress?): Int = progress?.resumeIndex ?: 0

    /** "Resume from spot 38", or null when there is nothing to resume. */
    fun resumeWords(progress: MissionProgress?): String? = progress?.resumeIndex?.let { "Resume from spot ${it + 1}" }

    /** "Done: spots 1–37 of 120 · Resume from spot 38", "Done: all 120 spots", or null when nothing is done. */
    fun progressWords(progress: MissionProgress?): String? {
        val p = progress ?: return null
        if (p.finished) return "Done: all ${p.total} spots"
        val d = p.words ?: return null
        return listOfNotNull(d, resumeWords(p)).joinToString(" · ")
    }
}

/** True when spot [i] is a turn-and-shoot spot: within half a metre of the spot before it (MISSION_FORMAT.md). */
fun Mission.isTurnSpot(i: Int): Boolean = i > 0 && i < route.size && MissionExtras.isTurnSpot(route[i - 1], route[i])

/** "Turn in place to 90°" for a turn-and-shoot spot, else null. */
fun Mission.turnWords(i: Int): String? {
    if (!isTurnSpot(i)) return null
    val w = route[i]
    val heading = w.headingDeg ?: return "Turn in place"
    return String.format(Locale.US, "Turn in place to %d°", Geo.norm360(heading).roundToInt() % 360)
}

/** The extra words a route spot carries: "Panorama shot 3 of 8", "Faces Adit", or null when it has none. */
fun Mission.spotExtras(i: Int): String? {
    val w = route.getOrNull(i) ?: return null
    return listOfNotNull(w.pano?.words(), poiOf(w)?.let { "Faces ${it.name}" }).joinToString(" · ").ifEmpty { null }
}

/** "Part 2 of 3" for spot [i] when the file splits the route into battery parts, else null. */
fun Mission.partLabel(i: Int): String? = if (parts.isEmpty()) null else "Part ${partOf(i).index + 1} of ${parts.size}"

/** "1 point of interest · 2 planning zones", or null when the file has neither. */
fun Mission.extrasSummary(): String? = listOfNotNull(
    pois.size.takeIf { it > 0 }?.let { "$it point${if (it == 1) "" else "s"} of interest" },
    zones.size.takeIf { it > 0 }?.let { "$it planning zone${if (it == 1) "" else "s"}" },
).joinToString(" · ").ifEmpty { null }

/*
 * Battery swap walkthrough, resume preview and coverage review (Astra pack 13 r2b frames 12-18, docs/MISSIONS_GUI.md).
 * Display helpers only: none of this starts, returns, lands, skips or unlocks anything. The walkthrough reads what the drone
 * reports and what the phone has saved; where a run starts is still [MissionResume.plan], and the run still goes through the
 * takeoff check, the safe start climb and every leg's own review and hold. A spot "counted" means what the progress file
 * means today: the camera confirmed a photo there, the drone passed it while recording, or it held a spot that asks for no
 * photo. The app doesn't open the photo files, so nothing here calls a spot file-verified.
 */

/** The five pages of the battery swap walkthrough. */
enum class SwapStep(val title: String) {
    RETURN("Return for a battery"), LAND("Confirm landing"), SWAP("Swap the battery"), CHECK("Check the new pack"), RESUME("Resume point");

    /** "01 / 05". */
    val counter: String get() = String.format(Locale.US, "%02d / %02d", ordinal + 1, entries.size)
}

/** What the drone reports about being in the air. A lost link is UNKNOWN, never landed. */
enum class AirState(val words: String) {
    FLYING("In the air"),
    COMING_DOWN("Returning or landing"),
    MOTORS_ON("On the ground · motors running"),
    /** Only the coarse "not on the ground" is known (no live telemetry passed to the screen). */
    NOT_LANDED("Not landed yet"),
    LANDED("Landed · motors stopped"),
    UNKNOWN("Unknown · no live state from the drone"),
}

/** How a walkthrough row reads. LOOK is amber (look at it yourself); UNKNOWN is never shown as fine. */
enum class SwapTone { OK, LOOK, UNKNOWN, INFO }

/** One row of the walkthrough's check page. */
data class SwapRow(val key: String, val label: String, val value: String, val tone: SwapTone)

/** The pack the drone reported when it was last seen landed, kept on the phone for the swap. Null fields were not reported. */
data class PackSeen(val serial: String?, val pct: Int?)

/** One spot in the resume preview strip. */
enum class SpotMark { DONE, OPEN, REPEAT, NEXT, LATER }

/** What a resume from the saved progress would fly, for the walkthrough's last page. */
data class ResumePreview(
    /** The spot the run starts at (0-based); hand this to the Start from spot action. */
    val from: Int,
    /** The first spot not counted yet (0-based). */
    val resume: Int,
    /** Counted spots flown again for overlap (0-based), or null. */
    val repeat: IntRange?,
    val headline: String,
    val lines: List<String>,
    /** Spots round the start (0-based) and how each is drawn. */
    val strip: List<Pair<Int, SpotMark>>,
    /** Every spot is counted: there is nothing to resume. */
    val finished: Boolean,
)

/** How a spot reads on the coverage bar. GAP is a spot not counted before the furthest counted one. */
enum class CoverMark { COUNTED, GAP, LEFT }

/** The coverage review: runs of spots by mark, the gaps, and a headline. */
data class CoverageView(val counted: Int, val total: Int, val runs: List<Pair<IntRange, CoverMark>>, val gaps: List<IntRange>, val headline: String)

object SwapWalk {
    /** The most counted spots the resume page offers to fly again for overlap. */
    const val MAX_OVERLAP = 3

    /** A battery this much higher than at landing reads as a fresh pack when the drone doesn't report serial numbers. */
    const val FRESH_RISE_PCT = 10

    /** What the live telemetry says about being in the air. No link, or no state yet on this link, is UNKNOWN. */
    fun air(t: Telemetry?): AirState = when {
        t == null || !t.connected || !t.stateFresh -> AirState.UNKNOWN
        t.landing || t.goingHome || t.landingConfirmationNeeded -> AirState.COMING_DOWN
        t.flying -> AirState.FLYING
        t.motorsOn -> AirState.MOTORS_ON
        else -> AirState.LANDED
    }

    /** The same from what the flight screen already passes the Missions sheet: connected, and on the ground with a fresh state. */
    fun air(connected: Boolean, grounded: Boolean): AirState = when {
        !connected -> AirState.UNKNOWN
        grounded -> AirState.LANDED
        else -> AirState.NOT_LANDED
    }

    /** The pack to remember while the drone is landed, or null when it isn't (or reports nothing about its battery). */
    fun packSeen(t: Telemetry?): PackSeen? {
        if (air(t) != AirState.LANDED) return null
        val s = t!!.batterySerial?.takeIf { it.isNotBlank() }
        if (s == null && t.batteryPct == null) return null
        return PackSeen(s, t.batteryPct)
    }

    /**
     * The pack to keep for the swap after this telemetry sample: cleared while the drone is in the air, coming down or has
     * its motors running, taken at the first landed sample after that, and kept (not overwritten by the new pack) until the
     * next flight.
     */
    fun keepPack(prev: PackSeen?, t: Telemetry?): PackSeen? = when (air(t)) {
        AirState.FLYING, AirState.COMING_DOWN, AirState.MOTORS_ON -> null
        AirState.LANDED -> prev ?: packSeen(t)
        else -> prev
    }

    /**
     * Whether the connected pack is another one than [seen]: by serial number when both are known; otherwise true only when the
     * charge rose by [FRESH_RISE_PCT] or more. Null when it can't be told (no link, nothing reported, or no rise).
     */
    fun packChanged(seen: PackSeen?, t: Telemetry?): Boolean? {
        if (seen == null || t == null || !t.connected) return null
        val now = t.batterySerial?.takeIf { it.isNotBlank() }
        if (seen.serial != null && now != null) return seen.serial != now
        val a = seen.pct; val b = t.batteryPct
        return if (a != null && b != null && b >= a + FRESH_RISE_PCT) true else null
    }

    /**
     * The page to open on: in the air, step 1; coming down or motors running, step 2; landed (or a link lost after it was seen
     * landed), step 3 until another pack is connected, then step 4. A lost link with no landing seen opens step 2, which says
     * a lost link never means landed.
     */
    fun suggest(air: AirState, seen: PackSeen?, t: Telemetry?): SwapStep = when (air) {
        AirState.FLYING, AirState.NOT_LANDED -> SwapStep.RETURN
        AirState.COMING_DOWN, AirState.MOTORS_ON -> SwapStep.LAND
        AirState.UNKNOWN -> if (seen != null) SwapStep.SWAP else SwapStep.LAND
        AirState.LANDED -> if (packChanged(seen, t) == true) SwapStep.CHECK else SwapStep.SWAP
    }

    /** The counted spot saved most recently (0-based): the latest time, the higher spot on a tie. Null when nothing is counted. */
    fun lastCounted(progress: MissionProgress?): Int? =
        progress?.done?.entries?.filter { it.key in 0 until progress.total }?.maxWithOrNull(compareBy({ it.value }, { it.key }))?.key

    /** "Spot 84 counted last · 84 of 200 counted", or null when nothing is counted. */
    fun checkpointWords(progress: MissionProgress?): String? {
        val p = progress ?: return null
        val last = lastCounted(p) ?: return null
        val n = p.done.keys.count { it in 0 until p.total }
        return "Spot ${last + 1} counted last · $n of ${p.total} counted"
    }

    /** Step 1's lines: progress is already on the phone, and the return is the flight screen's own control. */
    fun returnLines(progress: MissionProgress?): List<String> = listOfNotNull(
        checkpointWords(progress)?.let { "Saved on the phone as each spot is counted: $it." } ?: "Nothing is counted on this mission yet.",
        "Return with the flight screen's own Home control. Nothing on this page flies the drone.",
        "Saving never holds up a return.",
    )

    /** "ending 1234": the last four characters of a battery serial number (the whole number when it is that short). */
    fun serialWords(serial: String): String = if (serial.length <= 4) serial else "ending " + serial.takeLast(4)

    /** The battery row: charge, and whether it is another pack than at landing. Low uses the app's own battery line. */
    fun packRow(seen: PackSeen?, t: Telemetry?): SwapRow {
        val pct = t?.batteryPct?.takeIf { t.connected }
            ?: return SwapRow("battery", "Battery", "Waiting for the drone", SwapTone.UNKNOWN)
        val now = t.batterySerial?.takeIf { it.isNotBlank() }
        if (pct <= FlightSafety.LOW_BATTERY || t.batteryLow || t.batteryCritical) return SwapRow("battery", "Battery", "$pct% · low", SwapTone.LOOK)
        val was = seen?.pct
        return when {
            seen?.serial != null && now != null && seen.serial == now -> SwapRow("battery", "Battery", "$pct% · same pack as at landing (${serialWords(now)})", SwapTone.LOOK)
            seen?.serial != null && now != null -> SwapRow("battery", "New pack", "$pct% · pack ${serialWords(now)}", SwapTone.OK)
            now != null -> SwapRow("battery", "Battery", "$pct% · pack ${serialWords(now)}", SwapTone.INFO)
            was != null && pct < was + FRESH_RISE_PCT -> SwapRow("battery", "Battery", "$pct% · not much higher than at landing ($was%)", SwapTone.LOOK)
            else -> SwapRow("battery", "Battery", "$pct% · the drone doesn't say which pack (not verified)", SwapTone.INFO)
        }
    }

    /**
     * The check page (step 4): battery, link, GPS, home point, the takeoff check, the mission file and the saved progress.
     * [home] is the home point the flight screen passes when it has no telemetry for this page. Rows only report; the
     * takeoff check and every lock are still made where they are today.
     */
    fun checkRows(
        seen: PackSeen?, t: Telemetry?, home: LatLon?, shift: TakeoffShift?, takeoff: TakeoffState, openKey: String?, progress: MissionProgress?,
    ): List<SwapRow> {
        val live = t != null && t.connected && t.stateFresh
        val link = when {
            t == null -> SwapRow("link", "Link", "Not shown on this screen", SwapTone.UNKNOWN)
            !t.connected -> SwapRow("link", "Link", "Not connected", SwapTone.UNKNOWN)
            !t.stateFresh -> SwapRow("link", "Link", "Connected · waiting for the drone's state", SwapTone.UNKNOWN)
            else -> SwapRow("link", "Link", "Connected", SwapTone.OK)
        }
        val gpsLevel = t?.gpsLevel?.takeIf { live }
        val gps = when {
            gpsLevel == null -> SwapRow("gps", "Position fix", "Unknown", SwapTone.UNKNOWN)
            else -> SwapRow("gps", "Position fix", "Level $gpsLevel of 5 · ${t.satellites?.let { "$it satellites" } ?: "satellites unknown"}",
                if (gpsLevel >= 3) SwapTone.OK else SwapTone.LOOK)
        }
        val homeRow = when {
            live && t!!.homeSet -> SwapRow("home", "Home point", "Recorded", SwapTone.OK)
            live -> SwapRow("home", "Home point", "Not recorded yet. Wait for GPS.", SwapTone.LOOK)
            t == null && home != null -> SwapRow("home", "Home point", "Recorded", SwapTone.OK)
            else -> SwapRow("home", "Home point", "Unknown", SwapTone.UNKNOWN)
        }
        val takeoffRow = when {
            shift == null -> SwapRow("takeoff", "Takeoff check", "Waits for the drone's home point", SwapTone.UNKNOWN)
            takeoff.choice == TakeoffChoice.OVERRIDE -> SwapRow("takeoff", "Takeoff check", "Overridden for this mission", SwapTone.LOOK)
            takeoff.choice == TakeoffChoice.FLY_TO_FIRST && takeoff.confirmed -> SwapRow("takeoff", "Takeoff check", "Matched by hand at spot 1", SwapTone.OK)
            takeoff.choice == TakeoffChoice.FLY_TO_FIRST -> SwapRow("takeoff", "Takeoff check", "Fly by hand to spot 1 first", SwapTone.LOOK)
            shift.needsDecision -> SwapRow("takeoff", "Takeoff check", "Takeoff moved · choose in the review", SwapTone.LOOK)
            else -> SwapRow("takeoff", "Takeoff check", "Matches the plan", SwapTone.OK)
        }
        val mission = when {
            progress == null -> SwapRow("mission", "Mission file", "No saved progress for this file", SwapTone.UNKNOWN)
            openKey != null && progress.key == openKey -> SwapRow("mission", "Mission file", "Same file as the saved progress", SwapTone.OK)
            else -> SwapRow("mission", "Mission file", "The saved progress is for another file", SwapTone.LOOK)
        }
        val checkpoint = checkpointWords(progress)?.let { SwapRow("checkpoint", "Saved progress", it, SwapTone.INFO) }
            ?: SwapRow("checkpoint", "Saved progress", "Nothing counted yet", SwapTone.UNKNOWN)
        return listOf(packRow(seen, t), link, gps, homeRow, takeoffRow, mission, checkpoint)
    }

    /**
     * The resume page: where the run would start with [overlap] counted spots flown again (0 to [MAX_OVERLAP], never before
     * spot 1), what is new, the gaps that stay open, and the safe start climb. Uses [MissionResume.plan], like every start.
     */
    fun preview(m: Mission, progress: MissionProgress?, overlap: Int): ResumePreview {
        val n = m.route.size
        if (n == 0) return ResumePreview(0, 0, null, "The plan has no spots", emptyList(), emptyList(), finished = true)
        if (progress?.finished == true) return ResumePreview(0, 0, null, "All $n spots counted",
            listOf("Nothing is left to resume. Start from spot… flies any part of it again."), emptyList(), finished = true)
        val resume = MissionResume.resumeFrom(progress).coerceIn(0, n - 1)
        val k = overlap.coerceIn(0, minOf(MAX_OVERLAP, resume))
        val from = resume - k
        val run = MissionResume.plan(m, from, progress)
        val repeat = if (k > 0) from until resume else null
        fun span(r: IntRange) = if (r.first == r.last) "spot ${r.first + 1}" else "spots ${r.first + 1}–${r.last + 1}"
        val lines = listOfNotNull(
            repeat?.let { "Re-fly ${span(it)} for overlap." },
            if (resume > 0) "New spots begin at ${resume + 1}." else null,
            repeat?.let { "Repeated spots don't add to the count." },
            Pack08.skippedWords(from, progress),
            if (run.then != null) "The safe start climb (spot 1) comes first." else null,
            "Takeoff stays its own step, and every leg keeps its review and hold.",
        )
        val done = progress?.done?.keys.orEmpty()
        val lo = (from - 1).coerceAtLeast(0)
        val hi = minOf(n - 1, maxOf(resume + 2, lo + 4), lo + 7)
        val strip = (lo..hi).map { i ->
            i to when {
                repeat != null && i in repeat -> SpotMark.REPEAT
                i == resume -> SpotMark.NEXT
                i > resume -> SpotMark.LATER
                i in done -> SpotMark.DONE
                else -> SpotMark.OPEN
            }
        }
        val head = if (from == 0 && done.isEmpty()) "Start at spot 1" else "Restart at spot ${from + 1}"
        return ResumePreview(from, resume, repeat, head, lines, strip, finished = false)
    }

    /** The coverage review: counted spots, gaps (not counted, before the furthest counted spot) and spots still to fly. */
    fun coverage(total: Int, progress: MissionProgress?): CoverageView {
        if (total <= 0) return CoverageView(0, 0, emptyList(), emptyList(), "The plan has no spots")
        val done = progress?.done?.keys.orEmpty().filter { it in 0 until total }.toSet()
        val furthest = done.maxOrNull() ?: -1
        fun mark(i: Int) = when { i in done -> CoverMark.COUNTED; i < furthest -> CoverMark.GAP; else -> CoverMark.LEFT }
        val runs = ArrayList<Pair<IntRange, CoverMark>>()
        var start = 0
        for (i in 1..total) if (i == total || mark(i) != mark(start)) { runs += (start until i) to mark(start); start = i }
        val gaps = runs.filter { it.second == CoverMark.GAP }.map { it.first }
        val head = "${done.size} of $total spots counted" + when (gaps.size) { 0 -> ""; 1 -> " · 1 gap"; else -> " · ${gaps.size} gaps" }
        return CoverageView(done.size, total, runs, gaps, head)
    }

    /** "Spot 38" or "Spots 38–40" (1-based) for a gap. */
    fun gapWords(r: IntRange): String = if (r.first == r.last) "Spot ${r.first + 1}" else "Spots ${r.first + 1}–${r.last + 1}"
}
