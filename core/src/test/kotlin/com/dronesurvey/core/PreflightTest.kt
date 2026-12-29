package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreflightTest {
    private val here = LatLon(38.9071, -120.8388)
    private val now = 1_800_000_000_000L
    private val calm = Weather(15.0, 0.0, 1, 2.0, 4.0, 4.0, 5.0, 5.0, 20_000.0)
    private fun call(w: Weather, model: DroneModel = DroneModel.MAVIC_AIR_2) = FlightWeather.call(Saved(w, here, now), here, now, model)

    // ---------------------------------------------------------------- weather

    @Test fun weatherLimits() {
        assertEquals(Verdict.GO, call(calm).verdict)
        assertEquals(Verdict.CAUTION, call(calm.copy(wind120Ms = 7.4), DroneModel.MINI_2).verdict)
        assertEquals(Verdict.CAUTION, call(calm.copy(gustMs = 10.5), DroneModel.MINI_2).verdict)
        assertEquals(Verdict.NO_GO, call(calm.copy(gustMs = 10.6), DroneModel.MINI_2).verdict)
        assertEquals(Verdict.NO_GO, call(calm.copy(wind80Ms = 11.0), DroneModel.MINI_2).verdict)
        // the Air 2's limit is lower: 9 m/s is a caution for the Mini 2 but over the Air 2's limit
        assertEquals(Verdict.CAUTION, call(calm.copy(wind120Ms = 9.0), DroneModel.MINI_2).verdict)
        assertEquals(Verdict.NO_GO, call(calm.copy(wind120Ms = 9.0), DroneModel.MAVIC_AIR_2).verdict)
        assertEquals(Verdict.CAUTION, call(calm.copy(wind120Ms = 5.6), DroneModel.MAVIC_AIR_2).verdict)
        assertEquals(Verdict.CAUTION, call(calm.copy(rainPct = 30.0)).verdict)
        assertEquals(Verdict.NO_GO, call(calm.copy(rainPct = 60.0)).verdict)
        assertEquals(Verdict.NO_GO, call(calm.copy(precipMm = 0.1)).verdict)
        assertEquals(Verdict.NO_GO, call(calm.copy(code = 71)).verdict)
        assertEquals(Verdict.CAUTION, call(calm.copy(code = 45)).verdict)
        assertEquals(Verdict.CAUTION, call(calm.copy(visibilityM = 4000.0)).verdict)
        assertEquals(Verdict.CAUTION, call(calm.copy(tempC = 41.0)).verdict)
    }

    @Test fun coldLimitDependsOnTheDrone() {
        assertTrue(call(calm.copy(tempC = -5.0)).reasons.single().contains("battery"))
        assertTrue(call(calm.copy(tempC = -5.0), DroneModel.MINI_2).reasons.single().contains("outside"))
    }

    @Test fun missingOldOrFarWeatherIsNeverGo() {
        assertEquals(Verdict.UNKNOWN, FlightWeather.call(null, here, now, DroneModel.MINI_2).verdict)
        val s = Saved(calm, here, now)
        assertEquals(Verdict.UNKNOWN, FlightWeather.call(s, here, now + 61 * 60_000, DroneModel.MINI_2).verdict)
        assertEquals(Verdict.UNKNOWN, FlightWeather.call(s, here, now - 1, DroneModel.MINI_2).verdict)
        assertEquals(Verdict.UNKNOWN, FlightWeather.call(s, null, now, DroneModel.MINI_2).verdict)
        assertEquals(Verdict.UNKNOWN, FlightWeather.call(s, LatLon(40.0, -120.8), now, DroneModel.MINI_2).verdict)
        for (w in listOf(calm.copy(tempC = null), calm.copy(precipMm = null), calm.copy(code = null), calm.copy(windLowMs = null), calm.copy(gustMs = null),
            calm.copy(wind80Ms = null), calm.copy(wind120Ms = null), calm.copy(rainPct = null), calm.copy(visibilityM = null)))
            assertEquals("$w", Verdict.UNKNOWN, call(w).verdict)
        // a known danger still shows when something else is missing
        assertEquals(Verdict.NO_GO, call(calm.copy(gustMs = 15.0, visibilityM = null)).verdict)
        assertEquals("3 h ago", s.ageText(here, now + 3 * 3_600_000, 10.0))
    }

    @Test fun readsOpenMeteoAndTakesTheWorseHour() {
        val w = FlightWeather.parse("""{"current":{"time":1,"temperature_2m":12.5,"precipitation":0.0,"weather_code":3,"wind_speed_10m":2.1,"wind_gusts_10m":5},
            "hourly":{"time":[1,2],"wind_speed_80m":[3.0,6.5],"wind_speed_120m":[4,8],"precipitation_probability":[10,40],"visibility":[24140.0,9000.0]}}""")!!
        assertEquals(Weather(12.5, 0.0, 3, 2.1, 5.0, 6.5, 8.0, 40.0, 9000.0), w)
        val gap = FlightWeather.parse("""{"current":{},"hourly":{"wind_speed_120m":[4,null],"visibility":[]}}""")!!
        assertNull(gap.wind120Ms); assertNull(gap.visibilityM); assertNull(gap.tempC)
        for (bad in listOf("", "<html>", "[]", """{"error":true,"reason":"x"}""")) assertNull(FlightWeather.parse(bad))
        assertTrue(FlightWeather.url(here).contains("latitude=38.91&longitude=-120.84&"))
    }

    // ---------------------------------------------------------------- airspace

    private fun cell(ceiling: String, laanc: Int = 1) =
        """{"attributes":{"CEILING":$ceiling,"APT1_NAME":"Sacramento Intl","APT1_FAAID":"SMF","APT1_LAANC":$laanc,"AIRSPACE_1":"C"}}"""
    private fun lines(body: String, at: Long = now) = AirspaceCheck.lines(AirspaceCheck.parse(body)?.let { Saved(it, here, now) }, here, at)

    @Test fun airspaceAnswers() {
        assertEquals(Airspace.Grid(200, "Sacramento Intl (SMF)", "C", true), AirspaceCheck.parse("""{"features":[${cell("200")}]}"""))
        assertTrue(lines("""{"features":[${cell("200")}]}""")[0].contains("200 ft"))
        // between two cells the stricter one counts
        assertTrue(lines("""{"features":[${cell("400")},${cell("0")}]}""")[0].contains("no automatic approval"))
        assertTrue(lines("""{"features":[${cell("200", laanc = 0)}]}""")[0].contains("doesn't take automatic requests"))
        assertTrue(lines("""{"features":[${cell("null")}]}""")[0].contains("no ceiling"))
        assertTrue(lines("""{"features":[]}""").joinToString().contains("B4UFLY"))
        assertTrue(lines(AirspaceCheck.OUTSIDE_US)[0].contains("US only"))
        assertTrue(AirspaceCheck.url(here).contains("where=1%3D1&geometry=-120.83880,38.90710&"))
    }

    @Test fun failedOrOldAirspaceIsUnknownNeverClear() {
        for (bad in listOf("", "<html>", """{"error":{"code":400,"message":"x"}}""")) assertNull(AirspaceCheck.parse(bad))
        assertTrue(lines("""{"error":{}}""")[0].startsWith("Unknown"))
        assertTrue(lines("""{"features":[]}""", now + 25 * 3_600_000)[0].startsWith("Unknown"))
        val far = AirspaceCheck.lines(Saved(Airspace.NoGrid, here, now), LatLon(38.92, -120.8388), now)
        assertTrue(far[0].startsWith("Unknown"))
    }

    // ---------------------------------------------------------------- checklist

    private fun items(t: Telemetry, ticked: Set<String> = emptySet(), w: WeatherCall = call(calm), a: String = "Not in an FAA grid.") =
        Preflight.items(t, ticked, w, a).associate { it.key to it.state }

    @Test fun checklistStates() {
        val good = Telemetry(connected = true, stateFresh = true, batteryPct = 90, homeSet = true, gpsLevel = 5, satellites = 18)
        val s = items(good, setOf("props"))
        assertEquals(CheckState.OK, s["battery"]); assertEquals(CheckState.OK, s["home"]); assertEquals(CheckState.OK, s["gps"]); assertEquals(CheckState.OK, s["weather"])
        assertEquals(CheckState.TICKED, s["props"]); assertEquals(CheckState.TO_DO, s["compass"])
        assertEquals("airspace is never shown as fine", CheckState.LOOK, s["airspace"])
        val poor = items(good.copy(batteryPct = 30, homeSet = false, gpsLevel = 2), w = call(calm.copy(gustMs = 12.0)))
        for (k in listOf("battery", "home", "gps", "weather")) assertEquals(k, CheckState.LOOK, poor[k])
    }

    @Test fun checklistUnknownStaysUnknown() {
        // values left over from a link that went quiet are not live
        for (t in listOf(Telemetry(), Telemetry(connected = true, stateFresh = false, batteryPct = 90, homeSet = true, gpsLevel = 5))) {
            val s = items(t, w = FlightWeather.call(null, here, now, DroneModel.MINI_2), a = "Unknown. Not checked yet.")
            for (k in listOf("battery", "home", "gps", "weather", "airspace")) assertEquals(k, CheckState.UNKNOWN, s[k])
        }
    }

    // ---------------------------------------------------------------- crash reports

    @Test fun crashTextLosesPersonalData() {
        val s = CrashScrub.text("open failed: /storage/emulated/0/Vermin house.kml: ENOENT at 38.9071,-120.8388 for a.b@c.com via https://x.y/z?lat=38.9 sn 1WNBH2K00100AB")
        for (bad in listOf("Vermin", "38.9", "120.8", "a.b@", "x.y", "1WNBH")) assertFalse("$bad left in: $s", s.contains(bad))
        assertTrue(s, s.contains("ENOENT"))
        assertEquals("java.lang.IllegalStateException: Not flying at step 12", CrashScrub.text("java.lang.IllegalStateException: Not flying at step 12"))
    }
}
