package com.dronesurvey.core

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * DJI fly zones (GEO) as the app shows them. DJI's firmware enforces every zone whatever the app does; this model only
 * decides what the pilot sees: the zones nearby, DJI's warnings, and which authorization zones they can unlock with their
 * own DJI account. Nothing here hides or lifts a restriction.
 */
enum class ZoneCategory(val label: String, val rank: Int) {
    RESTRICTED("Restricted zone", 0),
    AUTHORIZATION("Authorization zone", 1),
    ENHANCED_WARNING("Enhanced warning zone", 2),
    WARNING("Warning zone", 3),
    OTHER("Fly zone", 4);

    /** What the zone means for the pilot, in one line. */
    val meaning: String get() = when (this) {
        RESTRICTED -> "No flying. DJI won't let the drone take off or fly in."
        AUTHORIZATION -> "Locked until you unlock it with your DJI account (only if you're allowed to fly there)."
        ENHANCED_WARNING -> "DJI asks you to confirm before flying here. If takeoff is refused, confirm it in DJI Fly."
        WARNING -> "You can fly, but take care: DJI shows a warning here."
        OTHER -> "A DJI fly zone."
    }
}

sealed class ZoneArea {
    abstract val maxHeightM: Int?
    data class Circle(val center: LatLon, val radiusM: Double, override val maxHeightM: Int? = null) : ZoneArea()
    data class Polygon(val points: List<LatLon>, override val maxHeightM: Int? = null) : ZoneArea()
}

data class FlyZone(
    val id: Int,
    val name: String,
    val category: ZoneCategory,
    val center: LatLon,
    val radiusM: Double,
    /** DJI's detailed shapes; when empty the zone is the circle [center] / [radiusM]. */
    val areas: List<ZoneArea> = emptyList(),
    /** End of an unlock on this aircraft, as DJI gives it; null when not unlocked. */
    val unlockedUntil: String? = null,
) {
    val unlocked: Boolean get() = unlockedUntil != null
    /** Only authorization zones can be unlocked by the pilot, with their DJI account. */
    val canUnlock: Boolean get() = category == ZoneCategory.AUTHORIZATION && !unlocked
    /** The lowest height cap of any part of the zone, if DJI gives one (0 means no flying). */
    val heightLimitM: Int? get() = areas.mapNotNull { it.maxHeightM }.minOrNull()
    /** The shapes to draw: DJI's areas, or the plain circle. */
    val shapes: List<ZoneArea> get() = areas.ifEmpty { listOf(ZoneArea.Circle(center, radiusM)) }
}

/** Whether the pilot's DJI account can unlock authorization zones. */
enum class DjiAccount(val label: String) {
    NOT_SIGNED_IN("Not signed in to a DJI account"),
    NEEDS_AUTHORIZATION("Signed in, but DJI hasn't verified the account for unlocking yet"),
    SIGNED_IN("Signed in to your DJI account"),
    EXPIRED("DJI sign-in has expired"),
    UNKNOWN("DJI account status unknown");

    val canUnlock: Boolean get() = this == SIGNED_IN
}

enum class FlySafeLevel(val title: String) {
    TIP("DJI fly-zone tip"), WARNING("DJI fly-zone warning"), SERIOUS("DJI fly-zone alert"), RETURN_HOME("DJI fly-zone notice: return home")
}

/** One notice from DJI's FlySafe system, as the drone sends it. */
data class FlySafeAlert(
    val level: FlySafeLevel,
    val text: String,
    val heightLimitM: Int? = null,
    /** Seconds until DJI acts (for example lands the drone), for serious alerts. */
    val countdownS: Int? = null,
    val zoneNames: List<String> = emptyList(),
) {
    /** Same notice even as the countdown ticks, so acknowledging it once is enough. */
    val key: String get() = "$level|$text|${zoneNames.sorted()}"
    /** Warnings and above open a panel the pilot has to acknowledge; tips only go in the warnings list. */
    val needsAck: Boolean get() = level != FlySafeLevel.TIP

    fun summary(): String = buildString {
        append(text.trim())
        heightLimitM?.takeIf { it > 0 }?.let { append(" Height limit ").append(Units.ft(it.toDouble())).append('.') }
        countdownS?.takeIf { it > 0 }?.let { append(" DJI acts in ").append(it).append(" s.") }
    }
}

/** Turns DJI's notice into a sentence: its own description when it gives one, else its event name in plain words. */
fun flySafeText(description: String?, eventName: String?): String {
    description?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val e = eventName?.takeIf { it.isNotBlank() && it != "UNKNOWN" } ?: return "DJI sent a fly-zone notice without details."
    val words = e.lowercase().replace('_', ' ').replace("rth", "return home").replace("gps", "GPS").replace("geo", "GEO")
    return words.replaceFirstChar { it.uppercase() } + "."
}

/** What the screen knows about fly zones from the drone source: the zones nearby, the DJI account, and anything to say. */
data class ZoneInfo(
    val zones: List<FlyZone> = emptyList(),
    val account: DjiAccount = DjiAccount.UNKNOWN,
    /** False when DJI's SDK gives no fly-zone list for this drone (DJI still enforces the zones on the drone). */
    val supported: Boolean = true,
    val message: String? = null,
    val loading: Boolean = false,
    /** True for demo mode's pretend zones. */
    val demo: Boolean = false,
)

/** Remembers which FlySafe notices the pilot acknowledged, so a panel opens once per notice. The warning itself stays listed. */
class FlySafeAcks {
    private val acked = LinkedHashSet<String>()
    @Synchronized fun pending(alert: FlySafeAlert?): FlySafeAlert? = alert?.takeIf { it.needsAck && it.key !in acked }
    @Synchronized fun acknowledge(alert: FlySafeAlert) { acked += alert.key; while (acked.size > 50) acked.remove(acked.first()) }
}

object FlyZones {
    /** Metres from [p] to the nearest edge of the zone; 0 when inside it. */
    fun distanceM(p: LatLon, z: FlyZone): Double = z.shapes.minOf { areaDistanceM(p, it) }

    fun inside(p: LatLon, z: FlyZone): Boolean = distanceM(p, z) == 0.0

    fun areaDistanceM(p: LatLon, a: ZoneArea): Double = when (a) {
        is ZoneArea.Circle -> max(0.0, Geo.distanceM(p, a.center) - a.radiusM)
        is ZoneArea.Polygon -> polygonDistanceM(p, a.points)
    }

    /** Most serious first, then nearest. Without a position, by category then name. */
    fun sorted(zones: List<FlyZone>, p: LatLon?): List<FlyZone> =
        if (p == null || !p.valid) zones.sortedWith(compareBy({ it.category.rank }, { it.name }))
        else zones.sortedWith(compareBy({ it.category.rank }, { distanceM(p, it) }))

    /** "you're inside it", "130 ft away", "1.20 mi away". */
    fun distanceText(p: LatLon?, z: FlyZone): String {
        if (p == null || !p.valid) return "distance unknown"
        val d = distanceM(p, z)
        return if (d == 0.0) "you're inside it" else Units.distance(d) + " away"
    }

    /** The outline to draw for one shape: a circle becomes a [segments]-sided ring; a polygon is closed. */
    fun ring(a: ZoneArea, segments: Int = 48): List<LatLon> = when (a) {
        is ZoneArea.Circle -> (0..segments).map { i -> Geo.destination(a.center, 360.0 * (i % segments) / segments, a.radiusM) }
        is ZoneArea.Polygon -> if (a.points.isEmpty()) emptyList() else if (a.points.first() == a.points.last()) a.points else a.points + a.points.first()
    }

    private fun polygonDistanceM(p: LatLon, pts: List<LatLon>): Double {
        if (pts.size < 3) return pts.minOfOrNull { Geo.distanceM(p, it) } ?: Double.MAX_VALUE
        val local = pts.map { Geo.toEastNorth(p, it) }
        // ray cast from the point (at 0,0) to see whether it's inside
        var inside = false
        var j = local.size - 1
        for (i in local.indices) {
            val (xi, yi) = local[i]; val (xj, yj) = local[j]
            if ((yi > 0) != (yj > 0) && 0 < (xj - xi) * (0 - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        if (inside) return 0.0
        var best = Double.MAX_VALUE
        for (i in local.indices) {
            val a = local[i]; val b = local[(i + 1) % local.size]
            best = min(best, segmentDistance(a.first, a.second, b.first, b.second))
        }
        return best
    }

    /** Distance from (0,0) to the segment a-b, in the same units. */
    private fun segmentDistance(ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / len2
        val k = t.coerceIn(0.0, 1.0)
        return hypot(ax + k * dx, ay + k * dy)
    }
}
