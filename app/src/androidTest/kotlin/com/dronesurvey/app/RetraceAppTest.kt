@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.content.Context
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DemoDrone
import com.dronesurvey.core.Authority
import com.dronesurvey.core.DemoSim
import com.dronesurvey.core.Motion
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Return along my path on the demo drone: switched on, offered on Return home's confirm, its panel with the stick-emulation
 * label, arm, the 5-second warning, flying back along the circle it recorded, and STOP. Nothing here talks to a real drone.
 */
@RunWith(AndroidJUnit4::class)
class RetraceAppTest : DemoAppTestBase() {
    private fun prefs(name: String) = Ds.ctx.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun waitFor(what: String, ms: Long, ok: () -> Boolean) {
        runCatching { compose.waitUntil(ms) { ok() } }.onFailure {
            Ds.shot("retrace_failed_${what.replace(' ', '_')}")
            dumpTree()
            throw AssertionError("Waited for $what; sticks say ${Ds.app().sticks.view.value.let { v -> "${v.auth} ${v.reason} ${v.note} ${v.message} ${v.retrace?.armBlock} ${v.retrace?.startBlock}" }}", it)
        }
        compose.waitForIdle()
    }

    @Test fun returnAlongThePathOnTheDemoDrone() {
        prefs("autosticks").edit().clear().commit()
        prefs("settings").edit().putString("json",
            """{"safetyOk":true,"demo":true,"ar":true,"freeRemote":true,"retrace":true,"map":{"base":"base:osm","footprint":true,"track":true,"kml":true,"follow":true}}""").commit()
        try {
            scenario = ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntil(30_000) { Ds.appOrNull()?.source?.value is DemoDrone && has("DEMO") }
            // the demo drone circles at 8 m/s: 15 s is about 120 m of trail
            Thread.sleep(15_000)
            waitFor("a trail", 10_000) { Ds.app().sticks.view.value.retrace?.spec != null }

            button("Return home").performClick()
            waitFor("the confirm", 5_000) { has("Hold to return home", substring = true) }
            check(has("Return along my path instead", substring = true)) { "Return home's confirm doesn't offer Return along my path" }
            Ds.shot("retrace_1_confirm")
            compose.onNodeWithTag("hold-alternative", useUnmergedTree = true).performClick()
            waitFor("the panel", 5_000) { has("Return along my path") && has("can't be perfect", substring = true) }
            check(has("Untested in real flight", substring = true)) { "the panel doesn't say it's untested in real flight" }
            Ds.shot("retrace_2_panel")

            holdBar("Hold to turn on automated sticks")
            waitFor("the arm hold", 10_000) { has("Hold to arm the return", substring = true) && Ds.app().sticks.view.value.retrace?.armBlock == null }
            holdBar("Hold to arm the return")
            waitFor("armed", 10_000) { Ds.app().sticks.view.value.auth == Authority.ARMED && Ds.app().sticks.view.value.retrace?.startBlock == null }
            Ds.shot("retrace_3_armed")
            holdBar("Hold to return along my path")
            waitFor("the warning", 5_000) { Ds.app().sticks.view.value.auth == Authority.WARN }
            check(Ds.app().sticks.view.value.motion is Motion.Retrace) { "the run isn't the return" }
            Ds.shot("retrace_4_warning")

            waitFor("flying back", 20_000) { Ds.app().sticks.view.value.auth == Authority.TRACK && has("to go", substring = true) }
            val first = Ds.app().sticks.view.value.legStep?.remainingM ?: Double.NaN
            Thread.sleep(12_000)
            val v = Ds.app().sticks.view.value
            check(v.auth == Authority.TRACK) { "the return stopped: ${v.auth} ${v.reason}" }
            val later = v.legStep?.remainingM ?: Double.NaN
            check(later < first - 5) { "the return isn't getting closer: $first m then $later m" }
            check(Ds.simPhase() == DemoSim.Phase.STICKS) { "demo drone phase ${Ds.simPhase()}" }
            Ds.shot("retrace_5_returning")

            compose.onNodeWithTag("sticks-stop", useUnmergedTree = true).performClick()
            waitFor("the stop", 10_000) { Ds.app().sticks.view.value.auth.let { it == Authority.LOCKED || it == Authority.DISARMED } }
            check(Ds.simPhase() != DemoSim.Phase.STICKS) { "the demo drone still takes virtual sticks after STOP" }
            Ds.shot("retrace_6_stopped")
            assertNoProblems("Return along my path")
        } finally {
            prefs("autosticks").edit().clear().commit()
        }
    }
}
