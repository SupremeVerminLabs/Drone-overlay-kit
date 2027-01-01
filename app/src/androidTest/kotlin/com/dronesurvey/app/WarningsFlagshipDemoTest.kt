package com.dronesurvey.app

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * GUI 3 (Astra pack 13: warning queue, return strip, command feedback) on the demo drone, with the Flight instruments on:
 * the home battery card becomes the return strip; after holding Return home the Stop return home button that replaces it keeps
 * its own line (no feedback about the return under a button that now means stop), Stop return home is still one tap, and
 * Return home comes back with its own line; the warning list shows where a warning comes from and how long it has shown. With the instruments off the screen is as before. Demo mode only.
 */
@RunWith(AndroidJUnit4::class)
class WarningsFlagshipDemoTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    /** The second line of the flight button [label] ("Tap to stop"), from its "label, line" description; null when not shown. */
    private fun line(label: String): String? = compose.onAllNodes(hasContentDescription("$label, ", substring = true)).fetchSemanticsNodes()
        .firstNotNullOfOrNull { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull { it.startsWith("$label, ") }?.removePrefix("$label, ") }
    private fun anyStrip() = listOf("ok", "tight", "return_now", "unknown").any { tagged("return-strip-$it").isNotEmpty() }

    @Test fun returnStripFeedbackAndWarningSources() {
        val sc = launch()
        val app = Ds.app()
        check(!app.settings.settings.value.cockpit) { "the flight instruments are on before the pilot turns them on" }
        compose.waitUntil(15_000) { tagged("hud-home_battery").isNotEmpty() }
        check(!anyStrip()) { "the return strip shows with the flight instruments off" }

        // the return strip in the home battery card's place
        app.settings.update { it.copy(cockpit = true) }
        check(runCatching { compose.waitUntil(15_000) { anyStrip() } }.isSuccess) { "no return strip with the flight instruments on" }
        compose.waitForIdle(); Ds.shot("gui3_1_return_strip")
        // the same 168 x 46 dp card: inside the window and clear of the flight buttons
        if (tagged("hud-home_battery").any { it.layoutInfo.isPlaced }) {
            val strip = listOfNotNull(target("return strip", compose.onNodeWithTag("hud-home_battery", useUnmergedTree = true)))
            checkInsideAndUnclipped(strip, window(sc), "return strip")
            checkNoOverlap(strip + listOfNotNull(target("Land button", button("Land")), target("Return home button", button("Return home"))), "return strip")
        }

        // Return home still needs the hold. Once the drone turns for home the button is Stop return home, and its line must be
        // its own ("Tap to stop"), never a line about the return that could read as the stop being confirmed
        compose.waitUntil(10_000) { has("Return home") }
        button("Return home").performClick()
        compose.waitUntil(5_000) { has("Hold to return home", substring = true) }
        check(!Ds.simPhase().name.startsWith("RTH")) { "a tap on Return home started the return without the hold" }
        holdBar("Hold to return home")
        runCatching { compose.waitUntil(10_000) { has("Stop return home") } }
        check(Ds.simPhase().name.startsWith("RTH")) { "the hold didn't start the demo return (phase ${Ds.simPhase()})" }
        val end = System.currentTimeMillis() + 4_000
        while (System.currentTimeMillis() < end) {
            val l = line("Stop return home")
            check(l == null || l == "Tap to stop") { "Stop return home reads '$l' under it after a Return home" }
            Thread.sleep(250)
        }
        compose.waitForIdle(); Ds.shot("gui3_2_returning")

        // stopping is still one tap; then Return home is back with its own line
        button("Stop return home").performClick()
        runCatching { compose.waitUntil(8_000) { !Ds.simPhase().name.startsWith("RTH") } }
        check(!has("Hold to stop return home", substring = true)) { "Stop return home asked for a hold" }
        runCatching { compose.waitUntil(8_000) { line("Return home") != null } }
        check(line("Return home") == "Hold 1 s") { "Return home reads '${line("Return home")}' under it after a stop" }

        // a low battery warning: the list says where it comes from and for how long
        Ds.withSim { s -> Ds.field(s, "battery").set(s, 29.0) }
        compose.waitUntil(10_000) { has("Battery 29%", substring = true) || has("Battery 28%", substring = true) }
        desc("Show every warning and its action").performClick(); compose.waitForIdle()
        compose.waitUntil(5_000) { tagged("warning-list").isNotEmpty() }
        check(runCatching { compose.waitUntil(5_000) { tagged("warning-meta").isNotEmpty() } }.isSuccess) { "the warning list shows no source line" }
        check(has("Drone · ", substring = true)) { "the battery warning's source doesn't read Drone" }
        compose.waitForIdle(); Ds.shot("gui3_3_warning_sources")
        desc("Hide the warning list").performClick(); compose.waitForIdle()

        // off again: the usual card and list
        app.settings.update { it.copy(cockpit = false) }
        compose.waitUntil(10_000) { !anyStrip() }
        check(tagged("warning-meta").isEmpty()) { "the source line stays with the flight instruments off" }
        assertNoProblems("GUI 3 warnings")
    }
}
