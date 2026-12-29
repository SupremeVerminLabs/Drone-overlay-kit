package com.dronesurvey.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PhoneMapTest {
    private fun json(corners: String = """[{"lat":38.9,"lon":-122.6},{"lat":38.9,"lon":-122.598},{"lat":38.898,"lon":-122.598},{"lat":38.898,"lon":-122.6}]""",
                     version: Int = 1, width: Int = 400) =
        """{"format":"dronesurvey-map","version":$version,"name":"North field","createdBy":"test","createdAt":"2026-12-29T00:00:00Z",
           "source":"Overhead picture","date":"2026-12-20","image":"map.webp","width":$width,"height":300,"metresPerPixel":0.43,"corners":$corners}"""

    private fun refused(text: String, why: String) {
        try { PhoneMapReader.parse(text); fail("accepted: $why") } catch (e: PhoneMapException) { assertTrue("${e.message} should say $why", e.message!!.contains(why)) }
    }

    @Test fun readsTheDescription() {
        val (info, image) = PhoneMapReader.parse(json())
        assertEquals("North field", info.name)
        assertEquals("map.webp", image)
        assertEquals(400, info.width)
        assertEquals(38.899, info.centre.lat, 1e-9)
        assertEquals(LatLon(38.9, -122.6), info.corners[0])
    }

    @Test fun refusesWhatIsntAMap() {
        refused("""{"format":"dronesurvey-review","version":1}""", "isn't a phone map")
        refused(json(version = 2), "newer planner")
        refused(json(corners = """[{"lat":38.9,"lon":-122.6}]"""), "four corners")
        refused(json(corners = """[{"lat":95,"lon":-122.6},{"lat":38.9,"lon":-122.598},{"lat":38.898,"lon":-122.598},{"lat":38.898,"lon":-122.6}]"""), "isn't on the map")
        refused(json(corners = """[{"lat":38.9,"lon":-122.6},{"lat":38.9,"lon":-122.0},{"lat":38.898,"lon":-122.0},{"lat":38.898,"lon":-122.6}]"""), "20 km")
        refused(json(corners = """[{"lat":38.9,"lon":-122.6},{"lat":38.9,"lon":-122.6},{"lat":38.898,"lon":-122.6},{"lat":38.898,"lon":-122.6}]"""), "no area")
        refused(json(width = 9000), "8192")
        refused(json().replace("map.webp", "../x"), "doesn't name")
    }

    @Test fun readsTheZipAndChecksThePicture() {
        val f = File.createTempFile("map", ".dsmap")
        fun write(pic: ByteArray) = ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("map.json")); z.write(json().toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("map.webp")); z.write(pic); z.closeEntry()
        }
        write("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray())
        val (info, img) = PhoneMapReader.read(f)
        assertEquals("North field", info.name); assertEquals(16, img.size)
        write("not a picture".toByteArray())
        try { PhoneMapReader.read(f); fail() } catch (e: PhoneMapException) { assertTrue(e.message!!.contains("WebP")) }
        f.writeText("hello")
        try { PhoneMapReader.read(f); fail() } catch (e: PhoneMapException) { assertTrue(e.message!!.contains("not a .dsmap")) }
        f.delete()
    }
}
