@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.CutText
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Cut-off text (ui/CutText.kt): holding it shows the whole text, and a short tap still reaches the row under it. */
@RunWith(AndroidJUnit4::class)
class CutTextTest {
    @get:Rule val compose = createComposeRule(MainEffects.context())

    @Test fun holdShowsWholeTextAndTapStillReachesTheRow() {
        val taps = AtomicInteger()
        val long = "Woodlands phase 1 survey mission from the planner, north field and the creek"
        compose.setContent {
            Box(Modifier.width(120.dp).clickable { taps.incrementAndGet() }.testTag("row")) {
                CutText(long, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("cut"))
            }
        }
        compose.onNodeWithTag("cut", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, taps.get())
        compose.onNodeWithTag("full-text").assertDoesNotExist()
        compose.onNodeWithTag("cut", useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithTag("full-text").assertIsDisplayed()
        assertEquals(1, taps.get())
    }
}
