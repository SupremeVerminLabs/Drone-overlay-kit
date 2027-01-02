package com.dronesurvey.core

import java.util.Locale

/*
 * Flight check, on the ground (Menu › Aircraft › Flight check; docs/FLIGHT_CHECK.md): what the app can see of the remote, the
 * link, the position, the video, the gimbal and the last photo while the drone sits with its motors off. It only watches what is
 * already being reported. Nothing here asks the drone for anything, and no result changes a limit, a warning or a button.
 */

/**
 * How one check came out. Only [SEEN] is good. The other five are different things and stay apart on screen and in the saved
 * check: it came out badly, this drone can't do it, Android said no, nobody knows, and the pilot left it out.
 */
enum class GroundState(val word: String) {
    SEEN("Seen"), FAILED("Failed"), UNSUPPORTED("Not supported"), NO_PERMISSION("No permission"), UNKNOWN("Unknown"), SKIPPED("Skipped")
}

enum class GroundItem(val label: String) {
    CONTROLLER("Remote sticks"), LINK("Link"), POSITION("Position"), VIDEO("Video"), GIMBAL("Gimbal"), PHOTO("Photo")
}

data class GroundFinding(val state: GroundState, val detail: String)

/**
 * When a photo's shutter was answered and when the drone reported a photo file, on the phone's clock since start-up. The shutter's
 * answer alone is never a photo: only a reported file is.
 */
data class PhotoProof(val shutterAtMs: Long? = null, val fileAtMs: Long? = null) {
    /** The drone accepted a photo. A file reported just before its own shutter answer still belongs to it. */
    fun shutter(nowMs: Long) = if (fileAtMs != null && nowMs - fileAtMs in 0..SAME_PHOTO_MS) copy(shutterAtMs = nowMs) else PhotoProof(nowMs)
    fun file(nowMs: Long) = copy(fileAtMs = nowMs)

    companion object { const val SAME_PHOTO_MS = 2_000L }
}

/** Counts things that arrive (the drone's reports, video pictures) and the longest wait between two of them. */
class Arrivals {
    var count = 0; private set
    var firstMs: Long? = null; private set
    var lastMs: Long? = null; private set
    private var longest: Long? = null

    /** One arrival at [atMs]. The same one seen twice, or one from before the last, doesn't count. */
    fun note(atMs: Long) {
        val last = lastMs
        if (last != null && atMs <= last) return
        if (last != null) longest = maxOf(longest ?: 0L, atMs - last) else firstMs = atMs
        lastMs = atMs; count++
    }

    /** The longest gap, the wait since the last arrival included; null before there are two to compare. */
    fun largestGapMs(nowMs: Long): Long? = longest?.let { maxOf(it, nowMs - (lastMs ?: nowMs)) }
}

/** What the app has at one moment. Times are the phone's clock since start-up, taken when the report arrived. */
data class GroundReading(
    val t: Telemetry,
    /** When the flight controller last reported, or null if never on this link. */
    val stateAtMs: Long? = null,
    /** False when this drone's link has no stick readings at all. */
    val sticksSupported: Boolean = true,
    val sticks: StickPositions? = null,
    val sticksAtMs: Long? = null,
    /** Android hasn't let the app use the plugged-in remote. */
    val needsPermission: Boolean = false,
    /** Another app holds the remote. */
    val remoteBusy: Boolean = false,
    /** False when the drone sends no live video (the demo drone). */
    val videoSupported: Boolean = true,
    /** The app's video picture is on screen, so its frames can be timed. */
    val videoShown: Boolean = true,
    val gimbalOverloaded: Boolean = false,
    val photo: PhotoProof = PhotoProof(),
)

/**
 * One watch. The screen feeds it a few times a second and shows [findings]. It holds no drone and returns nothing to send.
 * [video] is fed by the video view as pictures are drawn.
 */
class GroundWatch(val startMs: Long) {
    val video = Arrivals()
    private val reports = Arrivals()
    private val stick = ArrayDeque<Pair<Long, Double>>()
    private var now = startMs
    private var last: GroundReading? = null
    /** A drone was linked and reporting at some point in this watch. */
    var linked = false; private set

    fun feed(r: GroundReading, nowMs: Long) {
        now = nowMs; last = r
        if (r.t.connected && r.t.stateFresh) linked = true
        r.stateAtMs?.takeIf { it >= startMs }?.let(reports::note)
        val s = r.sticks
        if (s != null && r.sticksAtMs != null) stick.addLast(nowMs to s.maxAbs)
        while (stick.isNotEmpty() && nowMs - stick.first().first > STICK_WINDOW_MS) stick.removeFirst()
    }

    val watchedMs: Long get() = now - startMs
    /** Long enough to keep, with a drone that was there to watch. */
    val worthKeeping: Boolean get() = watchedMs >= MIN_MS && linked

    fun findings(skipped: Set<GroundItem> = emptySet()): Map<GroundItem, GroundFinding> = GroundItem.entries.associateWith {
        if (it in skipped) GroundFinding(GroundState.SKIPPED, "You left this one out.") else find(it)
    }

    private fun find(i: GroundItem): GroundFinding {
        val r = last ?: return unknown(WATCHING)
        val t = r.t
        val early = watchedMs < EARLY_MS
        val stateLate = r.stateAtMs == null || now - r.stateAtMs > LATE_MS || !t.stateFresh
        fun drone(): GroundFinding? = when {
            !t.connected && linked -> GroundFinding(GroundState.FAILED, "The link dropped while watching.")
            !t.connected -> unknown("No drone linked.")
            else -> null
        }
        return when (i) {
            GroundItem.CONTROLLER -> when {
                r.needsPermission -> noPermission()
                !r.sticksSupported -> GroundFinding(GroundState.UNSUPPORTED, "The app can't read this remote's sticks.")
                r.remoteBusy -> unknown(BUSY)
                r.sticks == null || r.sticksAtMs == null -> unknown(if (early) WATCHING else "The remote hasn't reported its sticks.")
                // some remotes report only when a stick moves: old is a fault only when the drone's state, which comes the same way, is late too
                now - r.sticksAtMs > LATE_MS && stateLate -> drone() ?: GroundFinding(GroundState.FAILED, "The remote's reports stopped.")
                else -> {
                    val most = stick.maxOfOrNull { it.second } ?: r.sticks.maxAbs
                    if (most > AutoStickGuard.PILOT_DEADBAND) GroundFinding(GroundState.FAILED, "Off centre by ${pct(most)}. Let go of the sticks.")
                    else GroundFinding(GroundState.SEEN, "All centred, within ${pct(AutoStickGuard.PILOT_DEADBAND)}.")
                }
            }
            GroundItem.LINK -> when {
                r.needsPermission -> noPermission()
                r.remoteBusy && !t.connected -> unknown(BUSY)
                else -> drone() ?: when {
                    reports.count == 0 && early -> unknown(WATCHING)
                    reports.count == 0 && r.stateAtMs == null -> unknown("No report from the drone yet.")
                    stateLate -> GroundFinding(GroundState.FAILED, "The drone's reports stopped.")
                    reports.count < 2 -> unknown(WATCHING)
                    else -> GroundFinding(GroundState.SEEN, "${reports.count} reports, largest gap ${reports.largestGapMs(now)} ms." +
                        (if (t.uplinkPct != null && t.downlinkPct != null) " Up ${t.uplinkPct}%, down ${t.downlinkPct}%." else ""))
                }
            }
            GroundItem.POSITION -> drone() ?: when {
                r.stateAtMs == null -> unknown(if (early) WATCHING else "No position from the drone yet.")
                stateLate -> GroundFinding(GroundState.FAILED, "The position is old: the reports stopped.")
                t.position?.valid != true -> unknown("No position from the drone yet.")
                else -> GroundFinding(GroundState.SEEN, "Fresh." + (t.gpsLevel?.let { " GPS level $it of 5" + (t.satellites?.let { n -> ", $n satellites." } ?: ".") } ?: ""))
            }
            GroundItem.VIDEO -> drone() ?: when {
                !r.videoSupported -> GroundFinding(GroundState.UNSUPPORTED, "The demo drone sends no video. $NO_LATENCY")
                !r.videoShown -> unknown("The video isn't on screen. $NO_LATENCY")
                video.count == 0 && watchedMs < VIDEO_WAIT_MS -> unknown(WATCHING)
                video.count == 0 -> GroundFinding(GroundState.FAILED, "No picture arrived. $NO_LATENCY")
                now - (video.lastMs ?: 0L) > LATE_MS -> GroundFinding(GroundState.FAILED, "The pictures stopped. $NO_LATENCY")
                video.count < 2 -> unknown(WATCHING)
                else -> GroundFinding(GroundState.SEEN, "Largest gap ${video.largestGapMs(now)} ms in ${video.count} pictures. $NO_LATENCY")
            }
            GroundItem.GIMBAL -> drone() ?: when {
                r.gimbalOverloaded -> GroundFinding(GroundState.FAILED, "DJI says it is overloaded. Check nothing blocks it.")
                stateLate -> unknown(if (early) WATCHING else "No fresh report.")
                t.gimbalPitchReported && t.gimbalPitchDeg != null -> GroundFinding(GroundState.SEEN, String.format(Locale.US, "It reports its own tilt: %.0f°.", t.gimbalPitchDeg))
                else -> unknown("It hasn't reported its tilt. The app shows the last tilt asked for.")
            }
            GroundItem.PHOTO -> drone() ?: run {
                val shot = r.photo.shutterAtMs; val file = r.photo.fileAtMs
                when {
                    file != null && now - file <= PHOTO_MAX_AGE_MS -> GroundFinding(GroundState.SEEN, "The drone reported the photo's file.")
                    file != null -> unknown("The last photo file is over ${PHOTO_MAX_AGE_MS / 60_000} min old. Take another.")
                    shot == null -> unknown("No photo yet. Take one with the shutter button.")
                    now - shot < FILE_WAIT_MS -> unknown("The shutter answered. Waiting for the file.")
                    else -> unknown("The shutter answered, but no file was reported. Check the card.")
                }
            }
        }
    }

    private fun unknown(why: String) = GroundFinding(GroundState.UNKNOWN, why)
    private fun noPermission() = GroundFinding(GroundState.NO_PERMISSION, "Android hasn't let this app use the remote.")
    private fun pct(v: Double) = String.format(Locale.US, "%.0f%%", v * 100)

    companion object {
        /** Nothing is called missing before this. */
        const val EARLY_MS = 2_000L
        /** A watch shorter than this isn't kept. */
        const val MIN_MS = 5_000L
        /** The drone's reports, its sticks and its pictures are late after this, as for the survey log. */
        const val LATE_MS = SurveyClips.FRESH_MS
        const val STICK_WINDOW_MS = 2_000L
        const val VIDEO_WAIT_MS = 3_000L
        const val FILE_WAIT_MS = 10_000L
        const val PHOTO_MAX_AGE_MS = 10 * 60_000L
        const val WATCHING = "Watching."
        const val BUSY = "Another app has the remote."
        /** The drone's pictures carry no time this phone could compare, so a delay can't be worked out. Gaps are a different thing. */
        const val NO_LATENCY = "Latency unavailable."

        /** Why there is no ground check now, or null. The drone's own state has to say it is down with its motors off. */
        fun blocked(t: Telemetry): String? = when {
            !t.connected || !t.stateFresh -> null
            t.flying -> "The drone is flying. This check is for the ground, motors off."
            t.motorsOn -> "The motors are on. This check is for the ground, motors off."
            else -> null
        }

        /** "4 of 6 seen, 1 not supported, 1 unknown". Never "pass": seeing something isn't a go-ahead to fly. */
        fun summary(f: Map<GroundItem, GroundFinding>): String {
            val n = GroundItem.entries.groupingBy { f[it]?.state ?: GroundState.UNKNOWN }.eachCount()
            return "${n[GroundState.SEEN] ?: 0} of ${GroundItem.entries.size} seen" +
                GroundState.entries.filter { it != GroundState.SEEN && it in n }.joinToString("") { ", ${n[it]} ${it.word.lowercase(Locale.US)}" }
        }

        /** Every check was seen. Anything missing, whatever the reason, makes this false. */
        fun allSeen(f: Map<GroundItem, GroundFinding>) = GroundItem.entries.all { f[it]?.state == GroundState.SEEN }
    }
}
