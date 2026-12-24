package com.dronesurvey.app.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Colours from Astra pack 01 tokens.json ("day"), with its bright-sun overrides (pure black panels, white text and
 * borders) for flying in full sun. Sizes follow the pack's dp layout; see the layout constants in FlyScreen.
 */
@Immutable
data class Palette(
    val base: Color, val surface: Color, val raised: Color, val border: Color,
    val text: Color, val secondary: Color, val accent: Color, val goingHome: Color, val disabledText: Color,
    val holdTrack: Color, val rec: Color, val demo: Color, val danger: Color, val caution: Color, val info: Color,
    val brightSun: Boolean,
) {
    /** Text on a filled caution, going-home, accent or demo colour (dark, per the pack's foreground rules). */
    val onLight: Color get() = base

    companion object {
        val Day = Palette(
            base = Color(0xFF081522), surface = Color(0xFF102333), raised = Color(0xFF223B50), border = Color(0xFF526D81),
            text = Color.White, secondary = Color(0xFFC5D7E5), accent = Color(0xFF70F2DF), goingHome = Color(0xFF84F4A6),
            disabledText = Color(0xFFA5B6C4), holdTrack = Color(0xFF304A60), rec = Color(0xFFFE413E), demo = Color(0xFFFFDA47),
            danger = Color(0xFFBA182B), caution = Color(0xFFFFAE49), info = Color(0xFF374C60), brightSun = false,
        )
        val BrightSun = Day.copy(base = Color.Black, surface = Color.Black, raised = Color(0xFF101010), secondary = Color.White, border = Color.White, brightSun = true)
    }
}

val LocalPalette = staticCompositionLocalOf { Palette.Day }

/** Map colours from tokens.json "map". */
object MapColors {
    const val AIM = "#FFDA47"
    const val FOOTPRINT_FILL = "#FFDA47"
    const val FOOTPRINT_OPACITY = 0.32
    const val FOOTPRINT_OUTLINE = "#473814"
    const val TRACK = "#19DFFF"
    const val KML = "#FF6258"
    const val HOME = "#086039"
    const val DRONE = "#FFFFFF"
    const val DRONE_CORE = "#007586"
}
