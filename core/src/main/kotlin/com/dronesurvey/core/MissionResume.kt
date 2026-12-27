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
