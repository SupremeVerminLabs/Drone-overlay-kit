package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FlightTestsTest {
    private val sample = """
        # Testing

        Intro text that is no check.

        ## On the bench (propellers OFF)

        1. **Key and connection:** plug the RC-N1 in.
           The top bar names the drone.
        4a. **Tilt above level:** press Level, then up.
        Some closing words.

        ## Demo
        - **Land:** hold to confirm.
        - Plain bullet with no bold title at all, which runs on for quite a long way so that it needs cutting short somewhere

        ### In the air
        B1. **Cutout (U02):** rotate the phone.
    """.trimIndent()

    @Test fun parsesNumberedLetteredAndBulletChecks() {
        val s = FlightTests.parse(sample)
        assertEquals(listOf("On the bench (propellers OFF)", "Demo", "Demo › In the air"), s.map { it.title })
        val bench = s[0].checks
        assertEquals(listOf("1", "4a"), bench.map { it.id })
        assertEquals("Key and connection", bench[0].title)
        assertEquals("plug the RC-N1 in. The top bar names the drone.", bench[0].text)
        assertEquals(listOf("•1", "•2"), s[1].checks.map { it.id })
        assertTrue(s[1].checks[1].title.endsWith("…"))
        assertEquals("Cutout (U02)", s[2].checks[0].title)
        assertEquals("Demo › In the air|B1", s[2].checks[0].key(s[2].title))
    }

    @Test fun answersRoundTripAndReport() {
        val s = FlightTests.parse(sample)
        val a = mapOf(
            s[0].checks[0].key(s[0].title) to CheckAnswer(CheckResult.PASS, "named Mavic Air 2", 1_766_600_000_000),
            s[2].checks[0].key(s[2].title) to CheckAnswer(CheckResult.FAIL, "rail clipped\non the left", 1_766_600_060_000),
        )
        assertEquals(a, FlightTests.answersFromJson(FlightTests.answersToJson(a)))
        assertEquals(emptyMap<String, CheckAnswer>(), FlightTests.answersFromJson("not json"))
        val r = FlightTests.report(s, a, "0.2.400", "DJI Mavic Air 2", 1_766_600_100_000)
        assertTrue(r.contains("2 of 5 checks answered: 1 pass, 1 fail, 0 skipped."))
        assertTrue(r.indexOf("## Fail") < r.indexOf("## Pass"))
        assertTrue(r.contains("- **B1 Cutout (U02)** (Demo › In the air, 2025-12-24 18:14 UTC): rail clipped on the left"))
    }

    @Test fun theRealFileHasItsChecks() {
        // found when the tests run in the repo (core/ is one below docs/)
        val f = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }.map { File(it, "docs/FLIGHT_TESTS.md") }.firstOrNull { it.exists() } ?: return
        val s = FlightTests.parse(f.readText())
        val ids = s.flatMap { it.checks }.map { it.id }
        assertTrue("sections: ${s.size}", s.size >= 10)
        for (id in listOf("B1", "S1", "M1", "Q1", "C1", "P1")) assertTrue("$id missing", id in ids)
        assertTrue(s.all { sec -> sec.checks.all { it.title.isNotBlank() && it.text.isNotBlank() } })
    }
}
