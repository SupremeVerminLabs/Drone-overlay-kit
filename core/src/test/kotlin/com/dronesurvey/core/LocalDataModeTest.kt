package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDataModeTest {
    @Test fun offNamesTheModeNotTheInternet() {
        val s = LocalDataMode.off(LocalDataMode.lookupName("weather"))
        assertEquals("The weather lookup is off: Local data mode is on (Menu › Settings).", s)
        assertFalse(s.contains("internet", ignoreCase = true))
    }

    @Test fun everyLookupHasAName() {
        for (n in listOf("weather", "airspace", "tfrs", "traffic")) assertTrue(n, LocalDataMode.lookupName(n) != "This online lookup")
        assertEquals("This online lookup", LocalDataMode.lookupName("something new"))
    }

    @Test fun captionSaysDjiStillTalks() = assertTrue(LocalDataMode.CAPTION.contains("DJI's SDK still talks to DJI"))
}
