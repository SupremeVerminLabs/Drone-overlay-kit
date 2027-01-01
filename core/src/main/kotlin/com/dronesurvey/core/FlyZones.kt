package com.dronesurvey.core

import java.util.Locale

/**
 * DJI fly zones (GEO / FlySafe) as the app shows them. Plain data, so it can be tested without DJI's SDK. DjiDrone fills
 * it from DJI's FlyZoneManager; the demo drone fills it with pretend zones.
 *
 * Rules this app keeps: zones and DJI's warnings are shown as DJI gives them, never hidden or switched off. An unlock is
 * only ever asked for by the pilot, for a zone DJI marks as one a pilot may unlock, signed in to their own DJI account
 * (DJI's own sign-in page; this app never sees the password). Restricted zones can't be unlocked from here.
 */
enum class ZoneCategory(val label: String, val severity: Severity) {
    RESTRICTED("Restricted zone", Severity.DANGER),
    AUTHORIZATION("Authorization zone", Severity.CAUTION),
    ENHANCED_WARNING("Enhanced warning zone", Severity.CAUTION),
    WARNING("Warning zone", Severity.INFO),
    UNKNOWN("Fly zone", Severity.INFO);

    /** What DJI's rules mean for the pilot, in one sentence. */
    val meaning: String get() = when (this) {
        RESTRICTED -> "The drone can't take off or fly in here. It can't be unlocked in an app; DJI handles special cases through its own unlock request."
        AUTHORIZATION -> "The drone won't take off or fly in here until the zone is unlocked with your DJI account."
        ENHANCED_WARNING -> "DJI asks you to confirm before flying here."
        WARNING -> "You can fly here, but take care: DJI flags it for a reason."
        UNKNOWN -> "DJI lists this zone without a category."
    }
}

/** One part of a zone: a circle or a polygon, with its own height limit if it has one (height-limit areas round airports). */
data class ZonePart(
    val center: LatLon? = null,
    val radiusM: Double = 0.0,
    val polygon: List<LatLon> = emptyList(),
    /** Height limit in metres for this part; null or 0 means none, the part is simply closed or open by its category. */
    val maxHeightM: Int? = null,
) {
    val isPolygon: Boolean get() = polygon.size >= 3

    /**
     * How far [p] is from this part's edge, in metres: 0 inside, measured to the nearest polygon side or to the circle.
     * Null when the part has no shape to measure from (no polygon and no circle), so nothing is made up.
     */
    fun distanceM(p: LatLon): Double? = when {
        isPolygon -> if (FlyZones.inPolygon(p, polygon)) 0.0 else FlyZones.distanceToOutlineM(p, polygon)
        center != null && radiusM > 0 -> (Geo.distanceM(center, p) - radiusM).coerceAtLeast(0.0)
        else -> null
    }
}

data class FlyZone(
    val id: Int,
    val name: String,
    val category: ZoneCategory,
    /** Why the zone is there, in words ("Airport", "Prison"), from DJI's reason code. */
    val reason: String = "",
    val center: LatLon? = null,
    val radiusM: Double = 0.0,
    val parts: List<ZonePart> = emptyList(),
    /** Set when DJI has the zone unlocked for this drone and account (start and end as DJI gives them). */
    val unlockedUntil: String? = null,
    /** DJI's own times the zone applies (temporary restrictions); blank when always. */
    val startTime: String = "",
    val endTime: String = "",
) {
    val unlocked: Boolean get() = unlockedUntil != null
    /** DJI lets a pilot unlock these two kinds with their account; the drone still checks with DJI. */
    val selfUnlockable: Boolean get() = category == ZoneCategory.AUTHORIZATION || category == ZoneCategory.ENHANCED_WARNING
    val lowestHeightLimitM: Int? get() = parts.mapNotNull { it.maxHeightM?.takeIf { h -> h > 0 } }.minOrNull()

    /** Whether a point is inside the zone, on the ground (ignores height limits). */
    fun contains(p: LatLon): Boolean {
        if (parts.isEmpty()) return center != null && radiusM > 0 && Geo.distanceM(center, p) <= radiusM
        return parts.any { part ->
            if (part.isPolygon) FlyZones.inPolygon(p, part.polygon)
            else part.center != null && part.radiusM > 0 && Geo.distanceM(part.center, p) <= part.radiusM
        }
    }

    /**
     * How far a point is from the zone's nearest edge, in metres: 0 inside. Measured to the actual polygon sides and circles
     * of every part (not a centre and radius guess). Null when DJI gave no shape to measure from: the screen then shows a dash.
     */
    fun distanceM(p: LatLon): Double? {
        if (parts.isEmpty()) return if (center != null && radiusM > 0) (Geo.distanceM(center, p) - radiusM).coerceAtLeast(0.0) else null
        return parts.mapNotNull { it.distanceM(p) }.minOrNull()
    }
}

/** What kind of message DJI sent: a tip, a warning, a serious warning (the drone is acting on a zone), or a return-home notice. */
enum class NoticeKind { TIP, WARNING, SERIOUS, RETURN_HOME }

/**
 * One FlySafe message from DJI. [event] is DJI's event name (kept so the app can explain it in plain words). [key] stays the
 * same while DJI repeats the same message, so an acknowledged message doesn't pop up again; a new one does.
 */
data class ZoneNotice(
    val kind: NoticeKind,
    val event: String,
    /** DJI's own description, shown as DJI wrote it. */
    val djiText: String,
    val heightLimitM: Int? = null,
    /** Seconds until the drone acts by itself (for example lands in a no-fly zone), when DJI gives a countdown. */
    val countdownSec: Int? = null,
    val zoneIds: List<Int> = emptyList(),
    /** When it last came in (ms, any clock); not part of [key]. DJI repeats a message while it still applies. */
    val receivedMs: Long = 0,
) {
    val key: String get() = "$kind/$event/${zoneIds.sorted().joinToString(",")}/${heightLimitM ?: ""}"
}

enum class DjiAccount(val label: String) {
    NOT_SIGNED_IN("Not signed in"),
    SIGNED_IN_NOT_AUTHORIZED("Signed in, not yet allowed to unlock"),
    SIGNED_IN("Signed in"),
    EXPIRED("Sign-in expired"),
    UNKNOWN("Unknown"),
    NOT_AVAILABLE("Not available in this build"),
}

/** A custom unlock licence stored on the drone (from DJI's unlock website), which the pilot can switch on or off. */
data class CustomUnlock(val id: Int, val name: String, val enabled: Boolean, val expired: Boolean, val start: String, val end: String)

/** Everything the screen shows about fly zones. */
data class FlyZoneView(
    /** False when this drone or build can't report zones (then the screen says so instead of showing an empty map). */
    val supported: Boolean = false,
    val zones: List<FlyZone> = emptyList(),
    /** Where the zone list was read for, and when (ms since 1970); zones are re-read when the drone moves far. */
    val loadedAt: LatLon? = null,
    val loadedMs: Long = 0,
    val loading: Boolean = false,
    val error: String? = null,
    val notices: List<ZoneNotice> = emptyList(),
    /** DJI's own summary of where the drone is (FlyZoneState), in words; null when clear or unknown. */
    val stateText: String? = null,
    val account: DjiAccount = DjiAccount.NOT_AVAILABLE,
    val accountName: String? = null,
    /** "Up to date", "Out of date"... for DJI's fly-zone database on the phone. */
    val database: String? = null,
    val customUnlockSupported: Boolean = false,
    val customUnlocks: List<CustomUnlock> = emptyList(),
    val demo: Boolean = false,
)

object FlyZones {
    /** Re-read the zone list when the drone is this far from where it was last read (DJI returns zones within 20 km). */
    const val RELOAD_DISTANCE_M = 5_000.0
    /** And at least this often while connected, so new temporary restrictions show. */
    const val RELOAD_EVERY_MS = 10 * 60_000L
    /** After a failed read (DJI's database still loading, no signal), try again this soon. */
    const val RETRY_AFTER_ERROR_MS = 60_000L

    /** A message DJI has stopped repeating for this long no longer stands: serious ones repeat every second or two. */
    fun noticeLifetimeMs(kind: NoticeKind): Long = when (kind) { NoticeKind.SERIOUS -> 15_000L; else -> 60_000L }

    /** Adds or refreshes [n] (same [ZoneNotice.key]) and drops messages DJI has stopped sending. Newest first. */
    fun merge(list: List<ZoneNotice>, n: ZoneNotice?, nowMs: Long): List<ZoneNotice> {
        val kept = list.filter { nowMs - it.receivedMs <= noticeLifetimeMs(it.kind) && (n == null || it.key != n.key) }
        return if (n == null) kept else listOf(n.copy(receivedMs = nowMs)) + kept.take(9)
    }

    fun needsReload(v: FlyZoneView, at: LatLon?, nowMs: Long): Boolean {
        if (!v.supported || v.loading || at == null || !at.valid) return false
        val last = v.loadedAt ?: return true
        if (v.error != null && nowMs - v.loadedMs > RETRY_AFTER_ERROR_MS) return true
        return Geo.distanceM(last, at) > RELOAD_DISTANCE_M || nowMs - v.loadedMs > RELOAD_EVERY_MS
    }

    /**
     * Messages the pilot must see in a panel and tap "I understand" on, like DJI Fly does. The rest show in the warning banner.
     * Tips that only say "you are near a warning zone" stay in the banner.
     */
    fun needsAcknowledgement(n: ZoneNotice): Boolean = when (n.kind) {
        NoticeKind.SERIOUS, NoticeKind.RETURN_HOME -> true
        NoticeKind.WARNING -> true
        NoticeKind.TIP -> n.event in setOf("TOUCH_NO_FLY_ZONE", "TOUCH_AUTHORIZATION_ZONE", "RTH_AFFECTED_AT_BOUNDARY_OF_GEO_ZONE",
            "AT_BOUNDARY_OF_CUSTOM_UNLOCK_ZONE", "TAKE_OFF_IN_HEIGHT_LIMIT_ZONE", "TAKE_OFF_IN_HEIGHT_LIMIT_ZONE_WITHOUT_GPS")
    }

    /** The first message that needs an "I understand" and hasn't had one: the most serious first. */
    fun nextToAcknowledge(v: FlyZoneView, acknowledged: Set<String>): ZoneNotice? =
        v.notices.filter { needsAcknowledgement(it) && it.key !in acknowledged }.minByOrNull { it.kind.rank() }

    private fun NoticeKind.rank() = when (this) { NoticeKind.SERIOUS -> 0; NoticeKind.RETURN_HOME -> 1; NoticeKind.WARNING -> 2; NoticeKind.TIP -> 3 }

    fun severity(n: ZoneNotice): Severity = when (n.kind) {
        NoticeKind.SERIOUS -> Severity.DANGER
        NoticeKind.RETURN_HOME, NoticeKind.WARNING -> if (n.event.startsWith("TAKE_OFF_FAILED")) Severity.DANGER else Severity.CAUTION
        NoticeKind.TIP -> if (needsAcknowledgement(n)) Severity.CAUTION else Severity.INFO
    }

    /** A plain-words headline for a DJI event, so the pilot knows what the drone is doing and why. */
    fun headline(n: ZoneNotice): String = when (n.event) {
        // serious warnings: the drone is acting on a zone right now
        "IN_NO_FLY_ZONE" -> "The drone is inside a no-fly zone" + (n.countdownSec?.let { " and will land by itself in $it s" } ?: "")
        "IN_LIMIT_HEIGHT_AREA" -> "Height limit here" + (n.heightLimitM?.let { ": ${feet(it)}" } ?: "")
        "IN_AUTHORIZATION_ZONE_WITHOUT_UNLOCKING" -> "The drone is in an authorization zone that isn't unlocked"
        "IN_UNLOCKED_AUTHORIZATION_ZONE" -> "Flying in an unlocked authorization zone"
        // warnings
        "TAKE_OFF_FAILED_IN_NO_FLY_ZONE" -> "Take-off blocked: the drone is in a no-fly zone"
        "TAKE_OFF_FAILED_IN_NO_FLY_ZONE_WITHOUT_GPS" -> "Take-off blocked: no GPS, and DJI can't rule out a no-fly zone"
        "TAKE_OFF_FAILED_WITHOUT_CUSTOM_UNLOCKING" -> "Take-off blocked: this spot needs a custom unlock"
        "TAKE_OFF_FAILED_IN_AUTHORIZED_AREA_WITHOUT_GPS_AND_UNLOCKING" -> "Take-off blocked: no GPS, and the zone isn't unlocked"
        "TAKE_OFF_FAILED_IN_AUTHORIZED_ZONE_WITHOUT_UNLOCKING" -> "Take-off blocked until this authorization zone is unlocked"
        "TAKE_OFF_FAILED_IN_AUTHORIZED_ZONE" -> "Take-off blocked in an authorization zone"
        "TAKE_OFF_FAILED_UNDER_LIMIT_AREA_WITH_GPS_ONCE" -> "Take-off blocked: inside a limited zone"
        "TAKE_OFF_IN_ENHANCED_WARNING_ZONE" -> "Taking off in an enhanced warning zone"
        "TAKE_OFF_NEAR_NO_FLY_ZONE" -> "A no-fly zone is close by"
        "LIMITED_RESTRICTIONS_NEARBY" -> "Fly-zone limits nearby"
        "AUTHORIZED_ZONE_WITHOUT_UNLOCKING_NEARBY" -> "An authorization zone nearby isn't unlocked"
        "AUTHORIZED_ZONE_AND_RESTRICTIONS_NEARBY" -> "Authorization and restricted zones nearby"
        "RESTRICTIONS_IN_LIMITED_FLY_ZONE_NEARBY" -> "Restricted zone nearby"
        "IN_AUTHORIZATION_ZONE" -> "The drone is in an authorization zone"
        // tips
        "TAKE_OFF_IN_HEIGHT_LIMIT_ZONE" -> "Height limit where you're taking off" + (n.heightLimitM?.let { ": ${feet(it)}" } ?: "")
        "TAKE_OFF_IN_HEIGHT_LIMIT_ZONE_WITHOUT_GPS" -> "No GPS: DJI limits the height until it knows where the drone is"
        "TAKE_OFF_IN_WARNING_AREA" -> "Taking off in a warning zone"
        "TOUCH_NO_FLY_ZONE" -> "Stopped at the edge of a no-fly zone"
        "TOUCH_AUTHORIZATION_ZONE" -> "Stopped at the edge of an authorization zone"
        "REACH_MAXIMUM_FLIGHT_HEIGHT" -> "Highest the drone may fly here" + (n.heightLimitM?.let { ": ${feet(it)}" } ?: "")
        "RTH_AFFECTED_AT_BOUNDARY_OF_GEO_ZONE" -> "Return home is held up at a fly-zone edge"
        "AT_BOUNDARY_OF_CUSTOM_UNLOCK_ZONE" -> "At the edge of your custom unlock area"
        // return home
        "NEAR_NO_FLY_ZONE" -> "Return home passes near a no-fly zone"
        "CROSS_NO_FLY_ZONE" -> "Return home would cross a no-fly zone"
        else -> when (n.kind) {
            NoticeKind.SERIOUS -> "DJI fly-zone alert"
            NoticeKind.WARNING -> "DJI fly-zone warning"
            NoticeKind.RETURN_HOME -> "Return home and fly zones"
            NoticeKind.TIP -> "DJI fly-zone note"
        }
    }

    /** What the pilot can do about it. Never suggests getting round a limit, only DJI's own ways (unlock, fly elsewhere). */
    fun advice(n: ZoneNotice, zones: List<FlyZone>): String {
        val related = zones.filter { it.id in n.zoneIds }
        val unlockable = related.any { it.selfUnlockable && !it.unlocked }
        return when {
            n.event == "IN_NO_FLY_ZONE" -> "Let it land, or fly out of the zone with the sticks if the drone still lets you. Don't fight it."
            n.event.contains("WITHOUT_GPS") -> "Wait outside for a GPS lock (the drone needs it to know which zone it's in), then try again."
            n.event == "TAKE_OFF_FAILED_WITHOUT_CUSTOM_UNLOCKING" -> "Custom unlocks come from DJI's unlock website. Once DJI approves one, load it in Fly zones › Custom unlocks."
            n.event == "TAKE_OFF_FAILED_IN_NO_FLY_ZONE" || n.event == "TOUCH_NO_FLY_ZONE" || n.event == "CROSS_NO_FLY_ZONE" ->
                "This kind of zone can't be unlocked from an app. Fly somewhere else, or ask DJI through its own unlock request."
            unlockable || n.event.contains("AUTHORIZ") -> "If you're allowed to fly here, unlock the zone with your DJI account in Fly zones."
            n.event == "RTH_AFFECTED_AT_BOUNDARY_OF_GEO_ZONE" || n.kind == NoticeKind.RETURN_HOME -> "Watch the drone: fly it round the zone with the sticks if it stops."
            n.heightLimitM != null -> "The drone won't climb above this here."
            else -> "Check the map for the zone and keep clear of it."
        }
    }

    /**
     * Added to the Take off confirm when a zone is involved, so a refusal never comes as a surprise.
     * [at] is the drone's position on the ground.
     */
    fun takeoffNote(v: FlyZoneView, at: LatLon?): String? {
        if (at == null || !at.valid) return null
        val inside = v.zones.filter { it.contains(at) }
        val restricted = inside.firstOrNull { it.category == ZoneCategory.RESTRICTED }
        val locked = inside.firstOrNull { it.category == ZoneCategory.AUTHORIZATION && !it.unlocked }
        val height = inside.mapNotNull { it.lowestHeightLimitM }.minOrNull()
        return when {
            restricted != null -> "DJI lists this spot inside a restricted zone (${restricted.name}). The drone will most likely refuse to take off."
            locked != null -> "This spot is inside ${locked.name}, an authorization zone that isn't unlocked. The drone will refuse to take off until it's unlocked in Fly zones."
            height != null -> "DJI limits the height here to ${feet(height)}."
            inside.any { it.category == ZoneCategory.ENHANCED_WARNING } -> "This spot is in an enhanced warning zone. DJI may ask you to confirm before flying."
            else -> null
        }
    }

    /**
     * When the drone refuses a command, add what DJI's fly zones say about it, so the pilot isn't left guessing.
     */
    fun explainRefusal(v: FlyZoneView, at: LatLon?): String? {
        val n = v.notices.firstOrNull { it.kind == NoticeKind.SERIOUS || it.event.startsWith("TAKE_OFF_FAILED") || it.kind == NoticeKind.RETURN_HOME }
        if (n != null) return headline(n) + ". " + advice(n, v.zones)
        return takeoffNote(v, at)
    }

    /** Banner lines for every standing DJI message (acknowledged ones stay in the banner while DJI still sends them). */
    fun warnings(v: FlyZoneView): List<Warning> {
        val w = v.notices.distinctBy { it.key }.map { n ->
            val dji = n.djiText.trim().takeIf { it.isNotEmpty() && !it.equals(headline(n), ignoreCase = true) }
            Warning("zone:" + n.key, severity(n), "Fly zone: " + headline(n) + (dji?.let { ". DJI: $it" } ?: "") + ".")
        }
        if (w.isNotEmpty()) return w
        return v.stateText?.let { listOf(Warning("zone:state", Severity.INFO, "Fly zone: $it. Open Menu › Layers › Fly zones for details.")) } ?: emptyList()
    }

    /** Text for FlyZoneState values, DJI's own running summary of where the drone stands. */
    fun stateText(state: String?): String? = when (state) {
        null, "CLEAR", "UNKNOWN" -> null
        "NEAR_RESTRICTED_ZONE" -> "Near a restricted zone"
        "IN_WARNING_ZONE_WITH_HEIGHT_LIMITATION", "PHONE_IN_WARNING_ZONE_WITH_HEIGHT_LIMITATION", "SUSPECTED_IN_WARNING_ZONE_WITH_HEIGHT_LIMITATION" -> "In a zone with a height limit"
        "IN_WARNING_ZONE" -> "In a warning zone"
        "IN_RESTRICTED_ZONE", "PHONE_IN_RESTRICTED_ZONE", "SUSPECTED_IN_RESTRICTED_ZONE" -> "In a restricted zone"
        "IN_ENHANCE_WARNING_ZONE" -> "In an enhanced warning zone"
        "IN_AUTHORIZED_ZONE_WITH_LICENSE", "FLY_TOUCH_AUTHORIZE_HAS_LICENSE" -> "In an unlocked authorization zone"
        "IN_AUTHORIZED_ZONE", "SUSPECTED_IN_AUTHORIZED_ZONE" -> "In an authorization zone"
        "NEAR_HEIGHT_LIMITED_ZONE" -> "Near a height-limit zone"
        "NEAR_AUTHORIZED_ZONE_WITH_LICENSE" -> "Near an unlocked authorization zone"
        "NEAR_AUTHORIZED_ZONE" -> "Near an authorization zone"
        "NEAR_MULTIPLE_TYPE_FLY_ZONE" -> "Near several fly zones"
        "OUTSIDE_SPECIAL_UNLOCK_ZONE" -> "Outside your custom unlock area"
        else -> state.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /** DJI's reason code as words. */
    fun reasonText(reason: String?): String = when (reason) {
        null, "UNKNOWN" -> ""
        "AIRPORT", "COMMERCIAL_AIRPORTS" -> "Airport"
        "PRIVATE_COMMERCIAL_AIRPORTS" -> "Private airport"
        "RECREATIONAL_AIRPORTS" -> "Small airfield"
        "UNPAVED_AIRPORT" -> "Unpaved airstrip"
        "HELIPORT" -> "Heliport"
        "MILITARY" -> "Military"
        "NATIONAL_PARKS" -> "National park"
        "NOAA" -> "NOAA marine protected area"
        "POWER_PLANT" -> "Power plant"
        "PRISON" -> "Prison"
        "SCHOOL" -> "School"
        "STADIUM" -> "Stadium"
        "PROHIBITED_SPECIAL_USE" -> "Prohibited airspace"
        "RESTRICTED_SPECIAL_USE" -> "Restricted airspace"
        "TEMPORARY_FLIGHT_RESTRICTIONS" -> "Temporary flight restriction"
        "CLASS_B_AIR_SPACE" -> "Class B airspace"
        "CLASS_C_AIR_SPACE" -> "Class C airspace"
        "CLASS_D_AIR_SPACE" -> "Class D airspace"
        "CLASS_E_AIR_SPACE" -> "Class E airspace"
        "SPECIAL", "PARCEL" -> "Special zone"
        else -> reason.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    /** The pilot's own statement before an unlock, as DJI Fly asks for it. The pilot taps it; the app never does. */
    fun unlockStatement(z: FlyZone): String =
        "I'm unlocking ${z.name} (${z.category.label.lowercase(Locale.US)}${if (z.reason.isNotBlank()) ", " + z.reason.lowercase(Locale.US) else ""}). " +
            "I confirm I'm allowed to fly here and take responsibility for this flight under the rules that apply to me. " +
            "The unlock is recorded with DJI under my DJI account and this drone's serial number."

    fun feet(m: Int): String = String.format(Locale.US, "%.0f ft (%d m)", m * 3.28084, m)

    fun inPolygon(p: LatLon, poly: List<LatLon>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside
            j = i
        }
        return inside
    }

    /** Shortest distance in metres from [p] to the sides of the closed outline [poly] (on a flat local plane round [p]). */
    fun distanceToOutlineM(p: LatLon, poly: List<LatLon>): Double {
        if (poly.isEmpty()) return Double.NaN
        val pts = poly.map { Geo.toEastNorth(p, it) }
        var best = Double.MAX_VALUE
        for (i in pts.indices) {
            val (ax, ay) = pts[i]; val (bx, by) = pts[(i + 1) % pts.size]
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            // the closest point on side a-b to p, which is the origin of this local plane
            val t = if (len2 <= 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / len2
            val k = t.coerceIn(0.0, 1.0)
            val cx = ax + k * dx; val cy = ay + k * dy
            best = minOf(best, kotlin.math.sqrt(cx * cx + cy * cy))
        }
        return best
    }

    fun centroid(poly: List<LatLon>): LatLon = LatLon(poly.sumOf { it.lat } / poly.size, poly.sumOf { it.lon } / poly.size)

    /** Circle outline as a polygon for the map, [n] points. */
    fun circle(c: LatLon, radiusM: Double, n: Int = 48): List<LatLon> =
        (0 until n).map { i -> val a = 2 * Math.PI * i / n; Geo.fromEastNorth(c, radiusM * kotlin.math.sin(a), radiusM * kotlin.math.cos(a)) }

    /** Pretend zones round [center] for demo mode, clearly named as demo, so the zone screens can be tried on the ground. */
    fun demoZones(center: LatLon): List<FlyZone> {
        fun at(e: Double, n: Double) = Geo.fromEastNorth(center, e, n)
        return listOf(
            FlyZone(900001, "Demo airfield (pretend)", ZoneCategory.AUTHORIZATION, "Small airfield", at(600.0, 400.0), 350.0),
            FlyZone(900002, "Demo prison (pretend)", ZoneCategory.RESTRICTED, "Prison", at(-700.0, -300.0), 250.0),
            FlyZone(900003, "Demo stadium (pretend)", ZoneCategory.WARNING, "Stadium", at(-250.0, 650.0), 200.0),
            FlyZone(900004, "Demo heliport (pretend)", ZoneCategory.ENHANCED_WARNING, "Heliport", null, 0.0,
                parts = listOf(ZonePart(polygon = listOf(at(250.0, -500.0), at(550.0, -500.0), at(550.0, -250.0), at(250.0, -250.0)), maxHeightM = 60))),
        )
    }
}
