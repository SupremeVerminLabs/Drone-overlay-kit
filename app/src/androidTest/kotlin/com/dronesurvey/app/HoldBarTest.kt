@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.CommandState
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.app.ui.HoldPanel
import com.dronesurvey.app.ui.holdLabelWrap
import com.dronesurvey.core.ActionCheck
import com.dronesurvey.core.FlightAction
import com.dronesurvey.core.HoldGate
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Astra pack 02 hold rules H01 to H05 on the real HoldBar composable (ui/Components.kt) and core HoldGate, with the test
 * clock driven by hand (16 ms frames). Evidence for the on-screen gate only; whether the drone acts on a command needs a drone.
 */
@RunWith(AndroidJUnit4::class)
class HoldBarTest {
    @get:Rule val compose = createComposeRule(MainEffects.context())

    private class TestOwner : LifecycleOwner {
        val registry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val fires = AtomicInteger()
    private val gate = HoldGate()
    private val owner = TestOwner()
    private var key by mutableIntStateOf(0)

    private val clock get() = compose.mainClock
    private val bar get() = compose.onNodeWithTag("bar")

    private fun showBar() {
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        clock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(Modifier.size(420.dp, 160.dp), contentAlignment = Alignment.Center) {
                    HoldBar("Hold to return home · 1 s", gate, key, Modifier.width(309.dp).testTag("bar")) { fires.incrementAndGet() }
                }
            }
        }
        clock.advanceTimeBy(100)
        bar.assertIsDisplayed()
    }

    /** Puts a finger on the bar and steps frames until the gate has started the hold. Returns after the press frame. */
    private fun pressAndStart() {
        bar.performTouchInput { down(center) }
        var steps = 0
        while (gate.phase != HoldGate.Phase.HOLDING && steps < 20) { clock.advanceTimeBy(16); steps++ }
        assertEquals("the hold should have started within a few frames of the finger going down", HoldGate.Phase.HOLDING, gate.phase)
    }

    private fun up() = bar.performTouchInput { up() }

    /** A wrap keeps "landing · 1 s" together (no lone "1 s" on the second line at a large font). */
    @Test fun labelWrapKeepsTheTimeWithItsWord() {
        assertEquals("Hold to confirm landing\u00A0·\u00A01\u00A0s", holdLabelWrap("Hold to confirm landing · 1 s"))
        assertEquals("Hold to land", holdLabelWrap("Hold to land"))
    }

    @Test fun h01_releaseJustBeforeOneSecondSendsNothing() {
        showBar()
        pressAndStart()
        // 61 frames of 16 ms = 976 ms after the press frame (at most 992 ms if the press landed a frame earlier): under 1 s
        repeat(61) { clock.advanceTimeBy(16) }
        assertEquals("still holding just before 1 s", HoldGate.Phase.HOLDING, gate.phase)
        assertEquals(0, fires.get())
        up()
        clock.advanceTimeBy(2000)
        assertEquals("releasing before 1 s must send nothing", 0, fires.get())
        assertEquals(HoldGate.Phase.IDLE, gate.phase)
        Ds.log("H01 passed: released ~976-992 ms after the press frame, no command")
    }

    @Test fun h02_holdThreeSecondsFiresExactlyOnceThenPending() {
        showBar()
        pressAndStart()
        clock.advanceTimeBy(3000)   // keep holding well past 1 s
        assertEquals("one dispatch for one long hold", 1, fires.get())
        assertEquals("waits for the command's answer", HoldGate.Phase.PENDING, gate.phase)
        up()
        clock.advanceTimeBy(500)
        assertEquals(1, fires.get())

        // another full hold while the first command has no answer yet sends nothing
        bar.performTouchInput { down(center) }
        clock.advanceTimeBy(2000)
        up()
        clock.advanceTimeBy(200)
        assertEquals("no second dispatch while pending", 1, fires.get())
        assertEquals(HoldGate.Phase.PENDING, gate.phase)

        // after the drone answers, a new hold sends again
        compose.runOnUiThread { gate.result(null) }
        assertEquals(HoldGate.Phase.DONE, gate.phase)
        pressAndStart()
        clock.advanceTimeBy(1100)
        assertEquals(2, fires.get())
        up()
        Ds.log("H02 passed")
    }

    @Test fun h03_backgroundMidHoldCancelsAndNothingFiresOnResume() {
        showBar()
        pressAndStart()
        clock.advanceTimeBy(500)
        compose.runOnUiThread { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
        clock.advanceTimeBy(2000)   // the finger is still down
        assertEquals("pausing mid-hold must cancel it", 0, fires.get())
        assertEquals(HoldGate.Phase.IDLE, gate.phase)
        compose.runOnUiThread { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }
        clock.advanceTimeBy(2000)   // still the same finger, still down
        assertEquals("nothing may fire on resume", 0, fires.get())
        up()
        clock.advanceTimeBy(200)
        assertEquals(0, fires.get())
        // a fresh press after resuming works
        pressAndStart()
        clock.advanceTimeBy(1100)
        assertEquals(1, fires.get())
        up()
        Ds.log("H03 (pause) passed")
    }

    @Test fun h03_fingerSlidingOffTheBarCancels() {
        showBar()
        pressAndStart()
        clock.advanceTimeBy(300)
        bar.performTouchInput { moveTo(Offset(width / 2f, -height * 4f)) }   // well above the bar
        clock.advanceTimeBy(2000)
        assertEquals("sliding off must cancel", 0, fires.get())
        assertEquals(HoldGate.Phase.IDLE, gate.phase)
        bar.performTouchInput { moveTo(center) }                           // back onto the bar without lifting
        clock.advanceTimeBy(2000)
        assertEquals("coming back onto the bar is not a new press", 0, fires.get())
        up()
        clock.advanceTimeBy(200)
        assertEquals(0, fires.get())
        Ds.log("H03 (slide off) passed")
    }

    @Test fun h03_touchCancelledBySystemCancels() {
        showBar()
        pressAndStart()
        clock.advanceTimeBy(300)
        bar.performTouchInput { cancel() }   // ACTION_CANCEL, e.g. a system gesture or window losing touch focus
        clock.advanceTimeBy(2000)
        assertEquals(0, fires.get())
        assertEquals(HoldGate.Phase.IDLE, gate.phase)
        Ds.log("H03 (touch cancel) passed")
    }

    @Test fun h04_eligibilityChangeMidHoldCancelsAndNeedsANewPress() {
        showBar()
        pressAndStart()
        clock.advanceTimeBy(500)
        compose.runOnUiThread { key = 1 }   // e.g. the drone started landing, or the link changed
        clock.advanceTimeBy(1500)
        assertEquals("a change of eligibility mid-hold must cancel", 0, fires.get())
        assertEquals(HoldGate.Phase.IDLE, gate.phase)
        clock.advanceTimeBy(2000)           // keep holding the same press
        assertEquals("the same press must not start again", 0, fires.get())
        up()
        clock.advanceTimeBy(200)
        // a new press under the new state works
        pressAndStart()
        clock.advanceTimeBy(1100)
        assertEquals(1, fires.get())
        up()
        Ds.log("H04 passed")
    }

    @Test fun h05_errorResultIsKeptAndNotRetried() {
        showBar()
        pressAndStart()
        clock.advanceTimeBy(1100)
        assertEquals(1, fires.get())
        compose.runOnUiThread { gate.result("Motor overload") }
        assertEquals(HoldGate.Phase.FAILED, gate.phase)
        clock.advanceTimeBy(3000)           // the finger is still down and frames keep ticking
        assertEquals("an error must not be retried by itself", 1, fires.get())
        up()
        clock.advanceTimeBy(3000)
        assertEquals(1, fires.get())
        assertEquals(HoldGate.Phase.FAILED, gate.phase)
        assertEquals("Motor overload", gate.error)
        Ds.log("H05 (gate) passed")
    }

    @Test fun h05_holdPanelShowsTheErrorAndOnlyANewHoldSendsAgain() {
        val check = ActionCheck(FlightAction.RETURN_HOME, true, null, "The drone will climb to its return height and fly home.")
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        clock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                HoldPanel(check, check, gate, 0, CommandState.Failed("Motor overload"), false, Modifier.width(460.dp),
                    onFire = { fires.incrementAndGet() }, onCancel = {})
            }
        }
        clock.advanceTimeBy(100)
        compose.onNodeWithText("The drone said no: Motor overload", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Nothing was retried", substring = true).assertIsDisplayed()
        clock.advanceTimeBy(5000)
        assertEquals("the panel must not resend by itself", 0, fires.get())
        // the pilot can still choose to try again, with a full new hold
        val label = compose.onNodeWithText("Hold to return home", substring = true, useUnmergedTree = true)
        label.performTouchInput { down(center) }
        var steps = 0
        while (gate.phase != HoldGate.Phase.HOLDING && steps < 20) { clock.advanceTimeBy(16); steps++ }
        clock.advanceTimeBy(1100)
        assertTrue("a new full hold sends once", fires.get() == 1)
        runCatching { label.performTouchInput { up() } }
        Ds.log("H05 (panel) passed")
    }
}
