@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.HoldBar
import com.dronesurvey.core.HoldCancel
import com.dronesurvey.core.HoldEvent
import com.dronesurvey.core.HoldGate
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Q24 step 1 and 2 on the real HoldBar (ui/Components.kt), the control under Start mission: with the parent redrawn every
 * frame (as the flying screen is by 10 Hz telemetry) and with several fingers on the screen, a full hold fires its callback
 * exactly once, and anything else cancels cleanly with a reason the start timeline records. The test clock is driven by hand
 * (16 ms frames). Evidence for the on-screen control only; a real phone's touch screen and a drone are not in it.
 */
@RunWith(AndroidJUnit4::class)
class StartHoldTest {
    @get:Rule val compose = createComposeRule(MainEffects.context())

    private class TestOwner : LifecycleOwner {
        val registry: LifecycleRegistry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private val fires = AtomicInteger()
    private val events = mutableListOf<HoldEvent>()
    private val gate = HoldGate()
    private val owner = TestOwner()
    /** Changes every frame while [churn] is on: stands in for telemetry redrawing the card. */
    private var tick by mutableIntStateOf(0)
    private var churn = false
    private var enabled by mutableStateOf(true)
    /** What the callback answers: null started, else the refusal. */
    private var answer: String? = null

    private val clock get() = compose.mainClock
    private val bar get() = compose.onNodeWithTag("bar")

    private fun show() {
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        clock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                Box(Modifier.size(480.dp, 220.dp), contentAlignment = Alignment.Center) {
                    Column {
                        // a number that changes every frame, read in the same scope as the bar, like the card's distance and battery
                        Text("tick $tick")
                        // a new callback every recomposition, as FlyScreen passes one
                        val t = tick
                        HoldBar("Hold to take off and start · 1 s", gate, emptyList<String>(), Modifier.width(360.dp).testTag("bar"), enabled = enabled,
                            onHold = { events += it }) { if (t >= 0) fires.incrementAndGet(); gate.result(answer) }
                    }
                }
            }
        }
        clock.advanceTimeBy(100)
    }

    /** Steps [ms] of frames, redrawing the parent every frame when [churn] is on. */
    private fun frames(ms: Long) {
        var left = ms
        while (left > 0) { if (churn) compose.runOnUiThread { tick++ }; clock.advanceTimeBy(16); left -= 16 }
    }

    private fun cancels() = events.filterIsInstance<HoldEvent.Cancelled>().map { it.why }

    @Test fun fullHoldWithEveryFrameRedrawnFiresOnce() {
        show(); churn = true
        bar.performTouchInput { down(center) }
        frames(3_000)
        bar.performTouchInput { up() }
        frames(500)
        assertEquals("one hold, redrawn ~190 times, fires once", 1, fires.get())
        assertEquals(listOf(HoldEvent.Started, HoldEvent.Completed), events)
        assertEquals(HoldGate.Phase.DONE, gate.phase)
        assertTrue("the parent really was redrawn every frame", tick > 150)
    }

    @Test fun aSecondFingerDuringTheHoldChangesNothing() {
        show(); churn = true
        bar.performTouchInput { down(0, center) }
        frames(300)
        // a second finger lands on the bar, moves, and lifts, while the first stays down
        bar.performTouchInput { down(1, centerLeft) }
        frames(200)
        bar.performTouchInput { moveTo(1, center) }
        frames(100)
        bar.performTouchInput { up(1) }
        frames(1_000)
        bar.performTouchInput { up(0) }
        frames(300)
        assertEquals(1, fires.get())
        assertEquals(listOf(HoldEvent.Started, HoldEvent.Completed), events)
    }

    @Test fun twoFingersDownTogetherStillFireOnce() {
        show(); churn = true
        bar.performTouchInput { down(0, centerLeft); down(1, centerRight) }
        frames(2_000)
        bar.performTouchInput { up(0); up(1) }
        frames(300)
        assertEquals(1, fires.get())
        assertEquals(listOf(HoldEvent.Started, HoldEvent.Completed), events)
    }

    @Test fun liftingTheFirstFingerCancelsCleanlyEvenWithAnotherStillDown() {
        show(); churn = true
        bar.performTouchInput { down(0, centerLeft) }
        frames(300)
        bar.performTouchInput { down(1, centerRight) }
        frames(200)
        bar.performTouchInput { up(0) }
        frames(1_500)   // the second finger stays well past 1 s
        assertEquals("the finger that started the hold lifted early: nothing fires", 0, fires.get())
        assertEquals(listOf(HoldCancel.RELEASED_EARLY), cancels())
        assertEquals(HoldGate.Phase.IDLE, gate.phase)
        bar.performTouchInput { up(1) }
        frames(200)
        // then a new, deliberate hold fires once
        bar.performTouchInput { down(center) }
        frames(1_300)
        bar.performTouchInput { up() }
        frames(200)
        assertEquals(1, fires.get())
        assertEquals(HoldEvent.Completed, events.last())
    }

    @Test fun startTurningOffMidHoldCancelsWithThatReason() {
        show(); churn = true
        bar.performTouchInput { down(center) }
        frames(500)
        compose.runOnUiThread { enabled = false }   // a blocker appeared (a check flickered with telemetry)
        frames(100)
        compose.runOnUiThread { enabled = true }
        frames(1_500)   // the finger is still down: a fresh press is needed
        bar.performTouchInput { up() }
        frames(200)
        assertEquals(0, fires.get())
        assertEquals("one start, one cancel: no hold restarts by itself after Start comes back",
            listOf(HoldEvent.Started, HoldEvent.Cancelled(HoldCancel.NOT_ALLOWED)), events)
        assertEquals(HoldGate.Phase.IDLE, gate.phase)
    }

    @Test fun slidingOffCancels() {
        show()
        bar.performTouchInput { down(center) }
        frames(300)
        bar.performTouchInput { moveTo(center.copy(y = -200f)) }
        frames(1_200)
        bar.performTouchInput { up() }
        frames(200)
        assertEquals(0, fires.get())
        assertEquals(listOf(HoldCancel.SLID_OFF), cancels())
    }

    @Test fun releasedEarlyCancels() {
        show(); churn = true
        bar.performTouchInput { down(center) }
        frames(600)
        bar.performTouchInput { up() }
        frames(1_000)
        assertEquals(0, fires.get())
        assertEquals(listOf(HoldCancel.RELEASED_EARLY), cancels())
    }

    @Test fun aRefusedStartThenANewDeliberateHoldFiresOnceMore() {
        show(); churn = true
        answer = "Move one stick a little and let go, so the app knows it can see you take over. Then try again."
        bar.performTouchInput { down(center) }
        frames(2_500)   // still holding after the refusal: no second fire
        bar.performTouchInput { up() }
        frames(300)
        assertEquals(1, fires.get())
        assertEquals(HoldGate.Phase.FAILED, gate.phase)
        answer = null
        bar.performTouchInput { down(center) }
        frames(1_300)
        bar.performTouchInput { up() }
        frames(300)
        assertEquals("a new deliberate hold is a new attempt", 2, fires.get())
        assertEquals(HoldGate.Phase.DONE, gate.phase)
        assertEquals(listOf(HoldEvent.Started, HoldEvent.Completed, HoldEvent.Started, HoldEvent.Completed), events)
    }

    @Test fun theAppLeavingTheScreenCancels() {
        show()
        bar.performTouchInput { down(center) }
        frames(300)
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.STARTED }   // ON_PAUSE
        frames(1_200)
        bar.performTouchInput { up() }
        frames(200)
        assertEquals(0, fires.get())
        assertEquals(HoldCancel.APP_PAUSED, cancels().first())
    }
}
