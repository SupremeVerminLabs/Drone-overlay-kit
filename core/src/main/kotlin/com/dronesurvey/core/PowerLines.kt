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
    /**
     * True when this crossing is planned under on an estimated lowest wire, which the pilot accepted with the planner's
     * bypass (docs/POWER_LINES.md, "Flying under: measured, or a deliberate bypass"). Missing or damaged = false. A bypass
     * is never read as clear: the review shows it in red and the flight log notes the stretch when it is flown.
     */
    val bypass: Boolean = false,
    /** Route indexes of the spots either side of the line on a planned under-pass; null = not in the file or out of range. */
    val underFromIndex: Int? = null,
    val underToIndex: Int? = null,
    /** True when flown under on lidar wire points the pilot treated as measured (planner 0.11.6+). Never with [bypass]. */
    val lidarMeasured: Boolean = false,
)

/**
 * How far a lowest wire's height can be trusted (docs/POWER_LINES.md): the pilot's own measurement, lidar wire points the
 * pilot chose to treat as measured, or an estimate. Ordered weakest first.
 */
enum class WireTrust(val json: String) {
    ESTIMATE("estimate"), LIDAR_MEASURED("lidar-measured"), MEASURED("measured");
}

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
    /** When [bottomSource] is "lidar": the survey and its year, if the file names them. */
    val lidarSurvey: String? = null,
    val lidarYear: Int? = null,
    /** The file's `bottomTrust` as written ("measured", "lidar-measured", "estimate", or anything else); null = not in the file. */
    val bottomTrustRaw: String? = null,
    /** Classified lidar wire points behind a lidar lowest wire, when the file gives the count. */
    val lidarPoints: Int? = null,
) {
    /**
     * How far the lowest wire can be trusted. Fails safe: an unknown `bottomTrust` or `bottomSource` is an estimate, a lidar
     * source is never more than lidar-measured, and the weaker of the two fields wins. Only a missing trust on a "manual" or
     * missing source (files from before the field existed) reads as measured.
     */
    val trust: WireTrust get() {
        val cap = when (bottomSource) { "manual", null -> WireTrust.MEASURED; "lidar" -> WireTrust.LIDAR_MEASURED; else -> WireTrust.ESTIMATE }
        val said = when (bottomTrustRaw) {
            null -> if (cap == WireTrust.MEASURED) WireTrust.MEASURED else WireTrust.ESTIMATE
            else -> WireTrust.entries.firstOrNull { it.json == bottomTrustRaw } ?: WireTrust.ESTIMATE
        }
        return minOf(said, cap)
    }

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
    fun read(v: Any?, routeSize: Int? = null): List<MissionPowerLine> {
        val list = v as? List<*> ?: return emptyList()
        return list.take(MAX_LINES).mapNotNull { line(it, routeSize) }
    }

    /**
     * Like [read], and also a note for the review when the file has a `powerLines` section that couldn't be read in full,
     * so the pilot never takes a damaged section for "no power lines".
     */
    fun readChecked(v: Any?, routeSize: Int? = null): Pair<List<MissionPowerLine>, String?> {
        if (v == null) return emptyList<MissionPowerLine>() to null
        val list = v as? List<*> ?: return emptyList<MissionPowerLine>() to DAMAGED
        val raw = list.take(MAX_LINES)
        val parsed = runCatching { raw.map { line(it, routeSize) } }.getOrNull() ?: return emptyList<MissionPowerLine>() to DAMAGED
        val lines = parsed.filterNotNull()
        // a crossing dropped from a line that did read (bad position, past the cap) is damage too, never a silent gap
        val crossingsLost = raw.zip(parsed).any { (r, l) ->
            val given = ((r as? Map<*, *>)?.get("crossings") as? List<*>)?.size ?: 0
            l != null && (given > MAX_CROSSINGS || l.crossings.size < given)
        }
        return lines to if (lines.size < raw.size || list.size > MAX_LINES || crossingsLost) DAMAGED else null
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
                    c.underFromIndex?.let { put("underFromIndex", it) }
                    c.underToIndex?.let { put("underToIndex", it) }
                    if (c.bypass) put("bypass", true)
                    if (c.lidarMeasured) put("lidarMeasured", true)
                }
            },
        ).apply {
            l.voltageKv?.let { put("voltageKv", it) }
            l.bubbleHalfWidthM?.let { put("bubbleHalfWidthM", it) }
            l.lidarSurvey?.let { put("lidarSurvey", it) }
            l.lidarYear?.let { put("lidarYear", it) }
            l.bottomTrustRaw?.let { put("bottomTrust", it) }
            l.lidarPoints?.let { put("lidarPoints", it) }
        }
    }

    private fun num(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() }
    private fun height(v: Any?): Double? = num(v)?.takeIf { it in 0.0..1000.0 }
    private fun msl(v: Any?): Double? = num(v)?.takeIf { it in -500.0..9000.0 }
    private fun index(v: Any?): Int? = num(v)?.takeIf { it == Math.floor(it) && it >= -1 && it < 100_000 }?.toInt()
    private fun str(v: Any?, max: Int): String? = (v as? String)?.trim()?.take(max)?.ifEmpty { null }

    /** The lowest wire's source as the contract names it; any other string reads as "estimate", never as measured. */
    private val BOTTOM_SOURCES = setOf("manual", "lidar", "estimate")

    private fun line(v: Any?, routeSize: Int?): MissionPowerLine? {
        val m = v as? Map<*, *> ?: return null
        val pts = (m["pts"] as? List<*>).orEmpty().take(MAX_POINTS).mapNotNull { p -> (p as? Map<*, *>)?.let { MissionFormat.position(it) } }
        if (pts.size < 2) return null
        val crossings = (m["crossings"] as? List<*>).orEmpty().take(MAX_CROSSINGS).mapNotNull { crossing(it, routeSize) }
        return MissionPowerLine(
            id = str(m["id"], 100) ?: "line",
            name = str(m["name"], 80) ?: "Power line",
            points = pts,
            topAglM = height(m["topAglM"]),
            topSource = str(m["topSource"], 30),
            bottomAglM = height(m["bottomAglM"]),
            bottomSource = str(m["bottomSource"], 30)?.let { if (it in BOTTOM_SOURCES) it else "estimate" },
            crossings = crossings,
            voltageKv = num(m["voltageKv"])?.takeIf { it > 0 && it < 2000 },
            bubbleHalfWidthM = num(m["bubbleHalfWidthM"])?.takeIf { it in 1.0..200.0 },
            lidarSurvey = str(m["lidarSurvey"], 80),
            lidarYear = num(m["lidarYear"])?.takeIf { it in 1990.0..2100.0 }?.toInt(),
            // a present but damaged value (not a string) is kept as "?" so it reads as an estimate, never as missing
            bottomTrustRaw = m["bottomTrust"]?.let { str(it, 30) ?: "?" },
            lidarPoints = num(m["lidarPoints"])?.takeIf { it >= 0 && it < 1e9 }?.toInt(),
        )
    }

    private fun crossing(v: Any?, routeSize: Int?): PowerLineCrossing? {
        val m = v as? Map<*, *> ?: return null
        val pos = MissionFormat.position(m) ?: return null
        // the under-pass's spots: both in the route (when its size is known) and in order, else neither
        fun inRoute(i: Int?) = i != null && (routeSize == null || i < routeSize)
        val uf = index(m["underFromIndex"]); val ut = index(m["underToIndex"])
        val underOk = inRoute(uf) && inRoute(ut) && uf!! <= ut!!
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
            bypass = m["bypass"] == true,
            lidarMeasured = m["lidarMeasured"] == true && m["bypass"] != true,
            underFromIndex = if (underOk) uf else null,
            underToIndex = if (underOk) ut else null,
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
        // every bypass first, in red: these stretches stand on an estimated wire height (with or without the file's flag)
        for (l in m.powerLines) for (c in l.crossings) if (onEstimate(l, c)) out += bypassLine(l, c)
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

    /** The word the pilot types on the phone to accept an under-pass that isn't on their own measurement (as in the planner). */
    const val ACCEPT_WORD = "BYPASS"

    /** A planned under-pass on an estimated lowest wire: the file's bypass flag, or an estimate whose flag is missing. */
    fun onEstimate(l: MissionPowerLine, c: PowerLineCrossing): Boolean =
        c.bypass || (c.plan == PowerLinePlan.UNDER && l.trust == WireTrust.ESTIMATE)

    /**
     * True when this crossing flies under a wire whose height isn't the pilot's own measurement (an estimate, a bypass,
     * lidar treated as measured, or a missing height). The phone asks for its own acceptance before such a route starts,
     * because a mission file can be passed on or reopened later and the planner's acceptance doesn't travel with it.
     */
    fun needsAcceptance(l: MissionPowerLine, c: PowerLineCrossing, olderPlanner: Boolean = false): Boolean =
        c.plan == PowerLinePlan.UNDER && (c.bypass || c.lidarMeasured || l.trust != WireTrust.MEASURED || l.bottomAglM == null || c.bottomMslM == null ||
            (olderPlanner && l.bottomSource in setOf("manual", null)))

    /** Also asks when the power line section is damaged, since a crossing that couldn't be read may be an under-pass. */
    fun needsAcceptance(m: Mission): Boolean = MissionPowerLines.DAMAGED in m.skipped ||
        m.powerLines.any { l -> l.crossings.any { needsAcceptance(l, it, olderPlanner(m.createdBy)) } }

    private val PLANNER_VERSION = Regex("""^DroneSurvey Planner (\d+)\.(\d+)\.(\d+)""")

    /**
     * True unless the file comes from planner 0.11.8 or later. Before 0.11.8 a typed lowest wire defaulted to "manual" (and
     * 0.11.6-0.11.7 wrote bottomTrust "measured" for it), so a guess reads as the pilot's own measurement: ask for those too.
     */
    fun olderPlanner(createdBy: String?): Boolean {
        val v = createdBy?.let { PLANNER_VERSION.find(it) }?.destructured?.toList()?.map { it.toInt() } ?: return true
        return v[0] == 0 && (v[1] < 11 || (v[1] == 11 && v[2] < 8))
    }

    const val ACCEPT_TEXT = "This route flies under a power line whose lowest wire wasn't measured by you. Wire height isn't known: sag in heat, wind and mapping errors. Tick and type $ACCEPT_WORD to accept it for this flight; it is asked again each time the mission is opened."

    /** "BYPASS: Spot 4 to 6 flies under Power line (12 kV) on an estimated wire height. ..." */
    fun bypassLine(l: MissionPowerLine, c: PowerLineCrossing): SurfaceLine {
        val a = c.underFromIndex ?: c.fromIndex
        val b = c.underToIndex ?: c.toIndex
        val leg = listOfNotNull(spot(a), spot(b)).takeIf { it.size == 2 }?.let { "${it[0].replaceFirstChar { ch -> ch.uppercase() }} to ${it[1]}" } ?: "The route"
        val head = if (c.bypass) "BYPASS" else "UNDER ON AN ESTIMATE"
        val flag = if (c.bypass) "" else " The file doesn't mark it as a bypass."
        return SurfaceLine("$head: $leg flies under ${l.name} on an estimated wire height.$flag Wire height isn't known: sag, wind and mapping errors.", SurfaceTone.DANGER)
    }

    /**
     * How the lowest wire's height was found, for the under line: "measured 30 ft up", "lidar estimate (CA_x, 2018), 31 ft
     * up, not measured". The lowest lidar wire point is only an upper bound on the lowest wire, so it never reads as measured.
     */
    fun bottomWords(l: MissionPowerLine, crossing: PowerLineCrossing? = null): String {
        val h = l.bottomAglM?.let { Units.ft(it) } ?: return "height unknown"
        return when {
            l.bottomSource == "lidar" -> {
                val hint = crossing?.lidarWire
                val src = listOfNotNull(
                    (l.lidarSurvey ?: hint?.source)?.removePrefix("USGS 3DEP lidar point cloud, "),
                    (l.lidarYear ?: hint?.year)?.toString(),
                ).joinToString(", ").ifEmpty { "survey not named" }
                if (l.trust == WireTrust.LIDAR_MEASURED) "lidar wire points treated as measured ($src${l.lidarPoints?.let { ", $it points" } ?: ""}), $h up"
                else "lidar estimate ($src), $h up, not measured"
            }
            l.trust == WireTrust.ESTIMATE -> "estimated $h up, not measured"
            else -> "measured $h up"
        }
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
                c.bypass -> SurfaceLine("${l.name}$leg: under by bypass, ${Units.ft(clear)} below an estimated lowest wire (${bottomWords(l, c)})", SurfaceTone.DANGER)
                onEstimate(l, c) -> SurfaceLine("${l.name}$leg: under an estimated lowest wire with no bypass in the file, ${Units.ft(clear)} below it (${bottomWords(l, c)})", SurfaceTone.DANGER)
                c.ok -> SurfaceLine("${l.name}$leg: under, ${Units.ft(clear)} below the lowest wire (${bottomWords(l, c)})", SurfaceTone.CAUTION)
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
        val down = if (raised != null) "from ${Units.ft(raised.bubbleBottomMslM!! - raised.groundM!!)} (under ${floorWords(l, raised)})" else "from the ground"
        return SurfaceLine("Keep-out bubble, ${l.name}: $side either side, $down $up. Wire heights aren't known from public data.", SurfaceTone.CAUTION)
    }

    /** Where a raised bubble floor's wire height came from: the pilot's measurement, or an estimate with their bypass. */
    private fun floorWords(l: MissionPowerLine, c: PowerLineCrossing): String = when {
        l.bottomSource == "lidar" && l.trust == WireTrust.LIDAR_MEASURED && !c.bypass -> "the lidar wire points, treated as measured"
        l.bottomSource == "lidar" -> if (c.bypass) "the lidar estimate of the lowest wire, bypassed" else "the lidar estimate of the lowest wire"
        l.trust == WireTrust.ESTIMATE -> if (c.bypass) "your estimate of the lowest wire, bypassed" else "your estimate of the lowest wire"
        else -> "your measured lowest wire"
    }

    /** "Lidar wire points (CA_x, 2018): lowest 31 ft. An estimate only ..." */
    fun lidarLine(h: LidarWireHint): SurfaceLine {
        val src = listOfNotNull(h.source?.removePrefix("USGS 3DEP lidar point cloud, "), h.year?.toString()).joinToString(", ").ifEmpty { "survey not named" }
        val what = when {
            h.lowestAglM != null && h.highestAglM != null -> "lowest ${Units.ft(h.lowestAglM)}, highest ${Units.ft(h.highestAglM)} above the ground"
            h.lowestAglM != null -> "lowest ${Units.ft(h.lowestAglM)} above the ground"
            h.highestAglM != null -> "highest ${Units.ft(h.highestAglM)} above the ground"
            else -> "none found"
        }
        return SurfaceLine("Lidar wire points ($src): $what. An estimate only: lidar often misses thin lower wires, wires sag lower in heat and lines change, so the real lowest wire can be lower.", SurfaceTone.UNKNOWN)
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

/**
 * The flight log lines for planned under-passes that stand on an estimated wire height (a bypass, docs/POWER_LINES.md).
 * Watching only: it decides when to note a stretch, it never commands the drone. A bypass stretch is due once per flight,
 * when the drone heads for one of its spots (the leg's target index is past the spot before the line and at most the spot
 * after it) or comes within the line's keep-out half-width + [NEAR_EXTRA_M] of the crossing, whichever happens first.
 */
object PowerLineBypassLog {
    const val NEAR_EXTRA_M = 10.0

    data class Due(val key: String, val text: String)

    /** Stable key of one crossing of one line, for "once per flight". */
    fun key(l: MissionPowerLine, i: Int): String = "${l.id}#$i"

    /**
     * The bypass stretches to note now that aren't in [logged]. [targetIndex]: the route index the running leg flies to,
     * when known. [clock]: "14:02:11".
     */
    fun due(m: Mission?, position: LatLon?, targetIndex: Int?, logged: Set<String>, clock: String): List<Due> {
        if (m == null) return emptyList()
        val out = ArrayList<Due>()
        for (l in m.powerLines) l.crossings.forEachIndexed { i, c ->
            val estimate = PowerLineReview.onEstimate(l, c)
            if (!estimate && !c.lidarMeasured) return@forEachIndexed
            val k = key(l, i)
            if (k in logged) return@forEachIndexed
            val from = c.underFromIndex
            val to = c.underToIndex
            val byLeg = targetIndex != null && from != null && to != null && targetIndex > from && targetIndex <= to
            val byPlace = position != null && Geo.distanceM(position, c.position) <= l.bubbleWidthM + NEAR_EXTRA_M
            if (!byLeg && !byPlace) return@forEachIndexed
            val where = position?.let { String.format(java.util.Locale.US, " at %.6f, %.6f", it.lat, it.lon) } ?: ""
            val stretch = if (from != null && to != null) " (spots ${spotNo(from)} to ${spotNo(to)})" else ""
            val how = when {
                c.bypass -> "on an estimated wire height (bypass)"
                estimate -> "on an estimated wire height (no bypass in the file)"
                else -> "on lidar wire points treated as measured (" + listOfNotNull(l.lidarSurvey?.removePrefix("USGS 3DEP lidar point cloud, ")?.take(60),
                    l.lidarYear?.toString(), l.lidarPoints?.let { "$it points" }).joinToString(", ").ifEmpty { "survey not named" } + ")"
            }
            out += Due(k, "$clock Under ${l.name.take(60)} $how$stretch$where")
        }
        return out
    }

    private fun spotNo(i: Int) = if (i < 0) "takeoff" else "${i + 1}"
}
