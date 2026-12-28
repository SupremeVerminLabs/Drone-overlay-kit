package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlyabilityTest {
    private val mini = Flyability.limits(DroneModel.MINI_2)
    private val air = Flyability.limits(DroneModel.MAVIC_AIR_2)
    private fun hour(w10: Double = 2.0, w80: Double? = 3.0, w120: Double? = 3.5, gust: Double? = 4.0, prob: Int? = 0, mm: Double? = 0.0,
                     code: Int? = 0, t: Double? = 15.0, vis: Double? = 20_000.0, day: Boolean? = true) =
        ForecastHour(0, w10, w80, w120, gust, prob, mm, code, t, vis, day)

    @Test fun calmDayIsGood() = assertEquals(Flyable.GOOD, Flyability.judge(hour(), mini).level)

    @Test fun windAtHeightCountsNotJustAtTheGround() {
        val v = Flyability.judge(hour(w10 = 3.0, w120 = 11.5), mini)
        assertEquals(Flyable.NOT_ADVISED, v.level)
        assertTrue(v.reasons.first().contains("at 120 m"))
    }

    @Test fun theAir2HasTheLowerWindLimit() {
        val h = hour(w120 = 9.0)
        assertEquals(Flyable.CAUTION, Flyability.judge(h, mini).level)
        assertEquals(Flyable.NOT_ADVISED, Flyability.judge(h, air).level)
    }

    @Test fun gustsRainColdAndDarkAreCautions() {
        assertEquals(Flyable.CAUTION, Flyability.judge(hour(gust = 9.0), mini).level)
        assertEquals(Flyable.CAUTION, Flyability.judge(hour(prob = 40), mini).level)
        assertEquals(Flyable.CAUTION, Flyability.judge(hour(t = 3.0), mini).level)
        assertEquals(Flyable.CAUTION, Flyability.judge(hour(day = false), mini).level)
        assertEquals(Flyable.CAUTION, Flyability.judge(hour(vis = 3000.0), mini).level)
    }

    @Test fun realRainStormsAndFreezingAreNotAdvised() {
        assertEquals(Flyable.NOT_ADVISED, Flyability.judge(hour(mm = 1.2), mini).level)
        assertEquals(Flyable.NOT_ADVISED, Flyability.judge(hour(code = 95), mini).level)
        assertEquals(Flyable.NOT_ADVISED, Flyability.judge(hour(t = -2.0), mini).level)
        assertEquals(Flyable.GOOD, Flyability.judge(hour(t = -2.0), air).level)
        assertEquals(Flyable.CAUTION, Flyability.judge(hour(t = -7.0), air).level)
    }

    @Test fun missingValuesAreNotGuessed() {
        val v = Flyability.judge(ForecastHour(0, null, null, null, null, null, null, null, null, null, null), mini)
        assertEquals(Flyable.GOOD, v.level)
        assertTrue(v.reasons.isEmpty())
    }

    @Test fun theRequestCarriesOnlyARoundedPosition() {
        val u = Flyability.forecastUrl(LatLon(38.907123, -120.838812))
        assertTrue(u.startsWith("https://api.open-meteo.com/v1/forecast?latitude=38.91&longitude=-120.84&"))
        assertTrue("wind_speed_120m" in u && "wind_speed_unit=ms" in u)
        assertFalse("38.907" in u)
    }

    @Test fun parsesOpenMeteosHourlyAnswer() {
        val json = """{"latitude":38.9,"longitude":-120.84,"hourly_units":{},"hourly":{"time":[1766962800,1766966400],
            "wind_speed_10m":[2.1,null],"wind_speed_80m":[4.5,5.0],"wind_speed_120m":[5.2,6.1],"wind_gusts_10m":[6.0,7.5],
            "precipitation_probability":[10,55],"precipitation":[0.0,0.3],"weather_code":[3,61],"temperature_2m":[8.4,7.9],
            "visibility":[24140.0,9000.0],"is_day":[1,0]}}"""
        val h = Flyability.parse(json)
        assertEquals(2, h.size)
        assertEquals(1766966400L, h[1].epochSec)
        assertEquals(null, h[1].wind10Ms)
        assertEquals(6.1, h[1].wind120Ms!!, 1e-9)
        assertEquals(55, h[1].precipProbPct)
        assertEquals(false, h[1].isDay)
    }

    @Test(expected = IllegalArgumentException::class)
    fun anErrorAnswerIsAnError() { Flyability.parse("""{"error":true,"reason":"Latitude must be in range"}""") }
}
