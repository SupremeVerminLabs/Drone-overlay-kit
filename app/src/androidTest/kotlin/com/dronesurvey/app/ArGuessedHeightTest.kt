@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.dronesurvey.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dronesurvey.app.ui.ArOverlay
import com.dronesurvey.core.ArPin
import com.dronesurvey.core.ArPins
import com.dronesurvey.core.CameraFov
import com.dronesurvey.core.CameraMode
import com.dronesurvey.core.CameraPose
import com.dronesurvey.core.DroneModel
import com.dronesurvey.core.Geo
import com.dronesurvey.core.LatLon
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Acceptance M02 (c) on the real ArOverlay composable: a pin whose ground height is unknown gets a second label line (the
 * code draws "height guessed" there, ArOverlay.kt); a pin with a known height does not. The overlay draws on a canvas with
 * no text in the accessibility tree, so this measures the label box's height in the captured picture.
 */
@RunWith(AndroidJUnit4::class)
class ArGuessedHeightTest {
    @get:Rule val compose = createComposeRule(MainEffects.context())

    private val center = LatLon(38.9071, -120.8388)
    private val pose = CameraPose(center, 60.0, 0.0, -10.0)
    private val fov = CameraFov.of(DroneModel.MINI_2, CameraMode.VIDEO)

    /** Rows of the picture that hold the label box's fill (#081522 at 92% over white, about rgb 27,39,51). */
    private fun labelRows(known: Boolean): Int {
        val pin = ArPin("t#0", "Adit", Geo.fromEastNorth(center, 0.0, 500.0), 0.0, known, "#FF3D00")
        val placed = ArPins.place(pose, fov, listOf(pin))
        assertTrue("test set-up: the pin must be in view, got $placed", placed.singleOrNull()?.screen?.inView == true)
        compose.setContent {
            Box(Modifier.size(700.dp, 400.dp).background(Color.White).testTag("ar")) {
                ArOverlay(Modifier.fillMaxSize(), pose, fov, listOf(pin), 5000.0, drawSyntheticView = false)
            }
        }
        compose.waitForIdle()
        val bmp = compose.onNodeWithTag("ar").captureToImage().asAndroidBitmap()
        var rows = 0
        for (y in 0 until bmp.height) {
            var hit = false
            for (x in 0 until bmp.width) {
                val c = bmp.getPixel(x, y)
                if (abs(((c shr 16) and 0xFF) - 27) <= 8 && abs(((c shr 8) and 0xFF) - 39) <= 8 && abs((c and 0xFF) - 51) <= 8) { hit = true; break }
            }
            if (hit) rows++
        }
        return rows
    }

    @Test fun m02_unknownHeightPinGetsTheExtraGuessedLine() {
        val d = Mk.ctx.resources.displayMetrics.density
        val unknown = labelRows(known = false)
        Mk.log("M02 AR label rows: unknown=$unknown (density $d)")
        assertTrue("an unknown-height pin's label box is $unknown px tall; expected about 40 dp (${40 * d} px)", unknown > 30 * d && unknown < 44 * d)
    }

    @Test fun m02_knownHeightPinHasOneLineLabel() {
        val d = Mk.ctx.resources.displayMetrics.density
        val known = labelRows(known = true)
        Mk.log("M02 AR label rows: known=$known (density $d)")
        assertTrue("a known-height pin's label box is $known px tall; expected about 26 dp (${26 * d} px)", known > 18 * d && known < 30 * d)
    }
}
