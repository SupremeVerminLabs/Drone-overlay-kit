package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** Second phone (docs/COMPANION.md): wire format, pairing, camera hand-off and path checks. */
class CompanionTest {
    private val home = LatLon(38.9071, -120.8388)

    // ---------------- wire ----------------

    @Test fun framesRoundTrip() {
        val buf = ByteArrayOutputStream()
        val out = DataOutputStream(buf)
        CompanionWire.write(out, CompanionWire.msg("hello", "code" to "012345", "name" to "Sam \"S\" phone", "n" to 3, "x" to 1.25, "l" to listOf(1, 2)))
        CompanionWire.write(out, CompanionFrame.Video(byteArrayOf(1, 2, 3)))
        val input = DataInputStream(ByteArrayInputStream(buf.toByteArray()))
        val a = CompanionWire.read(input) as CompanionFrame.Json
        assertEquals("hello", a.type)
        assertEquals("012345", a.msg["code"])
        assertEquals("Sam \"S\" phone", a.msg["name"])
        assertEquals(1.25, (a.msg["x"] as Number).toDouble(), 1e-9)
        val v = CompanionWire.read(input) as CompanionFrame.Video
        assertEquals(3, v.jpeg.size)
        assertNull(CompanionWire.read(input))
    }

    @Test(expected = IOException::class)
    fun hugeFrameIsRefused() {
        val buf = ByteArrayOutputStream()
        DataOutputStream(buf).apply { writeByte('V'.code); writeInt(CompanionWire.MAX_PAYLOAD + 1) }
        CompanionWire.read(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
    }

    @Test(expected = IOException::class)
    fun unknownFrameTypeIsRefused() {
        val buf = ByteArrayOutputStream()
        DataOutputStream(buf).apply { writeByte('X'.code); writeInt(0) }
        CompanionWire.read(DataInputStream(ByteArrayInputStream(buf.toByteArray())))
    }

    @Test fun telemetryRoundTrip() {
        val t = DemoFlight(home).at(20.0)
        val m = TelemetryWire.encode(t, "2", listOf("1", "2", "4"), 1234L).msg
        val back = TelemetryWire.decode(m)
        assertEquals(t.position!!.lat, back.position!!.lat, 1e-6)
        assertEquals(t.heightM!!, back.heightM!!, 0.06)
        assertEquals(t.batteryPct, back.batteryPct)
        assertEquals(t.flying, back.flying)
        assertEquals(t.windWarning, back.windWarning)
        assertEquals("2", TelemetryWire.zoom(m))
        assertEquals(listOf("1", "2", "4"), TelemetryWire.zoomSteps(m))
    }

    // ---------------- pairing ----------------

    @Test fun qrRoundTrip() {
        val p = PairInfo(listOf("192.168.43.1", "10.0.0.5"), 47471, "004213", "Pilot & co")
        val back = PairInfo.fromQr(p.toQr())!!
        assertEquals(p, back)
    }

    @Test fun qrRefusesPublicAddressesAndBadCodes() {
        assertNull(PairInfo.fromQr("dscompanion:2?a=8.8.8.8&p=47470&c=123456&n=x"))
        assertNull(PairInfo.fromQr("dscompanion:2?a=192.168.1.4&p=47470&c=12345&n=x"))
        assertNull(PairInfo.fromQr("dscompanion:2?a=192.168.1.4&p=80&c=123456&n=x"))
        assertNull(PairInfo.fromQr("dscompanion:3?a=192.168.1.4&p=47470&c=123456&n=x"))
        assertNull(PairInfo.fromQr("http://192.168.1.4:47470/"))
        // public addresses are dropped, private ones kept
        assertEquals(listOf("172.20.1.2"), PairInfo.fromQr("dscompanion:2?a=1.2.3.4,172.20.1.2&p=47470&c=123456&n=")!!.addresses)
    }

    @Test fun nearbyInfoCarriesKeyAndOwnWifiButNoCode() {
        val fp = "ab".repeat(32)
        val p = PairInfo(emptyList(), 47470, "123456", "Pilot", fp = fp, ssid = "AndroidShare_1234", pass = "pa ss&word=1", wpa3 = true)
        val near = PairInfo.fromQr(p.nearby().toQr())!!
        assertEquals("", near.code)
        assertEquals(fp, near.fp)
        assertEquals("AndroidShare_1234", near.ssid)
        assertEquals("pa ss&word=1", near.pass)
        assertTrue(near.wpa3)
        assertEquals(p, PairInfo.fromQr(p.toQr()))
        // no address and no Wi-Fi of its own: nothing to join
        assertNull(PairInfo.fromQr(p.copy(ssid = null).toQr()))
        // a bad key fingerprint is dropped, not trusted
        assertNull(PairInfo.fromQr("dscompanion:2?a=192.168.1.4&p=47470&c=&n=x&f=zz")!!.fp)
        assertTrue(PairInfo.olderVersion("dscompanion:1?a=192.168.1.4&p=47470&c=123456&n=x"))
        assertFalse(PairInfo.olderVersion(p.toQr()))
    }

    @Test fun pairingKeys() {
        val k = Pairing.newKey()
        assertEquals(32, k.length)
        assertTrue(Pairing.sameKey(k, String(k.toCharArray())))
        assertFalse(Pairing.sameKey(k, Pairing.newKey()))
        assertFalse(Pairing.sameKey(null, k))
        assertFalse(Pairing.sameKey("", ""))
    }

    @Test fun typedAddress() {
        assertEquals(PairInfo(listOf("192.168.43.1"), 47470, "123456", ""), PairInfo.typed(" 192.168.43.1 ", "123 456"))
        assertEquals(47472, PairInfo.typed("192.168.43.1:47472", "123456")!!.port)
        assertNull(PairInfo.typed("192.168.43.1:9999", "123456"))
        assertNull(PairInfo.typed("example.com", "123456"))
    }

    @Test fun privateAddresses() {
        assertTrue(Pairing.isPrivateIpv4("10.1.2.3"))
        assertTrue(Pairing.isPrivateIpv4("172.31.0.1"))
        assertFalse(Pairing.isPrivateIpv4("172.32.0.1"))
        assertTrue(Pairing.isPrivateIpv4("192.168.0.1"))
        assertFalse(Pairing.isPrivateIpv4("192.169.0.1"))
        assertFalse(Pairing.isPrivateIpv4("192.168.01.1"))
        assertFalse(Pairing.isPrivateIpv4("192.168.0"))
        repeat(50) { assertTrue(Pairing.isCode(Pairing.newCode())) }
    }

    // ---------------- camera hand-off ----------------

    @Test fun viewOnlyNeverGivesTheCamera() {
        val h = CameraHandoff()
        h.ask()
        assertFalse(h.asked)
        assertNotNull(h.give(100_000))
        assertNotNull(h.allow(CameraAsk.TILT, 100_000, 10, -30.0))
        assertEquals(CameraHolder.MAIN, h.holder)
    }

    @Test fun askIsOnlyASuggestionUntilThePilotGives() {
        val h = CameraHandoff(); h.setMode(CompanionMode.SHARED)
        h.ask()
        assertTrue(h.asked)
        assertEquals(CameraHolder.MAIN, h.holder)
        assertEquals(CameraHandoff.NOT_GIVEN, h.allow(CameraAsk.TILT, 100_000, 20, -30.0))
        assertNull(h.give(100_000))
        assertEquals(CameraHolder.SECOND, h.holder)
        assertFalse(h.asked)
        assertNull(h.allow(CameraAsk.TILT, 100_100, 20, -30.0))
        // shutter needs Full remote camera
        assertNotNull(h.allow(CameraAsk.PHOTO, 100_200, 20))
    }

    @Test fun giveOnlyWhileTheCameraIsStill() {
        val h = CameraHandoff(); h.setMode(CompanionMode.SHARED)
        h.mainActed(100_000)
        assertNotNull(h.give(101_000))
        assertEquals(CameraHolder.MAIN, h.holder)
        assertNull(h.give(100_000 + CameraHandoff.BUSY_MS))
        assertEquals(CameraHolder.SECOND, h.holder)
    }

    @Test fun pilotMovingTheCameraPausesAsksButKeepsTheGrant() {
        val h = CameraHandoff(); h.setMode(CompanionMode.SHARED); h.give(100_000)
        h.mainActed(100_300)
        assertEquals(CameraHolder.SECOND, h.holder)
        assertEquals(CameraHandoff.BUSY, h.allow(CameraAsk.TILT, 100_400, 20, -20.0))
        assertEquals(CameraHandoff.BUSY, h.allow(CameraAsk.ZOOM, 102_000, 20))
        // the camera has been still for 2 s: asks go through again, no new grant needed
        assertNull(h.allow(CameraAsk.TILT, 102_300, 20, -20.0))
        // the pilot takes it back at any time
        assertTrue(h.takeBack())
        assertEquals(CameraHolder.MAIN, h.holder)
        assertEquals(CameraHandoff.NOT_GIVEN, h.allow(CameraAsk.TILT, 103_000, 20, -20.0))
    }

    @Test fun staleAndTooFastCommandsAreDropped() {
        val h = CameraHandoff(); h.setMode(CompanionMode.FULL); h.give(100_000)
        assertNotNull(h.allow(CameraAsk.TILT, 100_000, CameraHandoff.STALE_MS + 1, -10.0))
        assertNull(h.allow(CameraAsk.TILT, 100_000, 0, -10.0))
        assertNotNull(h.allow(CameraAsk.TILT, 100_050, 0, -11.0))
        assertNull(h.allow(CameraAsk.TILT, 100_150, 0, -12.0))
        assertNull(h.allow(CameraAsk.PHOTO, 100_200, 0))
        assertNotNull(h.allow(CameraAsk.PHOTO, 100_700, 0))
        assertNull(h.allow(CameraAsk.PHOTO, 101_300, 0))
    }

    @Test fun droppingToViewOnlyOrLosingTheLinkTakesTheCameraBack() {
        val h = CameraHandoff(); h.setMode(CompanionMode.SHARED); h.give(100_000)
        assertTrue(h.setMode(CompanionMode.VIEW))
        assertEquals(CameraHolder.MAIN, h.holder)
        h.setMode(CompanionMode.SHARED); h.give(200_000)
        h.linkLost()
        assertEquals(CameraHolder.MAIN, h.holder)
    }

    @Test fun remoteGimbalWheelPausesTheSecondPhone() {
        val h = CameraHandoff(); h.setMode(CompanionMode.SHARED); h.give(100_000)
        h.allow(CameraAsk.TILT, 100_000, 0, -30.0)
        // the gimbal on its way there: not the wheel
        assertFalse(h.gimbalReport(-12.0, true, 100_500))
        // settled where asked
        assertFalse(h.gimbalReport(-29.0, true, 102_000))
        // later it moves on its own: the pilot rolled the wheel; the second phone keeps the camera but is paused
        assertTrue(h.gimbalReport(-50.0, true, 103_000))
        assertEquals(CameraHolder.SECOND, h.holder)
        assertEquals(CameraHandoff.BUSY, h.allow(CameraAsk.TILT, 103_500, 0, -40.0))
        // the wheel stopped at -50: no new pause
        assertFalse(h.gimbalReport(-50.0, true, 104_600))
        assertNull(h.allow(CameraAsk.TILT, 105_100, 0, -40.0))
    }

    @Test fun wheelWithTheMainPhoneHoldingBlocksGive() {
        val h = CameraHandoff(); h.setMode(CompanionMode.SHARED)
        h.gimbalReport(-10.0, true, 100_000)
        h.gimbalReport(-25.0, true, 100_200)
        assertNotNull(h.give(101_000))
        h.gimbalReport(-25.0, true, 102_100)
        assertNull(h.give(102_300))
    }

    @Test fun unreportedGimbalNeverCounts() {
        val h = CameraHandoff(); h.setMode(CompanionMode.SHARED); h.give(100_000)
        h.allow(CameraAsk.TILT, 100_000, 0, -30.0)
        assertFalse(h.gimbalReport(-80.0, false, 110_000))
        assertEquals(CameraHolder.SECOND, h.holder)
        assertNull(h.allow(CameraAsk.TILT, 110_100, 0, -20.0))
    }

    // ---------------- requested paths ----------------

    private fun path(vararg en: Pair<Double, Double>, agl: Double = 40.0) =
        PathRequest("p1", en.map { (e, n) -> Geo.fromEastNorth(home, e, n) }, agl, "Sam")

    @Test fun pathMessageRoundTrip() {
        val r = path(0.0 to 50.0, 100.0 to 50.0, 100.0 to 150.0)
        val back = PathRequest.fromMsg(r.toMsg().msg, "Sam")!!
        assertEquals(r.points.size, back.points.size)
        assertEquals(r.points[1].lat, back.points[1].lat, 1e-6)
        assertEquals(40.0, back.aglM, 1e-9)
        assertNull(PathRequest.problem(back, home))
    }

    @Test fun pathProblems() {
        assertNotNull(PathRequest.problem(path(0.0 to 50.0), home))
        assertNotNull(PathRequest.problem(path(0.0 to 50.0, 10.0 to 50.0, agl = 10.0), home))
        assertNotNull(PathRequest.problem(path(0.0 to 50.0, 2500.0 to 50.0), home))
        assertNotNull(PathRequest.problem(path(0.0 to 50.0, 10.0 to 50.0), null))
    }

    private fun input(r: PathRequest, left: Int? = 900, wind: Int? = 0, pilot: LatLon? = home) =
        PathCheck.Input(r, home, home, pilot, left, 80, wind)

    @Test fun flatGroundAllGood() {
        val r = path(0.0 to 50.0, 100.0 to 50.0, 100.0 to 150.0)
        val lines = PathCheck.run(input(r)) { 500.0 }
        fun line(t: String) = lines.first { it.title == t }
        assertEquals(CheckStatus.OK, line("Ground clearance").status)
        assertTrue(line("Ground clearance").text.contains("131 ft"))
        assertEquals(CheckStatus.OK, line("Height above takeoff").status)
        assertEquals(CheckStatus.UNKNOWN, line("Trees and buildings").status)
        assertEquals(CheckStatus.UNKNOWN, line("Obstacles on the path").status)
        assertEquals(CheckStatus.OK, line("Wind").status)
        assertEquals(CheckStatus.OK, line("Battery").status)
        assertEquals(CheckStatus.OK, line("Line of sight").status)
        // never a made-up percentage
        assertTrue(lines.none { it.text.contains('%') && it.title != "Battery" })
    }

    @Test fun noGroundHeightsSayUnknown() {
        val r = path(0.0 to 50.0, 100.0 to 50.0)
        val lines = PathCheck.run(input(r, left = null, wind = null, pilot = null)) { null }
        for (t in listOf("Ground clearance", "Wind", "Battery", "Line of sight")) assertEquals(t, CheckStatus.UNKNOWN, lines.first { it.title == t }.status)
    }

    @Test fun ridgeBetweenPointsIsAProblem() {
        val r = path(0.0 to 0.0, 200.0 to 0.0)
        // a 50 m ridge halfway along, flat elsewhere: the straight line at 40 m over the ends hits it
        val ridge = Geo.fromEastNorth(home, 100.0, 0.0)
        val lines = PathCheck.run(input(r)) { p -> if (Geo.distanceM(p, ridge) < 15.0) 550.0 else 500.0 }
        assertEquals(CheckStatus.PROBLEM, lines.first { it.title == "Ground clearance" }.status)
    }

    @Test fun hillBlocksLineOfSight() {
        val r = path(300.0 to 0.0, 300.0 to 100.0, agl = 20.0)
        // a 60 m hill between the pilot and the path
        val lines = PathCheck.run(input(r)) { p -> val (e, _) = Geo.toEastNorth(home, p); if (e in 120.0..180.0) 560.0 else 500.0 }
        val los = lines.first { it.title == "Line of sight" }
        assertEquals(CheckStatus.CAUTION, los.status)
        assertTrue(los.text.contains("hills block"))
    }

    @Test fun batteryShortIsAProblemAndWindWarns() {
        val r = path(0.0 to 50.0, 800.0 to 50.0, 800.0 to 900.0)
        val lines = PathCheck.run(input(r, left = 120, wind = 1)) { 500.0 }
        assertEquals(CheckStatus.PROBLEM, lines.first { it.title == "Battery" }.status)
        assertEquals(CheckStatus.CAUTION, lines.first { it.title == "Wind" }.status)
        assertEquals(CheckStatus.PROBLEM, PathCheck.worst(lines))
    }

    @Test fun lookupsAreFewAndCoverThePath() {
        val r = path(0.0 to 50.0, 400.0 to 50.0, 400.0 to 450.0, 0.0 to 450.0)
        val l = PathCheck.lookups(input(r))
        assertTrue("${l.size} lookups", l.size in 10..250)
        val keys = l.map { PathCheck.cellKey(it) }.toSet()
        assertTrue(r.points.all { PathCheck.cellKey(it) in keys })
    }

    // ---------------- live stream ----------------

    private fun nal(type: Int, len: Int = 6, four: Boolean = true) =
        (if (four) byteArrayOf(0, 0, 0, 1) else byteArrayOf(0, 0, 1)) + byteArrayOf((0x60 or type).toByte()) + ByteArray(len) { 0x11 }

    @Test fun liveFrameRoundTrips() {
        val data = nal(H264.SPS) + nal(H264.PPS) + nal(H264.IDR, 300)
        val o = ByteArrayOutputStream()
        CompanionWire.write(DataOutputStream(o), CompanionFrame.Live(1_234_567L, data))
        CompanionWire.write(DataOutputStream(o), CompanionWire.msg("picture", "mode" to "live"))
        val i = DataInputStream(ByteArrayInputStream(o.toByteArray()))
        val f = CompanionWire.read(i) as CompanionFrame.Live
        assertEquals(1_234_567L, f.atMs)
        assertTrue(f.data.contentEquals(data))
        assertEquals("picture", (CompanionWire.read(i) as CompanionFrame.Json).type)
        assertEquals(PictureMode.LIVE, PictureMode.of("live"))
        assertNull(PictureMode.of("4k"))
    }

    @Test fun shortLiveFrameIsRefused() {
        val o = ByteArrayOutputStream()
        DataOutputStream(o).apply { writeByte('H'.code); writeInt(3); write(byteArrayOf(1, 2, 3)) }
        try { CompanionWire.read(DataInputStream(ByteArrayInputStream(o.toByteArray()))); throw AssertionError("read a short live frame") } catch (_: IOException) {}
    }

    @Test fun nalTypesFindThreeAndFourByteStartCodes() {
        val b = nal(H264.SPS) + nal(H264.PPS, four = false) + nal(H264.IDR, 40) + nal(1, 20, four = false)
        assertEquals(listOf(7, 8, 5, 1), H264.nalTypes(b))
        assertEquals(0, H264.startCodes(b).first())
        assertTrue(H264.startable(H264.nalTypes(b)))
        assertFalse(H264.startable(listOf(1, 1, 5)))
    }

    @Test fun splitterRebuildsUnitsAcrossChunks() {
        val units = listOf(nal(H264.SPS), nal(H264.PPS), nal(H264.IDR, 500), nal(1, 200))
        val all = units.reduce { a, b -> a + b }
        val sp = AnnexBSplitter()
        val got = ArrayList<ByteArray>()
        // awkward chunks, splitting start codes and headers
        var at = 0
        for (n in listOf(3, 5, 1, 97, 250, 2, 400)) { val end = minOf(all.size, at + n); got += sp.push(all.copyOfRange(at, end)); at = end; if (at >= all.size) break }
        if (at < all.size) got += sp.push(all.copyOfRange(at, all.size))
        got += sp.push(nal(1, 1)) // the next start code completes the last one
        assertEquals(4, got.size)
        for (k in units.indices) assertTrue("unit $k", got[k].contentEquals(units[k]))
    }

    @Test fun gateOpensOnlyAtAKeyframeAndAgainAfterASkip() {
        val g = KeyframeGate()
        assertTrue(g.feed(nal(1), 0).isEmpty())          // a P frame before any keyframe
        assertTrue(g.feed(nal(H264.IDR), 10).isEmpty())  // a keyframe without parameter sets can't start a decoder
        assertTrue(g.feed(nal(H264.SPS) + nal(H264.PPS), 20).isEmpty())
        val start = g.feed(nal(H264.IDR, 50), 30)
        assertTrue(g.open)
        assertEquals(2, start.size)                      // the parameter sets come out with the keyframe
        assertEquals(1, g.feed(nal(1), 40).size)
        g.skip()
        assertFalse(g.open)
        assertTrue(g.feed(nal(1), 50).isEmpty())
        // after a skip the kept parameter sets go in front of the next keyframe, in one chunk
        val again = g.feed(nal(H264.IDR), 60)
        assertEquals(1, again.size)
        assertTrue(H264.startable(H264.nalTypes(again[0])))
    }

    @Test fun gateStartsWithoutAKeyframeWhenTheStreamSendsNone() {
        // DJI's feeds can refresh the picture bit by bit and send no keyframe: parameter sets once, then P frames
        val params = ParamSets()
        params.learn(nal(H264.SPS) + nal(H264.PPS) + nal(1))    // seen by the main phone's tap before anyone joined
        val g = KeyframeGate(params, recoverAfterMs = 1_500)
        assertTrue(g.feed(nal(1), 0).isEmpty())
        assertTrue(g.feed(nal(1), 1_000).isEmpty())             // still waiting for a real keyframe
        val start = g.feed(nal(1, 40), 1_600)
        assertTrue(g.open)
        assertEquals(1, start.size)
        assertEquals(listOf(H264.SPS, H264.PPS, 1), H264.nalTypes(start[0]))
        // a chunk that carries no start code (the rest of a picture) never starts it
        g.skip()
        assertTrue(g.feed(ByteArray(20) { 0x22 }, 5_000).isEmpty())
        assertTrue(g.feed(ByteArray(20) { 0x22 }, 9_000).isEmpty())
        assertEquals(1, g.feed(nal(1), 9_100).size)
        // with no parameter sets at all nothing can start
        val bare = KeyframeGate()
        assertTrue(bare.feed(nal(1), 0).isEmpty()); assertTrue(bare.feed(nal(1), 60_000).isEmpty()); assertFalse(bare.open)
    }

    @Test fun paramSetsReadOnlyTheStartOfABuffer() {
        val p = ParamSets()
        val sps = nal(H264.SPS, 12); val pps = nal(H264.PPS, 4)
        val buf = sps + pps + nal(H264.IDR, 2_000) + ByteArray(100)
        p.learn(buf, buf.size - 100)                            // DJI's buffer is bigger than the bytes in it
        assertTrue(p.sps!!.contentEquals(sps)); assertTrue(p.pps!!.contentEquals(pps))
        val late = ParamSets()
        late.learn(nal(1, 600) + sps)                           // past the part that is read: not seen, not half-read
        assertFalse(late.ready)
    }

    @Test fun liveRetryWaitsLongerEachTime() {
        assertEquals(listOf(15_000L, 30_000L, 60_000L, 120_000L, 240_000L, 240_000L), (1..6).map { LiveRetry.delayMs(it) })
        assertEquals(15_000L, LiveRetry.delayMs(0))
    }

    private fun slice(type: Int, first: Boolean, len: Int = 30) =
        byteArrayOf(0, 0, 0, 1, (0x60 or type).toByte(), if (first) 0x88.toByte() else 0x44) + ByteArray(len) { 0x11 }

    @Test fun accessUnitsGroupSlicesOfOnePicture() {
        val au = AccessUnits()
        val sps = nal(H264.SPS); val pps = nal(H264.PPS)
        val idrA = slice(H264.IDR, true); val idrB = slice(H264.IDR, false)
        val p1 = slice(1, true); val p2 = slice(1, true)
        assertNull(au.push(sps)); assertNull(au.push(pps)); assertNull(au.push(idrA)); assertNull(au.push(idrB))
        val first = au.push(p1)!!                     // a new picture closes the keyframe picture
        assertTrue(first.contentEquals(sps + pps + idrA + idrB))
        assertTrue(H264.startable(H264.nalTypes(first)))
        assertTrue(au.push(p2)!!.contentEquals(p1))
        assertTrue(H264.unit(first, H264.PPS)!!.contentEquals(pps))
        assertNull(H264.unit(p1, H264.SPS))
    }
}
