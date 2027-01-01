package com.dronesurvey.app

import android.graphics.BitmapFactory
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dronesurvey.app.spot.PeopleSpotter
import com.dronesurvey.core.SpotKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * People and vehicle spotting: the on-phone model finds the person in a NASA photo (public domain), the Camera overlays switch
 * turns it on and off, and found spots draw as boxes over the picture. Demo mode (the demo drone has no camera, so the test
 * puts the model's own finds on the screen itself).
 */
@RunWith(AndroidJUnit4::class)
class SpottingAppTest : DemoAppTestBase() {
    private fun tagged(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()

    @Test fun modelFindsAPersonAndBoxesShow() {
        val photo = InstrumentationRegistry.getInstrumentation().context.assets.open("spotting/astronaut.jpg").use { BitmapFactory.decodeStream(it) }
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val t0 = System.nanoTime()
        val found = runBlocking { PeopleSpotter.detect(ctx, photo) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        Ds.log("spotting: ${found.size} found in $ms ms (first run, model load included): $found")
        check(found.any { it.kind == SpotKind.PERSON && it.score >= 0.5f }) { "the model didn't find the person in the test photo: $found" }

        launch()
        val app = Ds.app()
        button("Menu").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-cat-camera").performClick(); compose.waitForIdle()
        compose.onNodeWithTag("menu-ar-layers").performScrollTo().performClick()
        compose.waitUntil(5_000) { tagged("ar-layers").isNotEmpty() }
        compose.onNodeWithTag("ar-spotting").performScrollTo().performClick(); compose.waitForIdle()
        check(app.settings.settings.value.spotting) { "the Spot people and vehicles switch didn't turn spotting on" }
        Ds.shot("spotting_1_switch")
        desc("Close").performClick(); compose.waitForIdle()

        // the model's finds on the photo, drawn over the demo picture
        PeopleSpotter.spots.value = found
        compose.waitUntil(5_000) { tagged("spots").isNotEmpty() }
        compose.waitForIdle(); Ds.shot("spotting_2_boxes")

        app.settings.update { it.copy(spotting = false) }
        compose.waitUntil(5_000) { tagged("spots").isEmpty() }
        PeopleSpotter.spots.value = emptyList()
        assertNoProblems("people spotting")
    }
}
