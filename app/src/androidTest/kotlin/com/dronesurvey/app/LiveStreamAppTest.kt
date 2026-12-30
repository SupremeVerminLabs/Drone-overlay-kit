@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.drone.DjiDrone
import com.dronesurvey.app.ui.StatusBar07
import com.dronesurvey.core.LiveStreamState
import com.dronesurvey.core.Telemetry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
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

    /** The real drone's stream state is set by hand (nothing is sent): the badge shows in every view and over a panel, also in demo mode. */
    @Test fun liveBadgeStaysOnScreenWhileStreaming() {
        launch()
        val badge = compose.onNodeWithTag("live-badge")
        badge.assertDoesNotExist()
        try {
            pretendStream(LiveStreamState(streaming = true, to = "rtmp://example.com/live/••••1234"))
            for (view in listOf("STANDARD", "SURVEY", "CLEAN")) {
                Ds.app().settings.update { it.copy(videoView = view) }
                compose.waitForIdle()
                check(runCatching { badge.assertIsDisplayed() }.isSuccess) { "no LIVE badge in the $view view" }
                Ds.shot("live_4_badge_$view")
            }
            Ds.app().settings.update { it.copy(videoView = "STANDARD") }; compose.waitForIdle()
            button("Menu").performClick(); compose.waitForIdle()
            compose.onNodeWithTag("menu-cat-tools").performClick(); compose.waitForIdle()
            check(has("Streaming now")) { "the menu doesn't say it is streaming" }
            compose.onNodeWithTag("menu-live").performScrollTo().performClick()
            compose.waitUntil(10_000) { shown("live-panel") }; compose.waitForIdle()
            check(has("Stop streaming")) { "demo mode hides the way to stop the real stream" }
            check(runCatching { badge.assertIsDisplayed() }.isSuccess) { "no LIVE badge over the panel" }
            Ds.shot("live_5_badge_panel")
        } finally { pretendStream(LiveStreamState()) }
        compose.waitUntil(5_000) { !shown("live-badge") }
        assertNoProblems("live badge")
    }
}

/** LIVE beside REC on a narrow phone (640 dp wide) with large text: both show whole, and so does the battery. */
@RunWith(AndroidJUnit4::class)
class LiveBadgeNarrowTest {
    @get:Rule val compose = createComposeRule(MainEffects.context())

    @After fun reset() = pretendStream(LiveStreamState())

    @Test fun batteryRecAndLiveAllFit() {
        pretendStream(LiveStreamState(streaming = true))
        compose.setContent {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                CompositionLocalProvider(LocalDensity provides Density(constraints.maxWidth / 640f, 1.3f)) {
                    StatusBar07(Telemetry(connected = true, stateFresh = true, modelName = "Mavic Air 2", batteryPct = 100, recording = true, recordingSec = 754),
                        "", false, null, false, false, onDjiFly = {}, onMissions = {}, onMenu = {})
                }
            }
        }
        compose.onNodeWithText("100%", useUnmergedTree = true).assertIsDisplayed()
        for (tag in listOf("rec-pill", "live-badge", "top-menu")) compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
        val menu = compose.onNodeWithTag("top-menu").getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        assertTrue("Menu is pushed off the screen: $menu in $root", menu.right <= root.right + 1.dp)
    }
}

/** Test code only: what the app would hold while DJI's stream runs. No stream is started. */
@Suppress("UNCHECKED_CAST")
private fun pretendStream(s: LiveStreamState) {
    val f = DjiDrone::class.java.getDeclaredField("_liveStream").apply { isAccessible = true }
    (f.get(DjiDrone) as MutableStateFlow<LiveStreamState>).value = s
}
