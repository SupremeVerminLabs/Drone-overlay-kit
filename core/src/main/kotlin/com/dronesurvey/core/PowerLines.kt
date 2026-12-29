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
    /** Keep-out bubble's top and bottom here, metres above sea level (docs/POWER_LINES.md); null = not in the file. */
    val bubbleTopMslM: Double? = null,
    val bubbleBottomMslM: Double? = null,
    /** Lowest and highest classified lidar wire points near this crossing, display only; null = none in the file. */
    val lidarWire: LidarWireHint? = null,
)

/** Lidar wire points near a crossing (ASPRS classes 13 and 14), a planning hint only: never used as a height. */
data class LidarWireHint(val lowestAglM: Double?, val highestAglM: Double?, val points: Int?, val source: String?, val year: Int?)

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
    /** Highest voltage in kilovolts, when the file gives it. */
    val voltageKv: Double? = null,
    /** The keep-out bubble's half-width as the file gives it; null = not given (older files). */
    val bubbleHalfWidthM: Double? = null,
) {
    /** Half-width of the keep-out bubble either side of the line: the file's, else worked out from the voltage. */
    val bubbleWidthM: Double get() = bubbleHalfWidthM ?: PowerLineBubble.halfWidthM(voltageKv ?: PowerLineBubble.kvFromName(name), name)
}

/**
 * The keep-out bubble round a power line (docs/POWER_LINES.md, "Keep-out bubble"): wire spread + wind swing + GPS error +
 * compass margin near high voltage, either side of the mapped line. Public data never gives a wire's true height, so the
 * bubble reaches the ground unless the pilot measured the lowest wire. Same table as the planner's powerLineBubble.ts.
 */
object PowerLineBubble {
    /** Clearance above the top used when a file gives no bubble top (the planner's default obstacle clearance). */
    const val DEFAULT_CLEARANCE_M = 15.0
    const val UNKNOWN_KV_HALF_WIDTH_M = 32.0
    const val CABLE_HALF_WIDTH_M = 12.0
    private val CABLE_WORDS = Regex("(?i)\\b(cable|lift|gondola|tram|zip ?line|rope tow|t-bar|j-bar|platter|aerial)\\b")
    private val KV = Regex("(?i)(\\d+(?:\\.\\d+)?)\\s*kv")

    fun halfWidthM(kv: Double?, name: String = ""): Double = when {
        kv == null || !kv.isFinite() || kv <= 0 -> if (CABLE_WORDS.containsMatchIn(name)) CABLE_HALF_WIDTH_M else UNKNOWN_KV_HALF_WIDTH_M
        kv < 35 -> 12.5
        kv < 100 -> 21.0
        kv < 200 -> 25.0
        kv < 300 -> 32.0
        kv < 450 -> 38.0
        else -> 42.0
    }

    /** "Power line (115 kV)" gives 115; the highest number if several. */
    fun kvFromName(name: String): Double? = KV.findAll(name).mapNotNull { it.groupValues[1].toDoubleOrNull() }.filter { it > 0 && it < 2000 }.maxOrNull()
}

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
                    "droneMslM" to c.droneMslM, "clearanceM" to c.clearanceM, "ok" to c.ok).apply {
                    c.bubbleTopMslM?.let { put("bubbleTopMslM", it) }
                    c.bubbleBottomMslM?.let { put("bubbleBottomMslM", it) }
                    c.lidarWire?.let { h -> put("lidarWire", linkedMapOf("lowestAglM" to h.lowestAglM, "highestAglM" to h.highestAglM, "points" to h.points, "source" to h.source, "year" to h.year)) }
                }
            },
        ).apply {
            l.voltageKv?.let { put("voltageKv", it) }
            l.bubbleHalfWidthM?.let { put("bubbleHalfWidthM", it) }
        }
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
            voltageKv = num(m["voltageKv"])?.takeIf { it > 0 && it < 2000 },
            bubbleHalfWidthM = num(m["bubbleHalfWidthM"])?.takeIf { it in 1.0..200.0 },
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
            bubbleTopMslM = msl(m["bubbleTopMslM"]),
            bubbleBottomMslM = msl(m["bubbleBottomMslM"]),
            lidarWire = lidarWire(m["lidarWire"]),
        )
    }

    private fun lidarWire(v: Any?): LidarWireHint? {
        val m = v as? Map<*, *> ?: return null
        val h = LidarWireHint(height(m["lowestAglM"]), height(m["highestAglM"]), num(m["points"])?.takeIf { it >= 0 && it < 1e9 }?.toInt(),
            str(m["source"], 80), num(m["year"])?.takeIf { it in 1990.0..2100.0 }?.toInt())
        return h.takeIf { it.lowestAglM != null || it.highestAglM != null || it.points != null }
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
            out += bubbleLine(l)
            for (c in l.crossings) c.lidarWire?.let { out += lidarLine(it) }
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

    /** "Keep-out bubble, Power line (115 kV): 82 ft either side, from the ground up to 213 ft above it". */
    fun bubbleLine(l: MissionPowerLine): SurfaceLine {
        val side = Units.ft(l.bubbleWidthM)
        val c = l.crossings.firstOrNull { it.bubbleTopMslM != null && it.groundM != null }
        val up = when {
            c != null -> "up to ${Units.ft(c.bubbleTopMslM!! - c.groundM!!)} above the ground"
            l.topAglM != null -> "up to ${Units.ft(l.topAglM + PowerLineBubble.DEFAULT_CLEARANCE_M)} above the ground (top + ${Units.ft(PowerLineBubble.DEFAULT_CLEARANCE_M)})"
            else -> "up to above its top, whose height is unknown"
        }
        val raised = l.crossings.firstOrNull { it.plan == PowerLinePlan.UNDER && it.bubbleBottomMslM != null && it.groundM != null && it.bubbleBottomMslM - it.groundM > 0.5 }
        val down = if (raised != null) "from ${Units.ft(raised.bubbleBottomMslM!! - raised.groundM!!)} (under your measured lowest wire)" else "from the ground"
        return SurfaceLine("Keep-out bubble, ${l.name}: $side either side, $down $up. Wire heights aren't known from public data.", SurfaceTone.CAUTION)
    }

    /** "Lidar wire points (CA_x, 2018): lowest 31 ft. Hint only." */
    fun lidarLine(h: LidarWireHint): SurfaceLine {
        val src = listOfNotNull(h.source?.removePrefix("USGS 3DEP lidar point cloud, "), h.year?.toString()).joinToString(", ").ifEmpty { "survey not named" }
        val what = when {
            h.lowestAglM != null && h.highestAglM != null -> "lowest ${Units.ft(h.lowestAglM)}, highest ${Units.ft(h.highestAglM)} above the ground"
            h.lowestAglM != null -> "lowest ${Units.ft(h.lowestAglM)} above the ground"
            h.highestAglM != null -> "highest ${Units.ft(h.highestAglM)} above the ground"
            else -> "none found"
        }
        return SurfaceLine("Lidar wire points ($src): $what. Hint only: not used for planning; wires sag lower in heat and lines change.", SurfaceTone.UNKNOWN)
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
