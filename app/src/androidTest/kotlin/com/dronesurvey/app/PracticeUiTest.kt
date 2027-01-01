@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.PracticeScreen
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Practice without a drone (ui/PracticeUi.kt, core Practice.kt) on the CI emulator's screen turned to landscape (780 x 360
 * dp), with the test clock driven by hand. The screen takes no drone source, so nothing here can reach an aircraft; this
 * checks the exercises run, the hold behaves as on the flying screen, and STOP ends the practice at once.
 */
@RunWith(AndroidJUnit4::class)
class PracticeUiTest {
    // a plain test screen turned to landscape, as the app always is (the emulator's own screen is portrait)
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(MainEffects.context())

    private val closed = AtomicInteger()
    private val clock get() = compose.mainClock

    private fun show() {
        compose.activityRule.scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        val until = SystemClock.uptimeMillis() + 15_000
        var landscape = false
        while (!landscape && SystemClock.uptimeMillis() < until) {
            compose.activityRule.scenario.onActivity {
                val v = it.window.decorView
                landscape = it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && v.width > v.height
            }
            if (!landscape) Thread.sleep(100)
        }
        assertTrue("the test screen should have turned to landscape", landscape)
        clock.autoAdvance = false
        compose.setContent { PracticeScreen(onClose = { closed.incrementAndGet() }, modifier = Modifier.fillMaxSize()) }
        frames(100)
    }

    private fun frames(ms: Long) {
        var t = 0L
        while (t < ms) { clock.advanceTimeBy(16); t += 16 }
    }

    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); frames(64) }

    private fun title(part: String) = compose.onNodeWithTag("practice-title").assertTextContains(part, substring = true)

    private fun toReturnExercise() {
        frames(11_500)
        compose.onNodeWithText("ABOVE TAKE-OFF").assertExists()
        tap("practice-limits")
        tap("practice-answer-1")
        title("2 of 3")
    }

    @Test fun threeExercisesThenReview() {
        show()
        compose.onNodeWithText("DEMO").assertExists()
        compose.onNodeWithText("DEMO / SIMULATED").assertExists()
        title("1 of 3")
        compose.onNodeWithText("ABOVE GROUND").assertExists()
        frames(11_500)
        compose.onNodeWithText("ABOVE TAKE-OFF").assertExists()
        tap("practice-limits")
        Ds.shot("practice-edge")
        // a wrong answer explains and waits
        tap("practice-answer-0")
        compose.onNodeWithTag("practice-note").assertExists()
        title("1 of 3")
        tap("practice-answer-1")
        title("2 of 3")
        frames(9_000) // down to the app's "time to head back" level
        compose.onNodeWithTag("practice-warning").assertTextContains("Time to head back", substring = true)
        Ds.shot("practice-return")

        // the real hold: a full second, then the simulated answer
        compose.onNodeWithTag("practice-hold").performTouchInput { down(center) }
        frames(1_300)
        // the bar gives way to Next once the hold completes, so the finger comes up over the screen
        compose.onNodeWithTag("practice-hold").assertDoesNotExist()
        compose.onNodeWithTag("practice").performTouchInput { up() }
        frames(100)
        compose.onNodeWithTag("practice-note").assertTextContains("Simulated", substring = true)
        tap("practice-next")
        title("3 of 3")

        frames(1_000)
        tap("practice-stop")
        title("Practice review")
        compose.onNodeWithTag("practice-row-0").assertTextContains("Reviewed", substring = true)
        compose.onNodeWithTag("practice-row-1").assertTextContains("time to head back", substring = true)
        compose.onNodeWithTag("practice-row-2").assertTextContains("1 tap", substring = true)
        compose.onNodeWithTag("practice-stop").assertDoesNotExist()
        Ds.shot("practice-review")
        tap("practice-done")
        assertEquals(1, closed.get())
    }

    @Test fun releasingEarlySendsNothingAndKeepsTheHold() {
        show()
        toReturnExercise()
        compose.onNodeWithTag("practice-hold").performTouchInput { down(center) }
        frames(480)
        compose.onNodeWithTag("practice-hold").performTouchInput { up() }
        frames(300)
        compose.onNodeWithTag("practice-next").assertDoesNotExist()
        compose.onNodeWithTag("practice-hold").assertExists()
    }

    @Test fun stopEndsThePracticeAtOnceFromAnyExercise() {
        show()
        frames(500)
        tap("practice-stop")
        compose.onNodeWithTag("practice-stopped").assertExists()
        compose.onNodeWithTag("practice-stop").assertDoesNotExist()
        tap("practice-restart")
        title("1 of 3")

        toReturnExercise()
        frames(2_000)
        tap("practice-stop")
        compose.onNodeWithTag("practice-stopped").assertExists()
        compose.onNodeWithTag("practice-hold").assertDoesNotExist()
        tap("practice-restart")
        title("1 of 3")
    }
}
