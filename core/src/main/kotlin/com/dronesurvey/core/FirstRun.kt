package com.dronesurvey.core

/**
 * First run (Astra pack 13 frames 36-39, docs/FIRST_RUN.md): choose a real drone or DEMO, the safety review with one
 * unticked box per item, pairing the remote (real drone only), and a tour of the flying screen drawn from made-up numbers.
 *
 * Nothing here flies or sends anything. The safety review adds a stored acceptance (version and time) on top of the
 * app's existing "safety notes read" flag, which still gates every flight command exactly as before. Pilots who accepted
 * the safety notes before first run existed keep that acceptance and never see first run (see [doneOnLoad]).
 */
object FirstRun {
    /** Bump when an item of [SAFETY_ITEMS] changes meaning. Stored with the acceptance; nothing re-asks on a bump yet. */
    const val SAFETY_VERSION = 1

    enum class Step(val number: Int, val title: String) {
        MODE(1, "Set up for flight"),
        SAFETY(2, "Safety review"),
        PAIR(3, "Pair the remote"),
        TOUR(4, "How to read the flying screen");

        companion object { fun of(name: String?): Step? = entries.firstOrNull { it.name == name } }
    }

    const val STEPS = 4

    /** "02 / 04", as on the frames. */
    fun progress(step: Step): String = String.format(java.util.Locale.ROOT, "%02d / %02d", step.number, STEPS)

    /** The step after [step]: DEMO skips pairing. Null when first run is finished. */
    fun next(step: Step, demo: Boolean): Step? = when (step) {
        Step.MODE -> Step.SAFETY
        Step.SAFETY -> if (demo) Step.TOUR else Step.PAIR
        Step.PAIR -> Step.TOUR
        Step.TOUR -> null
    }

    /** The step before [step]; null on the first one. */
    fun back(step: Step, demo: Boolean): Step? = when (step) {
        Step.MODE -> null
        Step.SAFETY -> Step.MODE
        Step.PAIR -> Step.SAFETY
        Step.TOUR -> if (demo) Step.SAFETY else Step.PAIR
    }

    /**
     * Where a first run left off resumes there, except that the safety review is never skipped: a saved step past it
     * without a stored acceptance goes back to it. The boxes themselves are never remembered half-ticked.
     */
    fun resume(saved: String?, accepted: Boolean): Step {
        val s = Step.of(saved) ?: return Step.MODE
        return if (s.number > Step.SAFETY.number && !accepted) Step.SAFETY else s
    }

    /**
     * Whether first run is finished, read from saved settings. [savedSettings] is false on a new install (nothing saved
     * yet). An install that already has saved settings but no first-run flag was set up before first run existed, so it
     * counts as finished: nobody who already uses the app is sent through first run by an update.
     */
    fun doneOnLoad(savedSettings: Boolean, savedFlag: Boolean?): Boolean = savedFlag ?: savedSettings

    /** First run shows until it's finished, and never over a real drone that is already in the air. */
    fun show(done: Boolean, realDroneFlying: Boolean): Boolean = !done && !realDroneFlying

    /**
     * The safety review, one box each. These restate the app's safety notes (Menu › Safety › Safety notes) and its flight rules;
     * none of them is weaker than what the app does.
     */
    val SAFETY_ITEMS = listOf(
        "I will keep the drone where I can see it, under 400 ft, and away from people and airports, and I will follow local flight rules (in the US, FAA rules; recreational pilots need the TRUST certificate).",
        "I understand this is a new, untested app. I will fly the first flights low, slow and close, with DJI Fly installed as a backup.",
        "I understand the camera footprint, AR pins, ground heights, power-line and range estimates can be wrong by several metres or degrees. I will never use them to fly near obstacles or wires.",
        "I understand automated moves can't be trusted to stop for obstacles. I keep the path clear myself.",
        "I know how to take control back: any stick, the remote's pause button or Return home ends an automated move, and a weak or lost link hands the drone back to the remote. STOP asks the app to halt and hover; it can't promise the drone stops in time.",
        "I understand DJI's fly-zone limits stay on: the app unlocks a zone only when I ask, signed in to my own DJI account, for zones DJI lets pilots unlock. Automated flight stops on low battery and control comes back to the remote.",
    )

    /** All boxes ticked, each on its own: nothing ticks them for the pilot. */
    fun canAccept(ticked: Set<Int>): Boolean = SAFETY_ITEMS.indices.all { it in ticked }

    fun acceptHint(ticked: Set<Int>): String {
        val n = SAFETY_ITEMS.indices.count { it in ticked }
        return if (n == SAFETY_ITEMS.size) "Every item reviewed." else "Review each item to continue ($n of ${SAFETY_ITEMS.size})."
    }

    // ---------------------------------------------------------------- pairing (real drone only)

    enum class PairLevel { WAITING, ACTION, CONNECTED }

    data class PairState(val headline: String, val detail: String, val level: PairLevel, val offerUseRemote: Boolean)

    /**
     * What the pair step says, from what the app's existing remote handling already reports ([connected], Android's
     * permission, DJI Fly holding the remote, the SDK's status line). Pairing here only shows this and offers the same
     * "Use remote here" the flying screen's banner offers; it never takes off or sends a flight command.
     */
    fun pair(connected: Boolean, modelLabel: String?, needsPermission: Boolean, remoteBusy: Boolean, status: String): PairState = when {
        connected -> PairState("Connected" + (modelLabel?.let { ": $it" } ?: ""),
            "Check this is the drone you mean to fly before you take off.", PairLevel.CONNECTED, false)
        needsPermission -> PairState("Android gave the remote to another app",
            "Tap Use remote here, then Allow in Android's prompt.", PairLevel.ACTION, true)
        remoteBusy -> PairState("DJI Fly still has the remote",
            "Close DJI Fly (Force stop in Android's app settings); this app connects by itself.", PairLevel.ACTION, false)
        else -> PairState("Waiting for the remote", status, PairLevel.WAITING, false)
    }

    val PAIR_STEPS = listOf(
        "Turn on the remote, then the drone.",
        "Plug the remote into this phone with its cable.",
        "If Android asks which app to use, pick DroneSurvey.",
        "Close any other app using the remote, such as DJI Fly.",
    )

    // ---------------------------------------------------------------- tour (made-up numbers only)

    enum class TourRegion { HOME_BATTERY, WARNINGS, HOLD, STOP }

    data class TourCard(val title: String, val text: String, val region: TourRegion)

    val TOUR = listOf(
        TourCard("Battery to get home",
            "The bar is the battery now. The mark is what the drone needs to fly home and land, plus a spare: DJI's own figure when the drone sends one, else a rough estimate.",
            TourRegion.HOME_BATTERY),
        TourCard("Warnings",
            "The most serious warning shows at the top. Tap it to see every warning and what to do about it.",
            TourRegion.WARNINGS),
        TourCard("Take off, land, return home",
            "Each needs a one-second hold on the screen, so a stray tap does nothing. You fly with the remote's sticks as usual.",
            TourRegion.HOLD),
        TourCard("STOP",
            "While the app flies the drone by itself, a red STOP shows. One tap asks it to halt and hover. Any stick, the remote's pause button and Return home end it too.",
            TourRegion.STOP),
    )

    /** The tour's pretend numbers. Never read from a drone; the tour screen labels them DEMO / SIMULATED. */
    object TourFixture {
        const val BATTERY_PCT = 72
        const val HOME_NEEDED_PCT = 21
        const val HOME_SPARE_PCT = 10
        const val SATELLITES = 18
        const val HEIGHT_FT = 118
        const val DISTANCE_FT = 640
        const val WARNING = "Example: wind close to the drone's limit"
    }
}
