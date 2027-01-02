package com.dronesurvey.core

import java.util.Locale
import kotlin.math.floor
import kotlin.math.min

/*
 * Practice without a drone (Astra pack 13, round 3, frames 09-12). Three short exercises on a made-up site, then a review:
 *  1. the edge of the saved ground heights (what the height card says past it),
 *  2. a return at the right time (the battery warnings as the app words them, and the real 1 s hold),
 *  3. stopping an automated move (STOP is one tap).
 *
 * Everything here is simulated on the phone. It talks to no drone and sends nothing anywhere: no DJI call, no command, no
 * network. It is offered only while no real aircraft is linked (see [Practice.available]). The numbers it teaches come from the
 * app's own rules ([FlightSafety], [HomeBatteryGauge], [GroundHeight], [AutoSticks], [HoldGate]), so a change there changes the
 * lesson too. The simulated acknowledgements say nothing about how a real aircraft behaves.
 */

enum class PracticeScene { MAP_EDGE, RETURN, INTERRUPT, REVIEW, STOPPED }

/** Where the first exercise is: flying toward the edge, at the edge, looking at the limits, answered. */
enum class EdgePhase { FLYING, AT_EDGE, LIMITS }

/** Where the second exercise is: waiting for the pilot to hold Return home, then the simulated answer. */
enum class ReturnPhase { FLYING, ACKNOWLEDGED }

/** When the pilot held Return home, by the app's own battery warning at that moment ([FlightSafety.warnings]). */
enum class ReturnTiming(val label: String, val good: Boolean) {
    BEFORE_WARNING("before any battery warning", true),
    HEAD_BACK("at \"time to head back\"", true),
    LAND_NOW("late: at \"land or return home now\"", false),
}

/** What the pilot did, for the review. Kept on the phone only. */
data class PracticeResult(
    val terrainReviewed: Boolean = false,
    /** True when the first answer about the height card was right; null before an answer. */
    val terrainFirstTry: Boolean? = null,
    val returnBatteryPct: Int? = null,
    val returnTiming: ReturnTiming? = null,
    /** How long the Return home hold had to be held (the app's real hold time). */
    val holdMs: Long? = null,
    /** From the start of the automated move to the STOP tap, in practice time. */
    val stopReactionMs: Long? = null,
    val stopTaps: Int = 0,
    /** Automated moves that ran to the end without a STOP. */
    val missedMoves: Int = 0,
) {
    /** How many of the three exercises were finished. */
    val done: Int get() = listOf(terrainReviewed, returnBatteryPct != null, stopReactionMs != null).count { it }
}

/** One line of the review: what, how it went, and whether that is the habit to keep. */
data class PracticeRow(val label: String, val value: String, val good: Boolean)

/** The made-up site: a grid of ground-height cells, two of them with no heights (past the saved area). */
object PracticeSite {
    const val COLS = 5
    const val ROWS = 4
    const val CELL_M = 40.0
    /** (column, row) of the cells with no saved heights; column 0 is west, row 0 is north. */
    val MISSING: Set<Pair<Int, Int>> = setOf(4 to 0, 4 to 1)
    /** The row the drone flies along, west to east. */
    const val ROW = 1
    const val HOME_GROUND_M = 300.0
    /** A synthetic place for the maths only (open sea); never shown and never a real site. */
    val ORIGIN = LatLon(1.0, 1.0)

    /** Ground height of a cell, or null where nothing is saved. The ground rises gently to the east. */
    fun groundM(col: Int, row: Int): Double? =
        if (col !in 0 until COLS || row !in 0 until ROWS || (col to row) in MISSING) null else HOME_GROUND_M + col * 3.0 + row

    fun cellAt(eastM: Double): Int = floor(eastM / CELL_M).toInt()
}

object Practice {
    /** Practice time runs in frame steps no longer than this, so it pauses while the app is away instead of jumping ahead. */
    const val MAX_STEP_MS = 100L

    // ---- exercise 1: the edge of the saved heights ----
    const val EDGE_START_EAST_M = 110.0
    const val EDGE_SPEED_MS = 5.0
    /** Height above take-off during the exercises (about 118 ft). */
    const val HEIGHT_M = 36.0

    // ---- exercise 2: returning ----
    const val RETURN_START_PCT = 41
    /** Practice battery: one percent per this much practice time (far faster than a real battery). */
    const val DRAIN_MS_PER_PCT = 800L
    /** The practice battery stops falling here. */
    const val RETURN_FLOOR_PCT = 15
    /** How far out the drone is for the return exercise (about 640 ft). */
    const val RETURN_DISTANCE_M = 195.0

    // ---- exercise 3: stopping an automated move ----
    const val MOVE_MS = 12_000L

    /**
     * Whether practice may be offered or stay open: only with no real aircraft linked to this phone and this phone not
     * acting as a second phone (whose screen follows a drone on another phone). Demo mode alone doesn't matter.
     */
    fun available(realAircraftLinked: Boolean, secondPhoneActive: Boolean): Boolean = !realAircraftLinked && !secondPhoneActive

    const val UNAVAILABLE = "Practice is closed while a drone is linked. It never runs beside a real flight."

    /** The height card's title for [a], as the flying screen words it (FlightGaugesUi's ground card). */
    fun heightCardTitle(a: AboveGround): String = if (a.terrainKnown) "ABOVE GROUND" else "ABOVE TAKE-OFF"

    /** The question at the edge: which reading the height card gives now. Index of the right one is [EDGE_ANSWER]. */
    val EDGE_CHOICES = listOf(
        "Height above the ground under the drone",
        "Height above the take-off spot only: a hill or dip below isn't counted",
    )
    const val EDGE_ANSWER = 1

    /** Last practice, as kept on the phone: "<epoch ms>:<done>". */
    fun encodeLast(epochMs: Long, done: Int): String = "$epochMs:${done.coerceIn(0, 3)}"

    /** (epoch ms, done) from [encodeLast]; null for anything else. */
    fun decodeLast(s: String?): Pair<Long, Int>? {
        val parts = s?.split(':') ?: return null
        if (parts.size != 2) return null
        val at = parts[0].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val done = parts[1].toIntOrNull()?.takeIf { it in 0..3 } ?: return null
        return at to done
    }

    /** The review rows for [r]. */
    fun review(r: PracticeResult): List<PracticeRow> = listOf(
        PracticeRow("Found where the saved ground heights end",
            when { !r.terrainReviewed -> "Not done"; r.terrainFirstTry == true -> "Right first time"; else -> "Reviewed" },
            r.terrainReviewed && r.terrainFirstTry == true),
        PracticeRow("Held Return home",
            if (r.returnBatteryPct == null) "Not done"
            else "${r.returnBatteryPct}% · ${r.returnTiming?.label ?: ""} · held " + secs(r.holdMs ?: 0),
            r.returnTiming?.good == true),
        PracticeRow("Stopped the automated move",
            if (r.stopReactionMs == null) (if (r.missedMoves > 0) "Ran to the end" else "Not done")
            else "${r.stopTaps} tap · " + secs(r.stopReactionMs) + if (r.missedMoves > 0) " (after ${r.missedMoves} missed)" else "",
            r.stopReactionMs != null && r.missedMoves == 0),
        PracticeRow("Simulated response", "Practice only: no aircraft answered", true),
    )

    /** What the review says to remember: true of the real app, not of this practice. */
    val REMEMBER = listOf(
        "Past the saved ground heights the height card reads ABOVE TAKE-OFF, and photos there are logged as assuming level ground.",
        "Battery ${FlightSafety.LOW_BATTERY}%: time to head back. ${FlightSafety.CRITICAL_BATTERY}%: land or return home now. " +
            "DJI's own low-battery return can start by itself; the app shows it, it doesn't start it.",
        "Return home needs a ${secs(HoldGate().holdMs)} hold; letting go early sends nothing. STOP is one tap, and your remote's sticks or pause button also stop automation.",
        "A real request can fail or time out. Watch the aircraft itself. This practice can't show how a real aircraft behaves.",
    )

    private fun secs(ms: Long) = String.format(Locale.US, "%.1f s", ms / 1000.0)
}

/** What the practice screen shows for exercise 1 at one moment. */
data class EdgeView(val phase: EdgePhase, val eastM: Double, val cell: Int, val aboveGround: AboveGround?, val heightTitle: String?)

/** What the practice screen shows for exercise 2 at one moment: the app's own warning and home-battery gauge for the practice battery. */
data class ReturnView(val phase: ReturnPhase, val batteryPct: Int, val warning: Warning?, val gauge: HomeBattery?, val telemetry: Telemetry)

/**
 * One practice run. The screen calls [tick] every frame with a monotonic clock; practice time advances by at most
 * [Practice.MAX_STEP_MS] a step. Every action returns nothing to send: there is nothing to send.
 */
class PracticeRun(startMs: Long) {
    var scene: PracticeScene = PracticeScene.MAP_EDGE; private set
    var result = PracticeResult(); private set
    /** The scene STOP interrupted, for "start again". */
    var stoppedFrom: PracticeScene? = null; private set
    /** A short line for the pilot after an action, or null. */
    var note: String? = null; private set

    private var lastMs = startMs
    /** Practice time since the current scene began. */
    var sceneMs = 0L; private set

    var edgePhase = EdgePhase.FLYING; private set
    private var edgeEastM = Practice.EDGE_START_EAST_M
    /** The answer picked at the edge, or null. */
    var edgePick: Int? = null; private set

    var returnPhase = ReturnPhase.FLYING; private set
    private var heldAtPct: Int? = null

    /** Practice time when the current automated move began. */
    private var moveStartMs = 0L

    fun tick(nowMs: Long) {
        val dt = (nowMs - lastMs).coerceIn(0L, Practice.MAX_STEP_MS)
        lastMs = nowMs
        sceneMs += dt
        when (scene) {
            PracticeScene.MAP_EDGE -> if (edgePhase == EdgePhase.FLYING) {
                edgeEastM += Practice.EDGE_SPEED_MS * dt / 1000.0
                if (PracticeSite.groundM(PracticeSite.cellAt(edgeEastM), PracticeSite.ROW) == null) {
                    // the practice drone stops at the first cell with no heights
                    edgeEastM = PracticeSite.cellAt(edgeEastM) * PracticeSite.CELL_M + PracticeSite.CELL_M / 2
                    edgePhase = EdgePhase.AT_EDGE
                }
            }
            PracticeScene.INTERRUPT -> if (sceneMs - moveStartMs >= Practice.MOVE_MS) {
                result = result.copy(missedMoves = result.missedMoves + 1)
                note = "The move ran to the end without a STOP. It starts again: tap STOP while it runs."
                moveStartMs = sceneMs
            }
            else -> {}
        }
    }

    // ---- exercise 1 ----

    fun edge(): EdgeView {
        val cell = PracticeSite.cellAt(edgeEastM)
        val t = Telemetry(connected = true, stateFresh = true, model = DroneModel.DEMO, flying = true, heightM = Practice.HEIGHT_M)
        val a = AboveGroundGauge.of(t, 0.0, PracticeSite.HOME_GROUND_M, PracticeSite.groundM(cell, PracticeSite.ROW))
        return EdgeView(edgePhase, edgeEastM, cell, a, a?.let(Practice::heightCardTitle))
    }

    fun showLimits() {
        if (scene == PracticeScene.MAP_EDGE && edgePhase == EdgePhase.AT_EDGE) edgePhase = EdgePhase.LIMITS
    }

    /** The pilot's answer about the height card. A wrong one explains and waits for another. */
    fun answerEdge(choice: Int) {
        if (scene != PracticeScene.MAP_EDGE || edgePhase != EdgePhase.LIMITS) return
        edgePick = choice
        val first = result.terrainFirstTry ?: (choice == Practice.EDGE_ANSWER)
        result = result.copy(terrainFirstTry = first)
        if (choice == Practice.EDGE_ANSWER) {
            result = result.copy(terrainReviewed = true)
            next(PracticeScene.RETURN, "Right. Past the saved heights the card reads ABOVE TAKE-OFF: the ground below isn't known, so a hill ahead is closer than the number suggests.")
        } else note = "Not quite: with no saved heights here the app can't know the ground below. Look at the card's title again."
    }

    // ---- exercise 2 ----

    fun batteryPct(): Int = heldAtPct ?: (Practice.RETURN_START_PCT - (sceneMs / Practice.DRAIN_MS_PER_PCT).toInt()).coerceAtLeast(Practice.RETURN_FLOOR_PCT)

    fun returnView(): ReturnView {
        val home = PracticeSite.ORIGIN
        val t = Telemetry(connected = true, stateFresh = true, model = DroneModel.DEMO, flying = true, motorsOn = true,
            position = Geo.destination(home, 90.0, Practice.RETURN_DISTANCE_M), heightM = Practice.HEIGHT_M, home = home, homeSet = true,
            gpsLevel = 5, batteryPct = batteryPct(), uplinkPct = 90, downlinkPct = 90)
        val w = FlightSafety.warnings(t).firstOrNull { it.key == "battery" }
        return ReturnView(returnPhase, t.batteryPct!!, w, HomeBatteryGauge.of(t), t)
    }

    /** The Return home hold finished ([holdMs] is the gate's hold time). The answer is simulated; nothing is sent. */
    fun returnHeld(holdMs: Long) {
        if (scene != PracticeScene.RETURN || returnPhase != ReturnPhase.FLYING) return
        val v = returnView()
        val timing = when (v.warning?.severity) {
            Severity.DANGER -> ReturnTiming.LAND_NOW
            Severity.CAUTION -> ReturnTiming.HEAD_BACK
            else -> ReturnTiming.BEFORE_WARNING
        }
        heldAtPct = v.batteryPct
        returnPhase = ReturnPhase.ACKNOWLEDGED
        result = result.copy(returnBatteryPct = v.batteryPct, returnTiming = timing, holdMs = holdMs)
        note = "Simulated: return request acknowledged. Nothing was sent. On a real drone, check that it turns for home."
    }

    fun toInterrupt() {
        if (scene == PracticeScene.RETURN && returnPhase == ReturnPhase.ACKNOWLEDGED)
            next(PracticeScene.INTERRUPT, "An automated move is running. Stop it.")
    }

    // ---- exercise 3 ----

    /** 0..1 along the practice move. */
    fun moveProgress(): Float = if (scene != PracticeScene.INTERRUPT) 0f else min(1f, (sceneMs - moveStartMs).toFloat() / Practice.MOVE_MS)

    /** STOP: one tap. During the third exercise it is the answer; anywhere else it ends the practice at once. */
    fun stop() {
        when (scene) {
            PracticeScene.INTERRUPT -> {
                result = result.copy(stopTaps = result.stopTaps + 1, stopReactionMs = sceneMs - moveStartMs)
                next(PracticeScene.REVIEW, "Simulated halt confirmed. No real commands were sent.")
            }
            PracticeScene.MAP_EDGE, PracticeScene.RETURN -> {
                stoppedFrom = scene
                next(PracticeScene.STOPPED, "Simulated halt. Practice stopped; nothing was sent.")
            }
            else -> {}
        }
    }

    /** Back to the first exercise with a clean slate. */
    fun restart() {
        result = PracticeResult(); stoppedFrom = null; edgePick = null
        edgePhase = EdgePhase.FLYING; edgeEastM = Practice.EDGE_START_EAST_M
        returnPhase = ReturnPhase.FLYING; heldAtPct = null
        next(PracticeScene.MAP_EDGE, null)
    }

    private fun next(s: PracticeScene, line: String?) {
        scene = s; sceneMs = 0L; moveStartMs = 0L; note = line
    }
}
