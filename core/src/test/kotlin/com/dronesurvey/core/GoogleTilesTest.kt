package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleTilesTest {
    @Test fun sessionAndCopyrightAreReadFromGooglesAnswers() {
        assertEquals("AJVsH2x", GoogleTiles.parseSession("""{ "session": "AJVsH2x", "expiry": "1700000000", "tileWidth": 256 }"""))
        assertNull(GoogleTiles.parseSession("""{"error":{"code":403}}"""))
        assertEquals("Imagery ©2027 Google, Maxar", GoogleTiles.parseCopyright("""{"copyright":"Imagery ©2027 Google, Maxar","maxZoomRects":[]}"""))
        assertNull(GoogleTiles.parseCopyright("""{"copyright":""}"""))
    }

    @Test fun addressesCarryTheSessionAndKeyEncodedAndKeepMapLibresTokens() {
        val t = GoogleTiles.tiles("s+1", "k&2")
        assertTrue(t.startsWith("https://tile.googleapis.com/v1/2dtiles/{z}/{x}/{y}?"))
        assertTrue(t.endsWith("session=s%2B1&key=k%262"))
        assertTrue(GoogleTiles.viewportUrl("s", "k", 30, 39.0, 38.9, -120.8, -120.9).contains("&zoom=22&north=39.000000&south=38.900000"))
        assertEquals("https://tile.googleapis.com/v1/createSession?key=abc", GoogleTiles.sessionUrl("abc"))
    }

    @Test fun neverABackgroundInTheStyleOrAnOfflineDownload() {
        assertNull(MapLayers.byId(GoogleTiles.ID))   // needs a session at run time; Google's terms bar saving tiles
        assertNull(OfflineCatalog.byId(GoogleTiles.ID))
        assertEquals("Google refused the key", GoogleTiles.problem(403))
        assertFalse(GoogleTiles.problem(500).contains("refused"))
    }
}
