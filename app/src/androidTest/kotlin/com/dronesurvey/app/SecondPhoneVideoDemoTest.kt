package com.dronesurvey.app

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.companion.LiveDecoder
import com.dronesurvey.core.PairInfo
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The second phone's video never stays black (docs/COMPANION.md, "When the picture fails"). Both sides on one emulator in
 * demo mode at the OnePlus Nord / Galaxy S20 FE size: the second side gets pictures, the link breaks as a Wi-Fi drop
 * would, the second side joins again by itself and gets pictures again. Then the live decoder on its own: with a screen
 * ready and no usable bytes it gives up within its time limit (so the light picture takes over) instead of staying black.
 * Evidence on one device only: not two real phones on Wi-Fi, and no real drone video (demo mode sends the light picture).
 */
@RunWith(AndroidJUnit4::class)
class SecondPhoneVideoDemoTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun waitFor(what: String, ms: Long = 20_000, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }.onFailure { check(false) { "timed out: $what" } }
    }

    @Test fun secondPhoneRejoinsAndGetsPicturesAgain() {
        // the CI sets its own size before the tests (build.yml); put back whatever was set, so later tests are unaffected
        val oldSize = Regex("""Override size: (\d+x\d+)""").find(Ds.shell("wm size"))?.groupValues?.get(1)
        val oldDensity = Regex("""Override density: (\d+)""").find(Ds.shell("wm density"))?.groupValues?.get(1)
        try {
            Ds.shell("wm size 1080x2400"); Ds.shell("wm density 420")
            Thread.sleep(2000)
            launch()
            val app = Ds.app()
            button("Menu").performClick(); compose.waitForIdle()
            compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
            compose.onNodeWithTag("menu-companion").performScrollTo().performClick(); compose.waitForIdle()
            waitFor("Second phone panel") { tagged("companion-panel").isNotEmpty() }
            compose.onNodeWithTag("companion-start").performClick()
            waitFor("sharing with an address") { app.companion.view.value.pair?.addresses?.isNotEmpty() == true }
            val pair = app.companion.view.value.pair
            if (pair == null || pair.addresses.isEmpty()) { assertNoProblems("SecondPhoneVideoDemoTest"); return }

            compose.runOnUiThread { app.companionClient.connect(PairInfo.fromQr(pair.toQr())!!) }
            waitFor("joined") { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
            waitFor("a picture on the second side") { app.companionClient.view.value.frame != null }
            compose.waitForIdle(); Thread.sleep(1500)
            Ds.shot("second_phone_video_1_watching")

            // a Wi-Fi drop: no goodbye. The main side hands all control back; the second side says it is joining again
            compose.runOnUiThread { app.companionClient.breakLinkForTest() }
            waitFor("second side rejoining by itself") { app.companionClient.view.value.retrying > 0 }
            compose.waitForIdle(); Thread.sleep(300)
            Ds.shot("second_phone_video_2_rejoining")
            check(tagged("companion-lost").isNotEmpty()) { "no lost-link card while rejoining" }
            waitFor("joined again without a tap", ms = 30_000) { app.companionClient.view.value.connected && app.companion.view.value.peer != null }
            check(app.companion.view.value.asking == null) { "the pilot was asked again for the phone that was already joined" }
            waitFor("pictures again after the rejoin") { app.companionClient.view.value.let { it.frame != null && it.retrying == 0 } }
            compose.waitForIdle(); Thread.sleep(1500)
            Ds.shot("second_phone_video_3_back")

            // the main phone saying goodbye is final: no rejoin
            compose.runOnUiThread { app.companion.stop() }
            waitFor("second side told sharing stopped") { !app.companionClient.view.value.connected }
            Thread.sleep(2500)
            check(app.companionClient.view.value.retrying == 0) { "the second side tried to rejoin a main phone that stopped sharing" }
            compose.runOnUiThread { app.companionClient.leave() }
        } finally {
            runCatching { scenario?.close() }; scenario = null
            Ds.shell(if (oldSize != null) "wm size $oldSize" else "wm size reset")
            Ds.shell(if (oldDensity != null) "wm density $oldDensity" else "wm density reset")
            Thread.sleep(2000)
        }
        assertNoProblems("SecondPhoneVideoDemoTest")
    }

    @Test fun liveDecoderGivesUpInsteadOfStayingBlack() {
        val failed = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val texture = SurfaceTexture(false)
        val surface = Surface(texture)
        val dec = LiveDecoder(onFail = { failed.set(it) }, onFrame = {})
        try {
            dec.attach(surface)
            // P-frame-like bytes with no parameter sets: nothing a decoder can start from
            repeat(20) { dec.push(byteArrayOf(0, 0, 0, 1, 0x41) + ByteArray(200) { 0x11 }) }
            dec.check()
            check(failed.get() == null) { "gave up at once: ${failed.get()}" }
            Thread.sleep(8_600)
            dec.check()
            check(failed.get() != null) { "the live decoder stayed black past its time limit" }
            Ds.log("live decoder gave up with: ${failed.get()}")
            // a restart (the main phone trying live again) clears the failure and waits again
            failed.set(null); dec.reset(); dec.check()
            check(failed.get() == null) { "a fresh start failed at once" }
        } finally { dec.close(); surface.release(); texture.release() }
    }
}
