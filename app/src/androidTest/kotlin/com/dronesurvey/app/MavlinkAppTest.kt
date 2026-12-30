package com.dronesurvey.app

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.DatagramPacket
import java.net.DatagramSocket
import org.junit.Test
import org.junit.runner.RunWith

/** Telemetry to a laptop in demo mode: the demo drone's heartbeat and position arrive as MAVLink on a local port. */
@RunWith(AndroidJUnit4::class)
class MavlinkAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun demoTelemetryArrivesAsMavlink() {
        launch()
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-mavlink").performScrollTo().performClick()
        compose.waitUntil(10_000) { shown("mavlink-panel") }; compose.waitForIdle()
        check(has("Not sending.")) { "the panel didn't start as not sending" }
        compose.onNodeWithTag("mavlink-target").performTextInput("127.0.0.1:14560")
        compose.onNodeWithTag("mavlink-target").performImeAction()
        compose.waitForIdle(); Thread.sleep(800)
        Ds.shot("mav_1_address")

        val ids = HashSet<Int>()
        DatagramSocket(14560).use { s ->
            s.soTimeout = 1000
            compose.onNodeWithTag("mavlink-start").performClick()
            val buf = ByteArray(300)
            val until = System.currentTimeMillis() + 8000
            while (System.currentTimeMillis() < until && !(ids.contains(0) && ids.contains(33))) {
                val pk = DatagramPacket(buf, buf.size)
                if (runCatching { s.receive(pk) }.isSuccess && buf[0] == 0xFE.toByte()) ids += buf[5].toInt() and 0xFF
            }
        }
        check(0 in ids && 33 in ids) { "no heartbeat and position arrived: $ids" }
        compose.waitUntil(5_000) { has("Sending to 127.0.0.1:14560", substring = true) }
        compose.waitForIdle(); Ds.shot("mav_2_sending")
        compose.onNodeWithTag("mavlink-start").performClick()
        compose.waitUntil(5_000) { !Ds.app().mavlink.state.value.sending }
        assertNoProblems("mavlink")
    }
}
