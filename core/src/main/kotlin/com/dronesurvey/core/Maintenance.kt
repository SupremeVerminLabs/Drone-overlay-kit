package com.dronesurvey.core

/**
 * Parts the pilot marks serviced in the flight log's Aircraft section (Matrice-style maintenance records). [everyH] is flight
 * hours between checks. These are rules of thumb, not DJI figures: DJI publishes no service hours for the Mini 2 or Air 2.
 */
enum class ServicePart(val label: String, val everyH: Double) {
    PROPELLERS("Propellers", 10.0),
    GENERAL("General check", 20.0),
    MOTORS("Motors and arms", 50.0),
    GIMBAL("Gimbal and camera", 50.0);

    /** Where the time it was marked serviced is kept, per drone. */
    fun key(drone: String) = "$drone|$name"
}

/** One drone's history. [flights] oldest first; demo flights are never in it. */
data class AircraftRecord(val drone: String, val flights: List<Flight>) {
    val totalSec: Int get() = flights.sumOf { it.durationSec }
    /** From the flights that reported it; older flights have none. */
    val flownM: Double get() = flights.sumOf { it.flownM ?: 0.0 }

    /** Flight hours since the part was marked serviced at [servicedMs]; since the first logged flight when never marked (null). */
    fun hoursSince(servicedMs: Long?): Double = flights.filter { servicedMs == null || it.startMs >= servicedMs }.sumOf { it.durationSec } / 3600.0

    fun due(part: ServicePart, servicedMs: Long?): Boolean = hoursSince(servicedMs) >= part.everyH

    companion object {
        /** Flights grouped by drone, most recently flown first, as [FlightLogFormat.batteries] does for batteries. */
        fun of(flights: List<Flight>): List<AircraftRecord> = flights.filter { !it.demo }.sortedBy { it.startMs }
            .groupBy { it.drone }.map { (d, f) -> AircraftRecord(d, f) }.sortedByDescending { it.flights.last().startMs }
    }
}
