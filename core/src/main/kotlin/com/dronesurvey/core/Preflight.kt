package com.dronesurvey.core

enum class CheckState { OK, LOOK, UNKNOWN, TICKED, TO_DO, ACCEPTED }

/** One line of the pre-flight checklist. [byHand]: the app can't read it, so the pilot ticks it. */
data class CheckItem(val key: String, val label: String, val state: CheckState, val detail: String, val byHand: Boolean = false)

/** The pre-flight checklist. Advice only: nothing uses it to allow or block anything. */
object Preflight {
    /** [tfr] and [traffic]: the first line of each check's answer, or null to leave the row out. */
    /**
     * [accepted]: rows the pilot accepted, each with its [ackMark] at the time. A Check or Unknown row reads Accepted until its
     * mark changes (a new weather call, a new TFR, more planes); battery, home point and GPS until they turn OK.
     */
    /** [sensors]: the sensor check's one line ([SensorCheck.summary]), or null to leave the row out. */
    /** [pack]: the pilot's own mark on the battery in the drone ([BatteryBook.check]), a row of its own under Battery so neither hides the other. */
    fun items(t: Telemetry, ticked: Set<String>, weather: WeatherCall, airspace: String, sun: SunCall? = null, tfr: String? = null, traffic: String? = null,
              accepted: Map<String, String> = emptyMap(), sensors: String? = null, pack: CheckItem? = null): List<CheckItem> =
        (rows(t, ticked, weather, airspace, sun, tfr, traffic).flatMap { if (it.key == "battery") listOfNotNull(it, pack) else listOf(it) } + listOfNotNull(sensors?.let {
            CheckItem("sensors", "Sensors", when { it.startsWith("All") -> CheckState.OK; it.startsWith("Unknown") -> CheckState.UNKNOWN; else -> CheckState.LOOK }, it)
        })).map { i ->
            if (i.state in ACCEPTABLE && accepted[i.key] == ackMark(i)) i.copy(state = CheckState.ACCEPTED) else i
        }

    val ACCEPTABLE = setOf(CheckState.LOOK, CheckState.UNKNOWN)

    /** What an acceptance holds to: the words for answers from the web, the state for what the drone reports. */
    fun ackMark(i: CheckItem): String = if (i.key in setOf("battery", "home", "gps")) i.state.name
        // an old answer's age ("checked 5 min ago") ticks over every minute: it isn't a new answer, so it mustn't undo the acceptance
        else i.state.name + ":" + i.detail.replace(AGE, "")

    private val AGE = Regex("\\s*\\(checked [^)]*\\)")

    private fun rows(t: Telemetry, ticked: Set<String>, weather: WeatherCall, airspace: String, sun: SunCall?, tfr: String?, traffic: String?): List<CheckItem> {
        val live = t.connected && t.stateFresh
        val battery = t.batteryPct.takeIf { live }
        val gps = t.gpsLevel.takeIf { live }
        fun hand(key: String, label: String, detail: String) =
            CheckItem(key, label, if (key in ticked) CheckState.TICKED else CheckState.TO_DO, detail, byHand = true)
        return listOfNotNull(
            CheckItem("battery", "Battery", when {
                battery == null -> CheckState.UNKNOWN
                battery <= FlightSafety.LOW_BATTERY || t.batteryLow || t.batteryCritical -> CheckState.LOOK
                else -> CheckState.OK
            }, if (battery == null) "Unknown. No live drone data." else "$battery%"),
            hand("props", "Propellers", "Tight, clean, no chips or cracks."),
            hand("compass", "Compass", "No compass warning, and away from cars and metal."),
            CheckItem("home", "Home point", if (!live) CheckState.UNKNOWN else if (t.homeSet) CheckState.OK else CheckState.LOOK,
                if (!live) "Unknown. No live drone data." else if (t.homeSet) "Recorded" else "Not recorded yet. Wait for GPS."),
            CheckItem("gps", "GPS", if (gps == null) CheckState.UNKNOWN else if (gps >= 3) CheckState.OK else CheckState.LOOK,
                if (gps == null) "Unknown. The drone hasn't reported it." else "Level $gps of 5, ${t.satellites?.toString() ?: "unknown"} satellites"),
            CheckItem("weather", "Weather", when (weather.verdict) {
                Verdict.GO -> CheckState.OK; Verdict.UNKNOWN -> CheckState.UNKNOWN; else -> CheckState.LOOK
            }, (listOf(weather.verdict.label) + weather.reasons).joinToString(". ") { it.trimEnd('.') } + "."),
            // mapping light: shown when the screen has the sun's call
            sun?.let { CheckItem("sun", "Sun for mapping", when (it.verdict) { Verdict.GO -> CheckState.OK; Verdict.UNKNOWN -> CheckState.UNKNOWN; else -> CheckState.LOOK }, it.reasons.joinToString(" ")) },
            // never OK: even outside every grid the pilot still has to confirm it
            CheckItem("airspace", "Airspace", if (airspace.startsWith("Unknown")) CheckState.UNKNOWN else CheckState.LOOK, airspace),
            tfr?.let { CheckItem("tfr", "Temporary restrictions", when {
                it.startsWith("Unknown") -> CheckState.UNKNOWN; it.startsWith("No ") -> CheckState.OK; else -> CheckState.LOOK
            }, it) },
            // never OK: planes without ADS-B never show, so the pilot still looks and listens
            traffic?.let { CheckItem("traffic", "Nearby planes", if (it.startsWith("Unknown")) CheckState.UNKNOWN else CheckState.LOOK, it) },
        )
    }
}
