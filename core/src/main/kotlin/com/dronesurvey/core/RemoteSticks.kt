package com.dronesurvey.core

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Second phone sticks (docs/COMPANION.md, "Second phone sticks"): the second phone sends its two on-screen sticks' positions
 * 10 times a second, and the main phone flies them through [AutoStickGuard] as [Motion.Remote], so the pilot's hold, the
 * 5 second warning, the remote's sticks, STOP, the speed and height limits and every lockout apply as for on-screen sticks.
 * On top of those: the stick link's quality ([RemoteStickLink.quality]) must stay at [HANDBACK_PCT] or more, or control goes
 * straight back to the remote, and [limit] keeps the drone off fresh obstacle readings, out past the home fence and out of
 * mapped power line bubbles.
 *
 * Pure rules, no Android. Since Dec 31 (8798975b) there is no separate real-flight setting: once the pilot lets the second
 * phone ask and holds to hand over, these sticks fly a real drone in the air too. Untested in real flight.
 */
object RemoteSticks {
    /** The second phone sends a stick frame this often, centred or not, from its ask until the session ends. */
    const val SEND_MS = 100L
    /** The quality window. */
    const val WINDOW_MS = 2_000L
    /** A frame that took longer than this to arrive counts as lost: old stick positions are worse than none. */
    const val LATE_MS = 250L
    /** No frame for this long: the link reads 0 %, whatever came before. */
    const val SILENT_MS = 500L
    /** Below this, control goes back to the remote at once; the same is needed to start. */
    const val HANDBACK_PCT = 85
    /** Both sticks centred for this long: the session brakes and hands back (longer than on-screen sticks: a co-pilot frames shots). */
    const val IDLE_MS = 60_000L
    /** How far from home the sticks may take the drone (matches the app's "far from home" warning). */
    const val FENCE_M = FlightSafety.FAR_M
    /** A fresh obstacle reading this close in the direction of travel stops horizontal motion that way. */
    const val OBSTACLE_STOP_M = 5.0
    /** Closer than this, horizontal speed is capped at [SLOW_MS]. */
    const val OBSTACLE_SLOW_M = 10.0
    const val SLOW_MS = 1.0
    /** Extra room past a mapped power line's keep-out bubble before moves toward it stop. */
    const val WIRE_MARGIN_M = 10.0

    /** One frame from the second phone: positions -1 to 1, its own sequence number and its wall clock when sent. */
    data class Frame(val seq: Long, val sentMs: Long, val sticks: StickPositions)

    fun frame(m: Map<String, Any?>): Frame? {
        val seq = Msg.num(m, "seq")?.toLong() ?: return null
        val ms = Msg.num(m, "ms")?.toLong() ?: return null
        fun axis(k: String): Double? = Msg.num(m, k)?.coerceIn(-1.0, 1.0)
        return Frame(seq, ms, StickPositions(axis("lx") ?: return null, axis("ly") ?: return null, axis("rx") ?: return null, axis("ry") ?: return null))
    }

    fun frameMsg(seq: Long, sentMs: Long, s: StickPositions): CompanionFrame.Json = CompanionWire.msg("rsticks",
        "seq" to seq, "ms" to sentMs, "lx" to r2(s.leftX), "ly" to r2(s.leftY), "rx" to r2(s.rightX), "ry" to r2(s.rightY))

    private fun r2(d: Double) = (d * 100).roundToInt() / 100.0

    /** "Second phone link 72 % (needs 85 %)" or null when it's good enough. */
    fun linkProblem(pct: Int?): String? = when {
        pct == null -> "Waiting for the second phone's sticks link."
        pct < HANDBACK_PCT -> "Second phone link $pct % (needs $HANDBACK_PCT %)."
        else -> null
    }

    /**
     * What the sticks may ask for here, and why it was cut (null when nothing was). Works in the ground frame from the drone's
     * heading: a move toward a fresh obstacle reading, out past [FENCE_M] from home, or toward a mapped power line within its
     * bubble plus [WIRE_MARGIN_M] loses that part of its speed; moves away are always allowed. No heading or position: no
     * horizontal motion at all. Climbing and turning are left to the guard's height limits.
     */
    fun limit(c: StickCommand, t: Telemetry, wallMs: Long?, wires: List<MissionPowerLine> = emptyList()): Pair<StickCommand, String?> {
        if (c.forwardMs == 0.0 && c.rightMs == 0.0) return c to null
        val yaw = t.aircraftYawDeg
        val pos = t.position?.takeIf { it.valid }
        if (yaw == null || pos == null) return c.copy(forwardMs = 0.0, rightMs = 0.0) to "No heading or position: turning and height only."
        var why: String? = null
        val y = Geo.rad(yaw)
        // body to ground: east, north
        var e = c.forwardMs * sin(y) + c.rightMs * cos(y)
        var n = c.forwardMs * cos(y) - c.rightMs * sin(y)

        fun cut(ux: Double, uy: Double, reason: String) {
            val len = hypot(ux, uy); if (len < 1e-9) return
            val ax = ux / len; val ay = uy / len
            val dot = e * ax + n * ay
            if (dot > 0) { e -= dot * ax; n -= dot * ay; if (why == null) why = reason }
        }

        // home fence: no further out once at the fence
        val home = t.home?.takeIf { it.valid }
        if (home != null) {
            val (he, hn) = Geo.toEastNorth(home, pos)
            if (hypot(he, hn) >= FENCE_M) cut(he, hn, "At the ${Units.distance(FENCE_M)} fence from home: moves back only.")
        }

        // mapped power lines (the open mission's): nothing toward a line once inside its bubble plus the margin
        for (l in wires) {
            val near = nearestOnLine(pos, l.points) ?: continue
            if (near.second <= l.bubbleWidthM + WIRE_MARGIN_M) cut(near.first.first, near.first.second, "Near the power line ${l.name.ifBlank { "on the map" }}: moves away only.")
        }

        // the drone's own obstacle readings, where fresh: stop close, slow nearer
        val scan = t.obstacles
        var cap = Double.MAX_VALUE
        if (scan != null && wallMs != null && wallMs - scan.atMs in 0..Obstacles.STALE_MS && hypot(e, n) > 0) {
            val travel = Geo.norm360(Geo.deg(atan2(e, n)) - yaw)
            val d = scan.at(travel)
            // at speed the stop and slow distances grow to the room the drone needs to stop (core/AutoSpeed.kt)
            val stopAt = maxOf(OBSTACLE_STOP_M, AutoSpeed.stopM(t.horizontalSpeedMs.takeIf { it.isFinite() } ?: 0.0))
            if (d != null) when {
                d < stopAt -> {
                    val b = Geo.rad(yaw + travel)
                    cut(sin(b), cos(b), String.format(Locale.US, "Obstacle %s %s: stopped that way.", Obstacles.fmt(d), Obstacles.side(travel)))
                }
                d < stopAt + OBSTACLE_SLOW_M - OBSTACLE_STOP_M -> { cap = SLOW_MS; if (why == null) why = String.format(Locale.US, "Obstacle %s %s: slowed.", Obstacles.fmt(d), Obstacles.side(travel)) }
            }
        }
        val h = hypot(e, n)
        if (h > cap) { e *= cap / h; n *= cap / h }

        // ground back to body
        val fwd = n * cos(y) + e * sin(y)
        val right = -n * sin(y) + e * cos(y)
        return c.copy(forwardMs = clean(fwd), rightMs = clean(right)) to why
    }

    private fun clean(v: Double) = if (kotlin.math.abs(v) < 1e-6) 0.0 else v

    /** The vector (east, north) from [p] to the nearest point of [line], and its length, or null for fewer than 2 points. */
    internal fun nearestOnLine(p: LatLon, line: List<LatLon>): Pair<Pair<Double, Double>, Double>? {
        if (line.size < 2) return null
        var best: Pair<Pair<Double, Double>, Double>? = null
        val pts = line.map { Geo.toEastNorth(p, it) }
        for (i in 0 until pts.size - 1) {
            val (ax, ay) = pts[i]; val (bx, by) = pts[i + 1]
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val k = if (len2 < 1e-9) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val vx = ax + k * dx; val vy = ay + k * dy
            val d = sqrt(vx * vx + vy * vy)
            if (best == null || d < best.second) best = (vx to vy) to d
        }
        return best
    }
}

/**
 * The second phone's stick link, as the main phone sees it: the newest positions and how well frames are arriving.
 * Written by the link's reader thread and read by the sticks tick, so every call is synchronized.
 *
 * Quality, 0 to 100 %: of the frames the second phone should have sent in the last [RemoteSticks.WINDOW_MS] (one every
 * [RemoteSticks.SEND_MS]), the share that arrived within [RemoteSticks.LATE_MS] of being sent. It reads 0 % after
 * [RemoteSticks.SILENT_MS] with no on-time frame, and null until a whole window has passed since the first frame (not yet
 * judged, so nothing can start on it). Delay is measured one way against the quickest delivery seen on this link, so the two
 * phones' clocks needn't agree.
 */
class RemoteStickLink {
    private val onTime = ArrayDeque<Long>()
    private var firstAt: Long? = null
    private var lastOnTimeAt: Long? = null
    private var lastSeq = Long.MIN_VALUE
    private var minDelta: Long? = null
    private var sticks = StickPositions.CENTRE

    /** A frame arrived at [nowMs] (this phone's elapsed time); [wallNowMs] is this phone's wall clock for the delay. */
    @Synchronized fun received(f: RemoteSticks.Frame, nowMs: Long, wallNowMs: Long) {
        if (f.seq <= lastSeq) return // a repeat or out of order: never steer with older positions
        lastSeq = f.seq
        if (firstAt == null) firstAt = nowMs
        val delta = wallNowMs - f.sentMs
        val best = minDelta?.let { min(it, delta) } ?: delta
        minDelta = best
        if (delta - best > RemoteSticks.LATE_MS) return
        sticks = f.sticks
        lastOnTimeAt = nowMs
        onTime.addLast(nowMs)
        trim(nowMs)
    }

    @Synchronized fun quality(nowMs: Long): Int? {
        val first = firstAt ?: return null
        val last = lastOnTimeAt
        if (last == null || nowMs - last > RemoteSticks.SILENT_MS) return if (nowMs - first >= RemoteSticks.SILENT_MS) 0 else null
        if (nowMs - first < RemoteSticks.WINDOW_MS) return null
        trim(nowMs)
        val expected = RemoteSticks.WINDOW_MS / RemoteSticks.SEND_MS
        return min(100, (onTime.size * 100 / expected).toInt())
    }

    /** The newest on-time positions, centred once the link has gone quiet. */
    @Synchronized fun sticks(nowMs: Long): StickPositions {
        val last = lastOnTimeAt ?: return StickPositions.CENTRE
        return if (nowMs - last > RemoteSticks.SILENT_MS) StickPositions.CENTRE else sticks
    }

    /** A new ask or a new link: forget everything, including the clock offset. */
    @Synchronized fun reset() {
        onTime.clear(); firstAt = null; lastOnTimeAt = null; lastSeq = Long.MIN_VALUE; minDelta = null; sticks = StickPositions.CENTRE
    }

    private fun trim(nowMs: Long) { while (onTime.isNotEmpty() && nowMs - onTime.first() >= RemoteSticks.WINDOW_MS) onTime.removeFirst() }
}
