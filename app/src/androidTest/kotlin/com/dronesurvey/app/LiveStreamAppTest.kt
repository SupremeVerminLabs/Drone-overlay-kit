package com.dronesurvey.app

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/** Live stream panel in demo mode: the address is checked and dotted, and the demo drone says it can't stream (nothing is sent). */
@RunWith(AndroidJUnit4::class)
class LiveStreamAppTest : DemoAppTestBase() {
    private fun shown(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun addressIsCheckedAndTheDemoDroneDoesntStream() {
        launch()
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-live").performScrollTo().performClick()
        compose.waitUntil(10_000) { shown("live-panel") }; compose.waitForIdle()
        check(has("Not streaming.")) { "the panel didn't start as not streaming" }
        Ds.shot("live_1_empty")

        compose.onNodeWithTag("live-url").performTextInput("rtmp://a.rtmp.youtube.com/live2/SAMPLE-KEY-1234")
        compose.onNodeWithTag("live-url").performImeAction()   // Done puts the keyboard away
        compose.waitForIdle(); Thread.sleep(800)
        check(has("Sends to rtmp://a.rtmp.youtube.com/live2/••••1234")) { "the stream key wasn't hidden" }
        // the field itself holds the address (drawn dotted); no other text may show the key
        check(compose.onAllNodes(hasText("SAMPLE-KEY", substring = true) and !hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) { "the stream key shows on screen" }
        Ds.shot("live_2_address")

        compose.onNodeWithTag("live-start").performClick()
        compose.waitUntil(5_000) { shown("live-note") }; compose.waitForIdle()
        check(has("needs a DJI drone", substring = true)) { "the demo drone didn't say it can't stream" }
        check(!Ds.app().source.value.liveStream.value.streaming) { "the demo drone says it is streaming" }
        Ds.shot("live_3_demo")
        assertNoProblems("live stream")
    }
}
