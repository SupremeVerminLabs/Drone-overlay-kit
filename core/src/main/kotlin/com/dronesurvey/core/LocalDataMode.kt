package com.dronesurvey.core

/**
 * Local data mode (like DJI Pilot 2's on the M30 and M3E): one switch that stops this app's own internet use, for client
 * sites that must stay private. Maps and heights already saved on the phone keep working. DJI's own SDK is left alone.
 */
object LocalDataMode {
    const val TITLE = "Local data mode"
    /** Under the switch in Menu › Settings: one line that fits a 780 dp wide phone whole (the row ellipsizes anything longer). */
    const val CAPTION = "DJI's SDK still talks to DJI"
    /** The small marker in the top bar while it's on. */
    const val MARKER = "LOCAL DATA"

    /** What a feature that can't go online says, so it never reads as "no internet". */
    fun off(feature: String) = "$feature is off: Local data mode is on (Menu › Settings)."

    /** The name for a web lookup's saved file (WebCheck's name), as the pilot knows it. */
    fun lookupName(check: String) = when (check) {
        "weather" -> "The weather lookup"
        "airspace" -> "The FAA airspace lookup"
        "tfrs" -> "The FAA TFR lookup"
        "traffic" -> "The plane lookup"
        else -> "This online lookup"
    }
}
