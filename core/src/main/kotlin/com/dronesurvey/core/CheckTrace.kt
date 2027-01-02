package com.dronesurvey.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/*
 * Flight check's recordings (docs/FLIGHT_CHECK.md): a short run of positions the drone reported, what can be measured from it, a
 * 30 s replay of made-up data, and the recorder for a stretch the pilot flies by hand. Everything here only takes readings in.
 * Nothing holds a drone, and there is no function that gives anything back to send to one.
 */

/**
 * One reading. Places are metres east, north and up from the run's first reading, so no run holds where it was. Null is "not
 * reported", never zero.
 */
data class TraceSample(
    /** When it arrived, since the run began, on a clock that never goes back. */
    val atMs: Long,
    val eastM: Double?, val northM: Double?, val upM: Double?,
    /** The reading's own time, where its source gives one. DJI's don't, so a real run can't tell a repeat or a late one. */
    val sampleMs: Long? = null,
    /** Goes up by one each time the source went away and came back. */
    val source: Int = 0,
)

/** What a run shows. Null always means unknown, and [endWhy] and [heightWhy] say why. */
data class TraceMeasures(
    /** Readings used, without the repeats and the ones out of order. */
    val readings: Int,
    /** Level distance between the first and the last reading. */
    val endOffsetM: Double?, val endWhy: String?,
    /** The biggest height change from the first reading, up or down. */
    val peakHeightM: Double?, val heightWhy: String?,
    /** The longest time with no new reading, to the end of the run. */
    val largestGapMs: Long?,
    /** Null when the readings carry no time of their own. */
    val repeats: Int?, val outOfOrder: Int?,
    val restarts: Int,
) {
    companion object {
        /** The last reading must be this close to the end of the run to stand for where it ended. */
        const val END_FRESH_MS = SurveyClips.FRESH_MS

        fun of(samples: List<TraceSample>, durationMs: Long, complete: Boolean): TraceMeasures {
            val timed = samples.isNotEmpty() && samples.all { it.sampleMs != null }
            var repeats = 0; var late = 0
            val used = ArrayList<TraceSample>()
            var newest = Long.MIN_VALUE
            for (s in samples) {
                // a source that came back may start its own clock again
                if (used.isNotEmpty() && s.source != used.last().source) newest = Long.MIN_VALUE
                val own = s.sampleMs
                if (timed && own != null) {
                    if (own == newest) { repeats++; continue }
                    if (own < newest) { late++; continue }
                    newest = own
                }
                used += s
            }
            val first = used.firstOrNull(); val last = used.lastOrNull()
            val restarts = used.zipWithNext().count { (a, b) -> a.source != b.source }
            val gaps = used.zipWithNext { a, b -> b.atMs - a.atMs } + listOfNotNull(last?.let { durationMs - it.atMs })
            val same = when {
                used.size < 2 || first == null || last == null -> "Too few readings."
                // after a restart the drone may count its height, or its place, from somewhere else
                restarts > 0 -> "The source restarted."
                else -> null
            }
            val e0 = first?.eastM.ok(); val n0 = first?.northM.ok(); val u0 = first?.upM.ok()
            val e1 = last?.eastM.ok(); val n1 = last?.northM.ok()
            val endWhy = when {
                !complete -> "The run was interrupted."
                same != null -> same
                durationMs - last!!.atMs > END_FRESH_MS -> "The last reading was old."
                e0 == null || n0 == null -> "No position at the start."
                e1 == null || n1 == null -> "No position at the end."
                else -> null
            }
            val heightWhy = same ?: if (u0 == null) "No height at the start." else null
            return TraceMeasures(
                readings = used.size,
                endOffsetM = if (endWhy == null) hypot(e1!! - e0!!, n1!! - n0!!) else null, endWhy = endWhy,
                peakHeightM = if (heightWhy == null) used.mapNotNull { it.upM.ok() }.maxOf { abs(it - u0!!) } else null, heightWhy = heightWhy,
                largestGapMs = if (used.isEmpty()) null else gaps.maxOrNull(),
                repeats = if (timed) repeats else null, outOfOrder = if (timed) late else null,
                restarts = restarts,
            )
        }

        private fun Double?.ok(): Double? = this?.takeIf { it.isFinite() }
    }
}

/** Why a run ended before its time. */
enum class StopCause(val label: String) {
    PILOT("you stopped it"), LINK_LOST("the link was lost"), NOT_FLYING("the drone was no longer flying"),
    BY_ITSELF("the drone was moving by itself"), DRONE_CHANGED("another drone took over"),
    DRONE_LINKED("a real drone linked"), CLOSED("the screen closed"),
}

/** What is known of a photo in a run: the shutter's answer and the file are two different things. */
enum class PhotoSeen(val label: String) { NONE("None taken"), SHUTTER("Shutter answered, file not seen"), FILE("File seen") }

// ---------------------------------------------------------------------------------------------- the replay

enum class ReplayChapter(val label: String, val fromMs: Long) {
    HOVER("Hover", 0), FIRST("Out and back", 5_000), SECOND("Sideways and back", 12_000), CAMERA("Photo", 19_000), SETTLE("Settle", 25_000);

    companion object { fun at(ms: Long) = entries.last { ms >= it.fromMs } }
}

/**
 * The replay: 30 s of made-up readings on the phone's frame clock, for learning what a recording shows. It is its own fake
 * source. It knows no drone, place, remote or network, and the path is a drawing, not a flight plan: nothing in the app can fly it.
 */
class CheckReplay(startMs: Long) {
    private var lastTick = startMs
    private var nextAt = 0L
    private val out = ArrayList<TraceSample>()
    val samples: List<TraceSample> get() = out
    var elapsedMs = 0L; private set
    var cause: StopCause? = null; private set
    val complete: Boolean get() = elapsedMs >= TOTAL_MS
    val over: Boolean get() = complete || cause != null
    val chapter: ReplayChapter get() = ReplayChapter.at(elapsedMs)
    val photo: PhotoSeen get() = when { elapsedMs >= FILE_AT_MS -> PhotoSeen.FILE; elapsedMs >= SHUTTER_AT_MS -> PhotoSeen.SHUTTER; else -> PhotoSeen.NONE }

    init { emit() }

    fun tick(nowMs: Long) {
        val dt = (nowMs - lastTick).coerceIn(0L, Practice.MAX_STEP_MS)
        lastTick = nowMs
        if (over) return
        elapsedMs = (elapsedMs + dt).coerceAtMost(TOTAL_MS)
        emit()
    }

    /** Ends it now, in any chapter. What was shown until now stays. */
    fun stop(why: StopCause) { if (!over) cause = why }

    private fun emit() {
        while (nextAt <= elapsedMs) {
            val at = nextAt
            nextAt += STEP_MS
            // a few dropped readings, one sent twice and one that comes late, so the result shows how those look
            if (at in GAP_FROM_MS..GAP_TO_MS) continue
            out += reading(at, at)
            if (at == TWICE_AT_MS) out += reading(at, at)
            if (at == LATE_AT_MS) out += reading(at, at - 3 * STEP_MS)
        }
    }

    companion object {
        const val TOTAL_MS = 30_000L
        const val STEP_MS = 200L
        const val SHUTTER_AT_MS = 21_000L
        const val FILE_AT_MS = 22_400L
        private const val TWICE_AT_MS = 9_000L
        private const val LATE_AT_MS = 15_000L
        private const val GAP_FROM_MS = 26_200L
        private const val GAP_TO_MS = 26_600L
        const val OUT_M = 6.0

        private fun bump(ms: Long, from: ReplayChapter, to: ReplayChapter): Double =
            if (ms !in from.fromMs..to.fromMs) 0.0 else OUT_M * sin(PI * (ms - from.fromMs) / (to.fromMs - from.fromMs))

        /** The made-up reading of time [of], arriving at [at]. */
        private fun reading(at: Long, of: Long): TraceSample {
            val s = of / 1000.0
            return TraceSample(at, eastM = mm(0.011 * s + bump(of, ReplayChapter.SECOND, ReplayChapter.CAMERA)),
                northM = mm(-0.006 * s + bump(of, ReplayChapter.FIRST, ReplayChapter.SECOND)), upM = mm(0.2 * sin(s * 0.4)), sampleMs = of)
        }

        internal fun mm(v: Double) = Math.round(v * 1000) / 1000.0
    }
}

// ---------------------------------------------------------------------------------------------- flown by hand

/**
 * Notes down 30 s of what the drone already reports about its place and height while the pilot flies it by hand. It is fed with
 * readings and gives back nothing but the notes: no command, no target, no advice. Anything that isn't the pilot's own flying (the
 * app or the drone moving it, a landing, a lost link) ends it, and what was noted until then stays.
 */
class FlownRun(private val startMs: Long) {
    private val out = ArrayList<TraceSample>()
    val samples: List<TraceSample> get() = out
    var elapsedMs = 0L; private set
    var cause: StopCause? = null; private set
    val complete: Boolean get() = cause == null && elapsedMs >= TOTAL_MS
    val over: Boolean get() = complete || cause != null
    private var origin: LatLon? = null
    private var up0: Double? = null
    private var lastState: Long? = null
    private var lostSince: Long? = null
    private var source = 0

    /**
     * [stateAtMs]: when the flight controller last reported (the phone's clock since start-up). [byItself]: the app's automation is
     * or may be moving the drone. [sameDrone]: still the drone this run began on.
     */
    fun feed(t: Telemetry, stateAtMs: Long?, byItself: Boolean, sameDrone: Boolean, nowMs: Long) {
        if (over) return
        elapsedMs = (nowMs - startMs).coerceIn(0L, TOTAL_MS)
        if (!sameDrone) { cause = StopCause.DRONE_CHANGED; return }
        if (byItself) { cause = StopCause.BY_ITSELF; return }
        if (!t.connected || !t.stateFresh || stateAtMs == null) {
            val since = lostSince ?: nowMs.also { lostSince = it }
            if (nowMs - since >= LOST_MS || elapsedMs >= TOTAL_MS) cause = StopCause.LINK_LOST
            return
        }
        block(t, false)?.let { cause = if (!t.flying) StopCause.NOT_FLYING else StopCause.BY_ITSELF; return }
        if (lostSince != null) { if (out.isNotEmpty()) source++; lostSince = null }
        // the same report seen again isn't a new reading
        if (stateAtMs == lastState || out.size >= MAX_READINGS) return
        lastState = stateAtMs
        val p = t.position?.takeIf { it.valid }
        if (origin == null) origin = p
        val en = p?.let { Geo.toEastNorth(origin!!, it) }
        val h = t.heightM?.takeIf { it.isFinite() }
        if (up0 == null) up0 = h
        out += TraceSample(elapsedMs, en?.first?.let(CheckReplay::mm), en?.second?.let(CheckReplay::mm), h?.let { CheckReplay.mm(it - up0!!) }, source = source)
    }

    fun stop(why: StopCause = StopCause.PILOT) { if (!over) cause = why }

    companion object {
        const val TOTAL_MS = 30_000L
        /** A link gone this long ends the run; a shorter loss is a gap and a restart. */
        const val LOST_MS = 3_000L
        /** Far more than 30 s of reports, so a run always stays small. */
        const val MAX_READINGS = 3_000

        /** Why a hand-flown note can't be taken now, or null. */
        fun block(t: Telemetry, byItself: Boolean): String? = when {
            !t.connected -> "No drone is linked."
            !t.stateFresh -> "No live data from the drone."
            !t.flying -> "For a drone you already have in the air."
            byItself || t.goingHome || t.landing || t.landingConfirmationNeeded -> "The drone is moving by itself. This is for flying by hand."
            else -> null
        }
    }
}
