package com.dronesurvey.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Review copies (docs/REVIEW_PACKAGE.md) built here byte by byte, then read the way the phone reads them. */
class ReviewPackageTest {

    // ---------------- building copies ----------------

    private fun points(vararg p: FloatArray, colors: List<IntArray> = emptyList()): ByteArray {
        val b = ByteBuffer.allocate(8 + p.size * 16).order(ByteOrder.LITTLE_ENDIAN)
        b.put("DSPT".toByteArray()); b.putInt(p.size)
        p.forEachIndexed { i, q ->
            b.putFloat(q[0]); b.putFloat(q[1]); b.putFloat(q[2])
            val c = colors.getOrNull(i) ?: intArrayOf(10, 20, 30)
            b.put(c[0].toByte()); b.put(c[1].toByte()); b.put(c[2].toByte()); b.put(0)
        }
        return b.array()
    }

    private fun grid(n: Int, z: (Int) -> Float = { it.toFloat() }) = Array(n) { floatArrayOf(it.toFloat(), (it * 2).toFloat(), z(it)) }

    private fun ground(cols: Int, rows: Int, cellM: Float, ox: Float, oy: Float, h: (Int, Int) -> Float): ByteArray {
        val b = ByteBuffer.allocate(24 + cols * rows * 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("DSGR".toByteArray()); b.putInt(cols); b.putInt(rows); b.putFloat(cellM); b.putFloat(ox); b.putFloat(oy)
        for (r in 0 until rows) for (c in 0 until cols) b.putFloat(h(c, r))
        return b.array()
    }

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0)

    private fun json(version: Any = 1, scale: String = "approximate", layers: String = DEFAULT_LAYERS, extra: String = "",
                     origin: String = """{ "lat": 38.9, "lon": -120.8, "altM": 820 }"""): String = """
        { "format": "dronesurvey-review", "version": $version, "name": "Pine Fork", "createdBy": "DroneSurvey Planner 0.7.0",
          "createdAt": "2026-12-27T08:00:00Z", "scale": "$scale", "crs": "EPSG:32610", "origin": $origin,
          "bounds": { "minX": 0, "minY": 0, "minZ": 0, "maxX": 100, "maxY": 50, "maxZ": 30 },
          "layers": $layers, "findings": [] $extra }
    """.trimIndent()

    private fun copy(entries: Map<String, ByteArray>): File {
        val f = File.createTempFile("review", ".dsreview"); f.deleteOnExit()
        ZipOutputStream(f.outputStream()).use { z -> entries.forEach { (k, v) -> z.putNextEntry(ZipEntry(k)); z.write(v); z.closeEntry() } }
        return f
    }

    private fun fullCopy(json: String = json()) = copy(mapOf(
        "review.json" to json.toByteArray(),
        "points.bin" to points(*grid(10)),
        "ground.bin" to ground(4, 2, 25f, 0f, 50f) { c, r -> if (c == 3 && r == 1) Float.NaN else (c + r).toFloat() },
        "coverage.png" to png, "overhead.jpg" to jpeg,
    ))

    private fun refused(f: File, words: String) {
        try { ReviewReader.read(f); fail("expected a refusal containing '$words'") }
        catch (e: ReviewException) { assertTrue("${e.message}", e.message!!.contains(words)) }
    }

    // ---------------- review.json ----------------

    @Test fun readsTheContractShape() {
        val p = ReviewReader.read(fullCopy())
        assertEquals("Pine Fork", p.info.name)
        assertEquals(ReviewScale.APPROXIMATE, p.info.scale)
        assertEquals("EPSG:32610", p.info.crs)
        assertEquals(38.9, p.info.origin!!.lat, 1e-9)
        assertEquals(820.0, p.info.originAltM!!, 1e-9)
        assertEquals(100.0, p.info.bounds.width, 1e-9)
        assertEquals(4, p.layers.size)
        assertTrue(p.problems.isEmpty())
        assertEquals("pts", p.pointLayer!!.id)
        assertEquals("gnd", p.groundLayer!!.id)
        assertEquals("2021-05-01", p.layer("gnd")!!.date)
        assertTrue(p.info.hasLocation)
    }

    @Test fun ignoresUnknownFieldsAndLaterLayerKinds() {
        val layers = """[ { "id": "pts", "kind": "points", "name": "Points", "file": "points.bin", "aligned": true, "colour": "x" },
                          { "id": "mesh", "kind": "mesh", "name": "Mesh", "file": "mesh.glb", "aligned": true } ]"""
        val p = ReviewReader.read(copy(mapOf("review.json" to json(layers = layers, extra = """, "future": { "a": 1 }""").toByteArray(),
            "points.bin" to points(*grid(3)))))
        assertEquals(listOf("pts"), p.info.layers.map { it.id })
    }

    @Test fun refusesANewerMajorVersionButTakesMinorOnes() {
        refused(copy(mapOf("review.json" to json(version = 2).toByteArray())), "newer planner")
        refused(copy(mapOf("review.json" to json(version = "\"2.0\"").toByteArray())), "newer planner")
        val p = ReviewReader.read(copy(mapOf("review.json" to json(version = "1.3").toByteArray(), "points.bin" to points(*grid(2)))))
        assertEquals("Pine Fork", p.info.name)
    }

    @Test fun refusesThingsThatAreNotReviewCopies() {
        val f = File.createTempFile("notzip", ".dsreview"); f.writeText("hello"); f.deleteOnExit()
        refused(f, "not a .dsreview zip")
        refused(copy(mapOf("other.txt" to byteArrayOf(1))), "review.json is missing")
        refused(copy(mapOf("review.json" to json().replace("dronesurvey-review", "something-else").toByteArray())), "format")
        refused(copy(mapOf("review.json" to "{ not json".toByteArray())), "doesn't read")
        refused(copy(mapOf("review.json" to json().replace("\"maxX\": 100", "\"maxX\": 0").toByteArray())), "bounds are empty")
    }

    @Test fun aCopyWithNothingReadableIsRefusedWithTheReason() {
        refused(copy(mapOf("review.json" to json().toByteArray())), "isn't in the copy")
    }

    @Test fun aBrokenLayerIsLeftOutWithAPlainReason() {
        val p = ReviewReader.read(copy(mapOf("review.json" to json().toByteArray(), "points.bin" to points(*grid(4)),
            "ground.bin" to "DSGRjunk".toByteArray(), "coverage.png" to jpeg)))
        assertEquals(listOf("pts"), p.layers.map { it.id })
        assertEquals(3, p.problems.size)  // ground too short, coverage not a PNG, overhead missing
        assertTrue(p.problems.any { it.contains("isn't a PNG") })
        assertTrue(p.problems.any { it.contains("isn't in the copy") })
        assertNull(p.groundLayer)
    }

    @Test fun localScaleHidesFeetAndAcres() {
        val p = ReviewReader.read(copy(mapOf("review.json" to json(scale = "local", origin = "null").toByteArray(), "points.bin" to points(*grid(2)))))
        assertEquals(ReviewScale.LOCAL, p.info.scale)
        assertFalse(p.info.scale.showsDistances)
        assertNull(ReviewWords.sizeLine(p.info))
        assertNull(ReviewWords.scaleBarFt(100.0, p.info.scale))
        assertFalse(p.info.hasLocation)
        // a missing or unknown scale counts as local: never show distances that weren't promised
        assertEquals(ReviewScale.LOCAL, ReviewReader.parseInfo(json(scale = "huge")).scale)
    }

    @Test fun sizeWordsUseFeetAndAcres() {
        val info = ReviewReader.parseInfo(json())
        assertEquals("About 328 × 164 ft, 1.2 acres", ReviewWords.sizeLine(info))
        val surveyed = ReviewReader.parseInfo(json(scale = "surveyed"))
        assertEquals("328 × 164 ft, 1.2 acres", ReviewWords.sizeLine(surveyed))
        assertEquals(50, ReviewWords.scaleBarFt(100.0, ReviewScale.SURVEYED))
    }

    @Test fun onlyAlignedLayersCanBeSwiped() {
        val p = ReviewReader.read(fullCopy())
        // points, ground and coverage are aligned; the overhead picture isn't
        assertEquals(listOf("pts", "gnd", "cov"), p.alignedLayers.map { it.id })
        assertTrue(p.canSwipe)
        val one = """[ { "id": "pts", "kind": "points", "file": "points.bin", "aligned": true },
                       { "id": "img", "kind": "image", "file": "overhead.jpg", "aligned": false } ]"""
        val q = ReviewReader.read(copy(mapOf("review.json" to json(layers = one).toByteArray(), "points.bin" to points(*grid(2)), "overhead.jpg" to jpeg)))
        assertFalse(q.canSwipe)
        assertEquals("Photo points", q.layer("pts")!!.name)
    }

    // ---------------- points ----------------

    @Test fun readsPointsAndColours() {
        val p = ReviewReader.readPoints(ByteArrayInputStream(points(floatArrayOf(1f, 2f, 3f), floatArrayOf(-4f, 5.5f, 6f),
            colors = listOf(intArrayOf(255, 0, 128), intArrayOf(1, 2, 3)))))
        assertEquals(2, p.count)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f, -4f, 5.5f, 6f), p.xyz, 0f)
        assertEquals(0xFFFF0080.toInt(), p.colors[0])
        assertEquals(0xFF010203.toInt(), p.colors[1])
        assertFalse(p.thinned)
    }

    @Test fun thinsPointsEvenlyForThePhone() {
        val p = ReviewReader.readPoints(ByteArrayInputStream(points(*grid(1000))), limit = 100)
        assertEquals(100, p.count)
        assertEquals(1000, p.inFile)
        assertTrue(p.thinned)
        assertEquals(0f, p.xyz[0], 0f)
        assertEquals(990f, p.xyz[99 * 3], 0f)     // spread to the end, not just the first hundred
        assertEquals("Reduced sample: 100 of 1,000 points", ReviewWords.pointsLine(p))
    }

    @Test fun dropsPointsThatAreNotNumbers() {
        val p = ReviewReader.readPoints(ByteArrayInputStream(points(floatArrayOf(1f, 1f, 1f), floatArrayOf(Float.NaN, 0f, 0f), floatArrayOf(2f, 2f, Float.POSITIVE_INFINITY))))
        assertEquals(1, p.count)
    }

    @Test fun refusesBadPointFiles() {
        fun bad(bytes: ByteArray, words: String) {
            try { ReviewReader.readPoints(ByteArrayInputStream(bytes)); fail() } catch (e: ReviewException) { assertTrue(e.message, e.message!!.contains(words)) }
        }
        bad(byteArrayOf(), "empty")
        bad("XXXX\u0001\u0000\u0000\u0000".toByteArray(), "review format")
        bad(points(*grid(5)).copyOf(8 + 16 * 3), "ends early")
        val huge = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put("DSPT".toByteArray()).putInt(ReviewReader.MAX_FILE_POINTS + 1).array()
        bad(huge, "too many")
    }

    // ---------------- ground ----------------

    @Test fun readsGroundRowsFromTheNorthEdge() {
        val g = ReviewReader.readGround(ByteArrayInputStream(ground(3, 2, 2f, 10f, 20f) { c, r -> (r * 10 + c).toFloat() }))
        assertEquals(3, g.cols); assertEquals(2, g.rows)
        assertEquals(2f, g.cellM, 0f); assertEquals(10f, g.originX, 0f); assertEquals(20f, g.originY, 0f)
        assertEquals(0f, g.at(0, 0), 0f); assertEquals(12f, g.at(2, 1), 0f)
        assertNull(ReviewWords.gapLine(g))
    }

    @Test fun thinnedGroundKeepsHolesAsHoles() {
        // 4 x 4 cells thinned to 2 x 2: the north-east block is all no data, the south-west block is 3 of 4 missing
        val g = ReviewReader.readGround(ByteArrayInputStream(ground(4, 4, 1f, 0f, 4f) { c, r ->
            when {
                c >= 2 && r < 2 -> Float.NaN
                c < 2 && r >= 2 && !(c == 0 && r == 2) -> Float.NaN
                else -> 8f
            }
        }), side = 2)
        assertEquals(2, g.cols); assertEquals(2, g.rows); assertEquals(2f, g.cellM, 0f)
        assertEquals(8f, g.at(0, 0), 0f)
        assertTrue("all-missing block stays missing", g.at(1, 0).isNaN())
        assertTrue("mostly-missing block isn't filled", g.at(0, 1).isNaN())
        assertEquals(8f, g.at(1, 1), 0f)
        assertEquals(4, g.fileCols)
        assertEquals("50% of the area has no ground data; those gaps stay empty.", ReviewWords.gapLine(g))
    }

    @Test fun groundWithNoDataIsNotAGroundLayer() {
        val p = ReviewReader.read(copy(mapOf("review.json" to json().toByteArray(), "points.bin" to points(*grid(2)),
            "ground.bin" to ground(2, 2, 1f, 0f, 2f) { _, _ -> Float.NaN })))
        assertNull("no ground data means the missing-ground message, not an empty terrain", p.groundLayer)
    }

    @Test fun refusesImpossibleGround() {
        fun bad(bytes: ByteArray, words: String) {
            try { ReviewReader.readGround(ByteArrayInputStream(bytes)); fail() } catch (e: ReviewException) { assertTrue(e.message, e.message!!.contains(words)) }
        }
        bad(ground(0, 2, 1f, 0f, 0f) { _, _ -> 0f }, "impossible size")
        bad(ground(2, 2, 0f, 0f, 0f) { _, _ -> 0f }, "cell size")
        bad(ground(3, 3, 1f, 0f, 0f) { _, _ -> 0f }.copyOf(24 + 12 * 2), "ends early")
    }

    // ---------------- zip safety ----------------

    @Test fun aSmallZipThatUnpacksHugeIsStopped() {
        // 64 MB of zeros squeezes to a few hundred KB; as a picture it passes the 40 MB picture cap check only if not capped
        val zeros = ByteArray(64 * 1024 * 1024).also { it[0] = 0x89.toByte(); it[1] = 'P'.code.toByte(); it[2] = 'N'.code.toByte(); it[3] = 'G'.code.toByte() }
        val layers = """[ { "id": "pts", "kind": "points", "file": "points.bin", "aligned": true },
                          { "id": "cov", "kind": "coverage", "file": "coverage.png", "aligned": true } ]"""
        val f = copy(mapOf("review.json" to json(layers = layers).toByteArray(), "points.bin" to points(*grid(2)), "coverage.png" to zeros))
        assertTrue(f.length() < 2L * 1024 * 1024)
        val p = ReviewReader.read(f)
        assertEquals(listOf("pts"), p.layers.map { it.id })
        assertTrue(p.problems.single().contains("too big"))
    }

    // ---------------- drawing ----------------

    @Test fun heightColoursRunBlueToPink() {
        assertEquals(0xFF2A5BD7.toInt(), ReviewColors.height(0.0))
        assertEquals(0xFFFF5FA8.toInt(), ReviewColors.height(1.0))
        assertNotEquals(ReviewColors.height(0.3), ReviewColors.height(0.7))
    }

    @Test fun rendererDrawsNearerPointsOnTop() {
        val b = ReviewBounds(-10.0, -10.0, -10.0, 10.0, 10.0, 10.0)
        // two points on the same line of sight from straight above: the higher one is nearer the camera
        val s = Splats(floatArrayOf(0f, 0f, -5f, 0f, 0f, 5f), intArrayOf(0xFF0000FF.toInt(), 0xFFFF0000.toInt()), 2)
        val img = ReviewRender.render(s, b, OrbitView.OVERHEAD, 41, 41, 3, 0)
        assertEquals(0xFFFF0000.toInt(), img[20 * 41 + 20])
        assertEquals("the background stays where nothing is drawn", 0, img[0])
    }

    @Test fun overheadViewIsNorthUpEastRight() {
        val b = ReviewBounds(-10.0, -10.0, 0.0, 10.0, 10.0, 1.0)
        val s = Splats(floatArrayOf(8f, 8f, 0f), intArrayOf(0xFF00FF00.toInt()), 1)
        val img = ReviewRender.render(s, b, OrbitView.OVERHEAD, 100, 100, 1, 0)
        val k = img.indexOfFirst { it != 0 }
        assertTrue("north-east point lands top right", k % 100 > 50 && k / 100 < 50)
    }

    @Test fun orbitLimitsTiltAndZoom() {
        val v = OrbitView.DEFAULT.orbit(0f, 10_000f).zoomBy(1000f)
        assertEquals(OrbitView.MAX_PITCH, v.pitchDeg, 1e-9)
        assertEquals(OrbitView.MAX_ZOOM, v.zoom, 1e-9)
        val w = OrbitView.DEFAULT.orbit(0f, -10_000f).zoomBy(0.0001f)
        assertEquals(OrbitView.MIN_PITCH, w.pitchDeg, 1e-9)
        assertEquals(OrbitView.MIN_ZOOM, w.zoom, 1e-9)
        assertTrue(OrbitView.DEFAULT.orbit(2000f, 0f).yawDeg in 0.0..360.0)
    }

    @Test fun groundSplatsLeaveHolesOut() {
        val g = ReviewReader.readGround(ByteArrayInputStream(ground(3, 1, 2f, 0f, 2f) { c, _ -> if (c == 1) Float.NaN else 1f }))
        val s = ReviewRender.groundSplats(g)
        assertEquals(2, s.count)
        assertEquals(1f, s.xyz[0], 0f); assertEquals(1f, s.xyz[1], 0f)   // first cell centre
        assertEquals(5f, s.xyz[3], 0f)                                    // third cell centre
        assertEquals(2f, s.worldSize, 0f)
    }

    @Test fun overheadGroundMarksNoDataAndOverheadPointsLeaveGapsClear() {
        val b = ReviewBounds(0.0, 0.0, 0.0, 4.0, 2.0, 1.0)
        val g = ReviewReader.readGround(ByteArrayInputStream(ground(2, 1, 2f, 0f, 2f) { c, _ -> if (c == 1) Float.NaN else 1f }))
        val r = ReviewRender.overheadGround(g, b, 40)
        assertEquals(40, r.width); assertEquals(20, r.height)
        assertTrue(r.pixels[10 * 40 + 35] == ReviewRender.NO_DATA_A || r.pixels[10 * 40 + 35] == ReviewRender.NO_DATA_B)
        assertEquals(0xFF, r.pixels[10 * 40 + 5] ushr 24)
        val p = ReviewReader.readPoints(ByteArrayInputStream(points(floatArrayOf(0.5f, 1.5f, 0f), floatArrayOf(0.5f, 1.5f, 1f),
            colors = listOf(intArrayOf(0, 0, 255), intArrayOf(255, 0, 0)))))
        val o = ReviewRender.overheadPoints(p, b, 4)
        assertEquals(0xFFFF0000.toInt(), o.pixels[0])       // the higher point wins, top-left is north-west
        assertEquals(0, o.pixels[o.pixels.size - 1])         // nothing there: see-through, not filled
    }

    @Test fun dividerStaysInsideThePicture() {
        assertEquals(0, ReviewRender.dividerColumn(-1f, 200))
        assertEquals(100, ReviewRender.dividerColumn(0.5f, 200))
        assertEquals(200, ReviewRender.dividerColumn(3f, 200))
    }

    // ---------------- screen choices ----------------

    @Test fun swipeStartsWithPhotosAgainstGroundAndSkipsUnalignedLayers() {
        val p = ReviewReader.read(fullCopy())
        assertEquals("pts" to "gnd", ReviewChoices.swipePair(p))
        // cycling the left side never lands on the right side's layer or on the unaligned picture
        assertEquals("cov", ReviewChoices.nextAligned(p, "pts", "gnd"))
        assertEquals("pts", ReviewChoices.nextAligned(p, "cov", "gnd"))
        assertTrue(ReviewChoices.differentYears(p, "pts", "gnd"))
        assertFalse(ReviewChoices.differentYears(p, "pts", "cov"))
        assertEquals("Ground 2021", ReviewChoices.label(p.layer("gnd")!!))
        assertEquals("Photo points 2026", ReviewChoices.label(p.layer("pts")!!))
        assertEquals("img", ReviewChoices.nextAny(p, "cov"))
    }

    @Test fun groundTabIsOfferedEvenWithoutGround() {
        val one = """[ { "id": "pts", "kind": "points", "file": "points.bin", "aligned": true } ]"""
        val p = ReviewReader.read(copy(mapOf("review.json" to json(layers = one).toByteArray(), "points.bin" to points(*grid(2)))))
        assertEquals(listOf(ReviewTab.POINTS, ReviewTab.GROUND, ReviewTab.COMPARE), ReviewChoices.tabs(p))
        assertNull(p.groundLayer)
        assertNull(ReviewChoices.swipePair(p))
        assertEquals(ReviewTab.POINTS, ReviewChoices.firstTab(p))
    }

    companion object {
        private val DEFAULT_LAYERS = """[
            { "id": "pts", "kind": "points", "name": "Photo points", "file": "points.bin", "source": "Photos", "date": "2026-11-02", "aligned": true, "notes": "" },
            { "id": "gnd", "kind": "ground", "name": "Ground 2021", "file": "ground.bin", "source": "USGS 3DEP", "date": "2021-05-01", "aligned": true, "notes": "" },
            { "id": "cov", "kind": "coverage", "name": "Coverage", "file": "coverage.png", "source": "", "date": null, "aligned": true, "notes": "" },
            { "id": "img", "kind": "image", "name": "Overhead", "file": "overhead.jpg", "source": "", "date": null, "aligned": false, "notes": "" }
        ]"""
    }
}
