package com.dronesurvey.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/** The short moves a second phone can ask for (docs/COMPANION.md, "Co-pilot moves"). Across moves keep the nose where it is. */
enum class MoveDir(val wire: String, val label: String, val unit: String) {
    FORWARD("fwd", "Forward", "m"), BACK("back", "Back", "m"), LEFT("left", "Left", "m"), RIGHT("right", "Right", "m"),
    UP("up", "Up", "m"), DOWN("down", "Down", "m"), TURN_LEFT("tl", "Turn left", "°"), TURN_RIGHT("tr", "Turn right", "°");

    val turn: Boolean get() = this == TURN_LEFT || this == TURN_RIGHT
    val vertical: Boolean get() = this == UP || this == DOWN

    companion object { fun of(w: String?): MoveDir? = entries.firstOrNull { it.wire == w } }
}

/** One short move the second phone asked for. It flies only after the pilot's hold on the main phone, and only once. */
data class MoveRequest(val id: String, val dir: MoveDir, val amount: Double, val from: String) {
    val label: String get() = if (dir.turn) "${dir.label} ${amount.toInt()}°" else "${dir.label} ${Units.ft(amount)}"

    fun toMsg(): CompanionFrame.Json = CompanionWire.msg("move", "id" to id, "dir" to dir.wire, "amount" to amount)
}

/**
 * Second phone co-pilot moves. Pure rules: what a request may be, the one leg it becomes, and the checks before it flies.
 * The main phone runs the leg through [AutoStickGuard] as [Motion.Nudge], so every lock a leg has applies: automated sticks on,
 * the pilot's hold, the 5 second warning, the remote's sticks and STOP win, the 16 ft floor and 400 ft ceiling, and real
 * flight stays off in this build (demo drone and DJI's simulator only).
 */
object CoPilot {
    /** Tight caps while nothing has flown in DJI's simulator. */
    const val MAX_ACROSS_M = 5.0
    const val MIN_ACROSS_M = 1.0
    const val MAX_UPDOWN_M = 3.0
    const val MIN_UPDOWN_M = 1.0
    const val MAX_TURN_DEG = 45.0
    const val MIN_TURN_DEG = 5.0
    const val SPEED_MS = 1.0
    const val ARRIVE_M = 0.5
    /** A request the pilot hasn't flown within this is dropped (the scene has moved on). */
    const val REQUEST_TTL_MS = 20_000L
    /** The steps the second phone offers. */
    val ACROSS_STEPS_M = listOf(1.0, 2.0, 5.0)
    val UPDOWN_STEPS_M = listOf(1.0, 3.0)
    val TURN_STEPS_DEG = listOf(15.0, 45.0)

    fun fromMsg(m: Map<String, Any?>, from: String): MoveRequest? {
        val id = Msg.str(m, "id")?.take(40)?.takeIf { it.isNotBlank() } ?: return null
        val dir = MoveDir.of(Msg.str(m, "dir")) ?: return null
        val amount = Msg.num(m, "amount")?.takeIf { it.isFinite() } ?: return null
        return MoveRequest(id, dir, amount, from.take(40))
    }

    /** Why this request can't be flown at any size, or null. */
    fun problem(r: MoveRequest): String? = when {
        r.dir.turn && (r.amount < MIN_TURN_DEG || r.amount > MAX_TURN_DEG) -> String.format(Locale.US, "Turns are %.0f° to %.0f°.", MIN_TURN_DEG, MAX_TURN_DEG)
        r.dir.vertical && (r.amount < MIN_UPDOWN_M || r.amount > MAX_UPDOWN_M) -> "Up and down moves are ${Units.ft(MIN_UPDOWN_M)} to ${Units.ft(MAX_UPDOWN_M)}."
        !r.dir.turn && !r.dir.vertical && (r.amount < MIN_ACROSS_M || r.amount > MAX_ACROSS_M) -> "Moves across are ${Units.ft(MIN_ACROSS_M)} to ${Units.ft(MAX_ACROSS_M)}."
        else -> null
    }

    /** The leg for [r] from where the drone is now, or null when its position, height or heading isn't known. */
    fun spec(r: MoveRequest, t: Telemetry): LegSpec? {
        val pos = t.position?.takeIf { it.valid } ?: return null
        val h = t.heightM?.takeIf { it.isFinite() } ?: return null
        val yaw = t.aircraftYawDeg?.takeIf { it.isFinite() } ?: return null
        val across = when (r.dir) { MoveDir.FORWARD -> 0.0; MoveDir.RIGHT -> 90.0; MoveDir.BACK -> 180.0; MoveDir.LEFT -> 270.0; else -> null }
        val target = across?.let { Geo.destination(pos, Geo.norm360(yaw + it), r.amount) } ?: pos
        val height = when (r.dir) { MoveDir.UP -> h + r.amount; MoveDir.DOWN -> h - r.amount; else -> h }
        val turnTo = when (r.dir) { MoveDir.TURN_LEFT -> Geo.norm360(yaw - r.amount); MoveDir.TURN_RIGHT -> Geo.norm360(yaw + r.amount); else -> null }
        return LegSpec(spotIndex = -1, spotLabel = r.label, target = target, targetHeightM = height, start = pos, startHeightM = h,
            planRevision = 0, turnToYawDeg = turnTo, speedCapMs = SPEED_MS, arriveM = ARRIVE_M, holdHeading = true)
    }

    /** Problems that block the move now (checked at the hold and again at the end of the warning). Empty = OK. */
    fun review(s: LegSpec, t: Telemetry): List<String> {
        val p = mutableListOf<String>()
        val pos = t.position?.takeIf { it.valid }
        if (pos == null || t.heightM?.isFinite() != true) p += "The drone's position isn't known."
        if (t.aircraftYawDeg?.isFinite() != true) p += "The drone's heading isn't known."
        if (s.targetHeightM < AutoStickGuard.MIN_HEIGHT_M) p += String.format(Locale.US, "That would go below the %.0f ft floor.", AutoStickGuard.MIN_HEIGHT_M * 3.28084)
        if (s.targetHeightM > AutoStickGuard.MAX_HEIGHT_M) p += "That would go above 400 ft."
        if (s.distanceM > MAX_ACROSS_M + ARRIVE_M) p += "The move is longer than ${Units.ft(MAX_ACROSS_M)}."
        if (abs(s.targetHeightM - s.startHeightM) > MAX_UPDOWN_M + 0.01) p += "The move goes up or down more than ${Units.ft(MAX_UPDOWN_M)}."
        // the drone must still be where the move was worked out from: a drifted start would fly somewhere else
        if (pos != null && Geo.distanceM(pos, s.start) > MAX_ACROSS_M) p += "The drone has moved since the request. Ask again."
        return p.distinct()
    }

    /** What the move pushes first, for the warning's preview. */
    fun firstCommand(s: LegSpec, yawDeg: Double?): StickCommand {
        s.turnToYawDeg?.let { want ->
            val err = yawDeg?.let { Geo.norm180(want - it) } ?: 0.0
            return StickCommand(yawDegS = (1.0 * err).coerceIn(-LegSupervisor.TURN_DEG_S, LegSupervisor.TURN_DEG_S))
        }
        val dh = s.targetHeightM - s.startHeightM
        if (s.distanceM <= s.arriveM) return StickCommand(upMs = sign(dh) * min(s.speedCapMs, LegSupervisor.CLIMB_MS))
        val r = Geo.rad(Geo.norm180(s.bearingDeg - (yawDeg ?: s.bearingDeg)))
        return StickCommand(forwardMs = s.speedCapMs * cos(r), rightMs = s.speedCapMs * sin(r))
    }
}
