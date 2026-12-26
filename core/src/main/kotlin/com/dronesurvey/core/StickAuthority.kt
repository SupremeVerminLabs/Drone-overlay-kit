package com.dronesurvey.core

/**
 * Who may move the drone, as one small state machine (Astra pack 05, design/state-contract.json). Pure: no SDK calls, and
 * a transition never sends anything by itself. Events are qualified inputs (each one already checked against evidence by
 * [AutoStickGuard]), never raw button presses or SDK callbacks.
 *
 * The feature's on/off switch is separate: turning it off never clears a lockout ([Authority.LOCKED], [Authority.UNKNOWN],
 * [Authority.LAND_FIRST] stay as they are).
 */
enum class Authority(val label: String) {
    OFF("Off"),
    DISARMED("Not armed"),
    ARMED("Armed"),
    WARN("Warning"),
    ENABLING("Enabling virtual sticks"),
    NEUTRAL("Neutral"),
    TRACK("Moving"),
    BRAKE("Braking"),
    RELEASE("Releasing virtual sticks"),
    ARRIVED("Arrived"),
    CAPTURED("Captured"),
    CANCELING("Canceling"),
    UNKNOWN("Control unconfirmed"),
    LOCKED("Locked"),
    LAND_FIRST("Land first"),
    ;

    /** States where virtual sticks may be on, or may still be on: STOP has to stay on screen. */
    val motionCapable: Boolean get() = this in MOTION
    /** States that hold a lockout. */
    val latched: Boolean get() = this == LOCKED || this == UNKNOWN || this == LAND_FIRST

    private companion object {
        val MOTION = setOf(ENABLING, NEUTRAL, TRACK, BRAKE, RELEASE, CANCELING, UNKNOWN)
    }
}

/** The contract's qualified events. Names follow design/state-contract.json. */
@Suppress("EnumEntryName")
enum class AuthEvent {
    onHold, armHoldReady, startHoldValid, fiveSecondsAndValid, enableVerified, freshNeutralObserved, arrive, settled, offVerified,
    shotMatchedAndSaved, stop, fault, off, unresolved, lostOrRepeat, uncertainRestart, groundVerifiedAndOff, clearHoldVerified, unexpectedOn,
}

object AuthorityContract {
    private fun m(vararg p: Pair<AuthEvent, Authority>) = mapOf(*p)
    private val A = Authority.entries
    private fun latch(vararg p: Pair<AuthEvent, Authority>) =
        m(*p, AuthEvent.lostOrRepeat to Authority.LAND_FIRST, AuthEvent.uncertainRestart to Authority.LAND_FIRST)

    val transitions: Map<Authority, Map<AuthEvent, Authority>> = mapOf(
        Authority.OFF to latch(AuthEvent.onHold to Authority.DISARMED, AuthEvent.unexpectedOn to Authority.UNKNOWN),
        Authority.DISARMED to latch(AuthEvent.armHoldReady to Authority.ARMED, AuthEvent.off to Authority.OFF, AuthEvent.unexpectedOn to Authority.UNKNOWN),
        Authority.ARMED to latch(
            AuthEvent.startHoldValid to Authority.WARN, AuthEvent.stop to Authority.DISARMED, AuthEvent.fault to Authority.LOCKED,
            AuthEvent.off to Authority.OFF, AuthEvent.unexpectedOn to Authority.UNKNOWN,
        ),
        Authority.WARN to latch(
            AuthEvent.fiveSecondsAndValid to Authority.ENABLING, AuthEvent.stop to Authority.DISARMED, AuthEvent.fault to Authority.LOCKED,
            AuthEvent.off to Authority.OFF, AuthEvent.unexpectedOn to Authority.UNKNOWN,
        ),
        Authority.ENABLING to latch(
            AuthEvent.enableVerified to Authority.NEUTRAL, AuthEvent.stop to Authority.CANCELING, AuthEvent.fault to Authority.CANCELING,
            AuthEvent.off to Authority.CANCELING, AuthEvent.unresolved to Authority.UNKNOWN,
        ),
        Authority.NEUTRAL to latch(
            AuthEvent.freshNeutralObserved to Authority.TRACK, AuthEvent.stop to Authority.CANCELING, AuthEvent.fault to Authority.CANCELING,
            AuthEvent.off to Authority.CANCELING,
        ),
        Authority.TRACK to latch(
            AuthEvent.arrive to Authority.BRAKE, AuthEvent.stop to Authority.CANCELING, AuthEvent.fault to Authority.CANCELING, AuthEvent.off to Authority.CANCELING,
        ),
        Authority.BRAKE to latch(
            AuthEvent.settled to Authority.RELEASE, AuthEvent.stop to Authority.CANCELING, AuthEvent.fault to Authority.CANCELING, AuthEvent.off to Authority.CANCELING,
        ),
        Authority.RELEASE to latch(
            AuthEvent.offVerified to Authority.ARRIVED, AuthEvent.stop to Authority.CANCELING, AuthEvent.fault to Authority.CANCELING,
            AuthEvent.off to Authority.CANCELING, AuthEvent.unresolved to Authority.UNKNOWN, AuthEvent.unexpectedOn to Authority.UNKNOWN,
        ),
        Authority.ARRIVED to latch(
            AuthEvent.shotMatchedAndSaved to Authority.CAPTURED, AuthEvent.stop to Authority.DISARMED, AuthEvent.fault to Authority.LOCKED,
            AuthEvent.off to Authority.OFF, AuthEvent.unexpectedOn to Authority.UNKNOWN,
        ),
        Authority.CAPTURED to latch(
            AuthEvent.armHoldReady to Authority.ARMED, AuthEvent.stop to Authority.DISARMED, AuthEvent.fault to Authority.LOCKED,
            AuthEvent.off to Authority.OFF, AuthEvent.unexpectedOn to Authority.UNKNOWN,
        ),
        Authority.CANCELING to latch(
            AuthEvent.stop to Authority.CANCELING, AuthEvent.fault to Authority.CANCELING, AuthEvent.off to Authority.CANCELING,
            AuthEvent.offVerified to Authority.LOCKED, AuthEvent.unresolved to Authority.UNKNOWN, AuthEvent.unexpectedOn to Authority.UNKNOWN,
        ),
        Authority.UNKNOWN to latch(AuthEvent.offVerified to Authority.LOCKED),
        Authority.LOCKED to latch(AuthEvent.clearHoldVerified to Authority.DISARMED, AuthEvent.unexpectedOn to Authority.UNKNOWN),
        Authority.LAND_FIRST to m(
            AuthEvent.lostOrRepeat to Authority.LAND_FIRST, AuthEvent.groundVerifiedAndOff to Authority.LOCKED, AuthEvent.uncertainRestart to Authority.LAND_FIRST,
        ),
    )

    init { check(A.all { it in transitions }) }

    /** The contract's default: an event with no transition changes nothing. */
    fun next(s: Authority, e: AuthEvent): Authority = transitions[s]?.get(e) ?: s

    fun run(start: Authority, events: List<AuthEvent>): Authority = events.fold(start) { s, e -> next(s, e) }
}
