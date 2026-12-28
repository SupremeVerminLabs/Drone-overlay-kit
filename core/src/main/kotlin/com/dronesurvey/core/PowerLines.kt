package com.dronesurvey.core

import java.util.Locale

/*
 * Power line crossings from the Windows planner (docs/POWER_LINES.md, top-level `powerLines`). The planner decides, line by
 * line, whether a mission flies over or under a line and adds its own spots for it; the app flies altM exactly as for any
 * other mission. This file only reads the optional section, words the review lines, and gives the synthetic view the
 * lines to draw. Anything damaged is left out, never a reason to refuse a mission.
 */

enum class PowerLinePlan(val json: String, val label: String) {
    OVER("over", "over"), UNDER("under", "under"), WARN("warn", "not planned");

    companion object { fun of(v: Any?): PowerLinePlan = entries.firstOrNull { it.json == v } ?: WARN }
}

/** One place a leg crosses the line. Heights are metres above sea level; [bottomMslM] null = the lowest wire is unknown. */
data class PowerLineCrossing(
    val position: LatLon,
    val fromIndex: Int?,
    val toIndex: Int?,
    val groundM: Double?,
    val topMslM: Double?,
    val bottomMslM: Double?,
    val plan: PowerLinePlan,
    val droneMslM: Double?,
    /** How far the drone is above the top (over, warn) or below the lowest wire (under), as planned. */
    val clearanceM: Double?,
    val ok: Boolean,
)

/** A power line or aerial cable the route crosses. [topAglM] and [bottomAglM] are above the ground; null = unknown. */
data class MissionPowerLine(
    val id: String,
    val name: String,
    val points: List<LatLon>,
    val topAglM: Double?,
    val topSource: String?,
    val bottomAglM: Double?,
    val bottomSource: String?,
    val crossings: List<PowerLineCrossing>,
)

object MissionPowerLines {
    const val MAX_LINES = 100
    const val MAX_POINTS = 200
    const val MAX_CROSSINGS = 50

    /** The file's `powerLines` value as lines; anything missing or damaged gives an empty list or is skipped. */
    fun read(v: Any?): List<MissionPowerLine> {
        val list = v as? List<*> ?: return emptyList()
        return list.take(MAX_LINES).mapNotNull { line(it) }
    }

    /**
     * Like [read], and also a note for the review when the file has a `powerLines` section that couldn't be read in full,
     * so the pilot never takes a damaged section for "no power lines".
     */
    fun readChecked(v: Any?): Pair<List<MissionPowerLine>, String?> {
        if (v == null) return emptyList<MissionPowerLine>() to null
        val list = v as? List<*> ?: return emptyList<MissionPowerLine>() to DAMAGED
        val lines = runCatching { read(list) }.getOrNull() ?: return emptyList<MissionPowerLine>() to DAMAGED
        val expected = minOf(list.size, MAX_LINES)
        return lines to if (lines.size < expected || list.size > MAX_LINES) DAMAGED else null
    }

    const val DAMAGED = "Power lines: part of the file's power line data couldn't be read, so crossings may be missing from this review and the fog view. Check the route against the planner."

    /** One line back as JSON values, in the contract's layout (so a mission written back keeps it). */
    fun write(l: MissionPowerLine): Map<String, Any?> {
        fun ll(p: LatLon) = linkedMapOf<String, Any?>("lat" to p.lat, "lon" to p.lon)
        return linkedMapOf(
            "id" to l.id, "name" to l.name, "pts" to l.points.map { ll(it) },
            "topAglM" to l.topAglM, "topSource" to l.topSource, "bottomAglM" to l.bottomAglM, "bottomSource" to l.bottomSource,
            "crossings" to l.crossings.map { c ->
                linkedMapOf<String, Any?>("lat" to c.position.lat, "lon" to c.position.lon, "fromIndex" to c.fromIndex, "toIndex" to c.toIndex,
                    "groundM" to c.groundM, "topMslM" to c.topMslM, "bottomMslM" to c.bottomMslM, "plan" to c.plan.json,
                    "droneMslM" to c.droneMslM, "clearanceM" to c.clearanceM, "ok" to c.ok)
            },
        )
    }

    private fun num(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun height(v: Any?): Double? = num(v)?.takeIf { it in 0.0..1000.0 }
    private fun msl(v: Any?): Double? = num(v)?.takeIf { it in -500.0..9000.0 }
    private fun index(v: Any?): Int? = num(v)?.takeIf { it == Math.floor(it) && it >= -1 && it < 100_000 }?.toInt()
    private fun str(v: Any?, max: Int): String? = (v as? String)?.trim()?.take(max)?.ifEmpty { null }

    private fun line(v: Any?): MissionPowerLine? {
        val m = v as? Map<*, *> ?: return null
        val pts = (m["pts"] as? List<*>).orEmpty().take(MAX_POINTS).mapNotNull { p -> (p as? Map<*, *>)?.let { MissionFormat.position(it) } }
        if (pts.size < 2) return null
        val crossings = (m["crossings"] as? List<*>).orEmpty().take(MAX_CROSSINGS).mapNotNull { crossing(it) }
        return MissionPowerLine(
            id = str(m["id"], 100) ?: "line",
            name = str(m["name"], 80) ?: "Power line",
            points = pts,
            topAglM = height(m["topAglM"]),
            topSource = str(m["topSource"], 30),
            bottomAglM = height(m["bottomAglM"]),
            bottomSource = str(m["bottomSource"], 30),
            crossings = crossings,
        )
    }

    private fun crossing(v: Any?): PowerLineCrossing? {
        val m = v as? Map<*, *> ?: return null
        val pos = MissionFormat.position(m) ?: return null
        return PowerLineCrossing(
            position = pos,
            fromIndex = index(m["fromIndex"]),
            toIndex = index(m["toIndex"]),
            groundM = msl(m["groundM"]),
            topMslM = msl(m["topMslM"]),
            bottomMslM = msl(m["bottomMslM"]),
            plan = PowerLinePlan.of(m["plan"]),
            droneMslM = msl(m["droneMslM"]),
            clearanceM = num(m["clearanceM"])?.takeIf { it in -1000.0..1000.0 },
            // only an explicit true counts: a missing or damaged value is never read as a clear crossing
            ok = m["ok"] == true,
        )
    }
}

/** The plain-English review lines for a mission's power line crossings (read only; the planner made every choice). */
object PowerLineReview {
    const val LIMITS_TEXT = "Line heights are from map data or the pilot's own measurement. Wires sag more in heat and under ice. Watch the drone at every crossing."

    fun lines(m: Mission): List<SurfaceLine> {
        if (m.powerLines.isEmpty()) return emptyList()
        val out = ArrayList<SurfaceLine>()
        val crossings = m.powerLines.sumOf { it.crossings.size }
        out += SurfaceLine("Power lines: the route crosses ${m.powerLines.size} line${if (m.powerLines.size == 1) "" else "s"}" +
            (if (crossings > 0) " at $crossings place${if (crossings == 1) "" else "s"}" else ""), SurfaceTone.INFO)
        for (l in m.powerLines) {
            if (l.crossings.isEmpty()) {
                out += SurfaceLine("${l.name}: near the route, no crossing listed", SurfaceTone.CAUTION)
                continue
            }
            for (c in l.crossings) out += crossingLine(l, c)
        }
        out += SurfaceLine(LIMITS_TEXT, SurfaceTone.CAUTION)
        return out
    }

    private fun spot(i: Int?): String? = when {
        i == null -> null
        i < 0 -> "takeoff"
        else -> "spot ${i + 1}"
    }

    fun crossingLine(l: MissionPowerLine, c: PowerLineCrossing): SurfaceLine {
        val leg = listOfNotNull(spot(c.fromIndex), spot(c.toIndex)).takeIf { it.size == 2 }?.let { " (${it[0]} to ${it[1]})" } ?: ""
        val clear = c.clearanceM
        return when (c.plan) {
            PowerLinePlan.OVER -> when {
                clear == null -> SurfaceLine("${l.name}$leg: over, clearance not given", SurfaceTone.UNKNOWN)
                c.ok -> SurfaceLine("${l.name}$leg: over, ${Units.ft(clear)} above the top" + topWords(l), SurfaceTone.INFO)
                else -> SurfaceLine("${l.name}$leg: over, only ${Units.ft(clear)} above the top" + topWords(l) + ". The planner didn't clear it.", SurfaceTone.CAUTION)
            }
            PowerLinePlan.UNDER -> when {
                c.bottomMslM == null || l.bottomAglM == null -> SurfaceLine("${l.name}$leg: under, but the lowest wire's height is missing", SurfaceTone.UNKNOWN)
                clear == null -> SurfaceLine("${l.name}$leg: under, clearance not given", SurfaceTone.UNKNOWN)
                c.ok -> SurfaceLine("${l.name}$leg: under, ${Units.ft(clear)} below the lowest wire (measured ${Units.ft(l.bottomAglM)} up)", SurfaceTone.CAUTION)
                else -> SurfaceLine("${l.name}$leg: under, only ${Units.ft(clear)} below the lowest wire. The planner didn't clear it.", SurfaceTone.CAUTION)
            }
            PowerLinePlan.WARN -> when {
                clear == null -> SurfaceLine("${l.name}$leg: crossing not planned; height unknown", SurfaceTone.UNKNOWN)
                c.ok -> SurfaceLine("${l.name}$leg: crossing not planned, ${Units.ft(clear)} above the top" + topWords(l), SurfaceTone.CAUTION)
                clear >= 0 -> SurfaceLine("${l.name}$leg: crossing not planned, only ${Units.ft(clear)} above the top" + topWords(l), SurfaceTone.CAUTION)
                else -> SurfaceLine("${l.name}$leg: crossing not planned, ${Units.ft(-clear)} below the top" + topWords(l), SurfaceTone.CAUTION)
            }
        }
    }

    private fun topWords(l: MissionPowerLine): String {
        val top = l.topAglM ?: return ""
        val src = when (l.topSource) {
            "manual" -> "your measurement"
            "osm-height" -> "map height"
            "osm-default" -> "assumed, no height in the map"
            "tower" -> "tower height"
            "faa" -> "FAA"
            "lidar" -> "lidar"
            null -> "source not given"
            else -> l.topSource
        }
        return String.format(Locale.US, " (top %s up, %s)", Units.ft(top), src)
    }
}
