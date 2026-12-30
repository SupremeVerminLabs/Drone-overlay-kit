package com.dronesurvey.app.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Colours from Astra's tokens: pack 01 ("day") as extended by pack 05 and pack 07 (tokens-07.json "palette"), with pack 07's
 * bright-sun overrides (black panels, white secondary text and borders, heavier borders, 17 sp flight values) for flying in
 * full sun. Sizes follow the packs' dp layout; see [Pack07] for the flight screen's rectangles.
 */
@Immutable
data class Palette(
    val base: Color, val surface: Color, val raised: Color, val border: Color,
    val text: Color, val secondary: Color, val accent: Color, val goingHome: Color, val disabledText: Color,
    val holdTrack: Color, val rec: Color, val demo: Color, val danger: Color, val caution: Color, val info: Color,
    val brightSun: Boolean,
    // ---- pack 07 additions ----
    /** A softer panel fill (menu category column). */
    val soft: Color = Color(0xFF11293C),
    /** The selected segment or category behind light text. */
    val selected: Color = Color(0xFF103E41),
    /** A value that is still waiting for the drone. */
    val pending: Color = Color(0xFFC5D7E5),
    /** The view-crop warning and the next-spot preview colour. */
    val preview: Color = Color(0xFFFFDA47),
    /** Immediate Stop buttons (stop return, stop landing). */
    val stop: Color = Color(0xFFBF162D),
    /** Camera footprint and area outlines. */
    val area: Color = Color(0xFF19DFFF),
    val holdFill: Color = Color(0xFF14665F),
    val edge: Color = Color(0xFF95AFC2),
    val divider: Color = Color(0xFF345166),
    /** Border width of ordinary controls, and of the emphasised ones (selected, safety). */
    val controlBorder: Dp = 1.dp,
    val emphasisedBorder: Dp = 1.2.dp,
    /** Flight values in the bottom row, in sp (17 in bright sun). */
    val flightValueSp: Float = 16f,
    /** Text on a filled danger colour (dark at night, where danger is a bright red). */
    val onDanger: Color = Color.White,
) {
    /** Text on a filled caution, going-home, accent or demo colour (dark, per the pack's foreground rules). */
    val onLight: Color get() = if (brightSun) Color.Black else Color(0xFF06141D)

    companion object {
        val Day = Palette(
            base = Color(0xFF081522), surface = Color(0xFF102334), raised = Color(0xFF1A3449), border = Color(0xFF6A879D),
            text = Color.White, secondary = Color(0xFFAEC8DB), accent = Color(0xFF70F2DF), goingHome = Color(0xFF84F4A6),
            disabledText = Color(0xFFA5B6C4), holdTrack = Color(0xFF113837), rec = Color(0xFFFF4144), demo = Color(0xFFFFDA47),
            danger = Color(0xFFBF162D), caution = Color(0xFFFFAE49), info = Color(0xFF374C60), brightSun = false,
        )
        /** tokens-07.json brightSunOverrides. */
        val BrightSun = Day.copy(
            base = Color.Black, surface = Color.Black, raised = Color(0xFF111111), soft = Color.Black, selected = Color(0xFF103532),
            secondary = Color.White, pending = Color.White, border = Color.White, edge = Color.White, divider = Color(0xFFDDDDDD),
            holdTrack = Color.Black, brightSun = true, controlBorder = 1.5.dp, emphasisedBorder = 1.8.dp, flightValueSp = 17f,
        )
        /**
         * Night colours (Full survey mode, from FieldSurveyCamera's night mode): red on black, so eyes stay used to the dark.
         * Warnings keep their own hues, brighter than the rest. The video and map pictures themselves aren't tinted.
         * Only rec and danger are saturated reds; the normal "fine" accent and going-home colours are pale rose, so GO / Pass
         * never read like NO-GO / Fail and ordinary readouts don't look like the amber caution. Danger is bright enough for
         * small text on black (about 5.7:1) and takes dark text when it is a fill.
         */
        val Night = Day.copy(
            base = Color.Black, surface = Color(0xFF0A0202), raised = Color(0xFF1C0606), soft = Color(0xFF0A0202), selected = Color(0xFF3A0B0B),
            border = Color(0xFF7A1E1A), text = Color(0xFFFF6A5A), secondary = Color(0xFFB8463E), accent = Color(0xFFF2A99E),
            goingHome = Color(0xFFD9B8B0), danger = Color(0xFFFF2D2D), onDanger = Color(0xFF140303), disabledText = Color(0xFF6E2C27), holdTrack = Color(0xFF220707), demo = Color(0xFFFF9A40),
            pending = Color(0xFFE07A6E), preview = Color(0xFFFFA040), area = Color(0xFFFF5A48), holdFill = Color(0xFF5E1212),
            edge = Color(0xFFA0423A), divider = Color(0xFF4A1616), info = Color(0xFF3A1414),
        )
    }
}

val LocalPalette = staticCompositionLocalOf { Palette.Day }

/**
 * The flight screen's rectangles from tokens-07.json "geometryDp", on the 780 x 360 dp reference (left, top, width, height).
 * Left-side items keep their distance from the left edge, right-side items from the right edge and bottom items from the
 * bottom edge, so a wider or taller phone gives its extra room to the centre.
 */
object Pack07 {
    val STATUS_H = 48.dp
    val WARNING_H = 44.dp
    val EDGE = 8.dp
    /** Flight column: 136 wide, buttons 50 tall every 56 dp from y 54; with a warning 48 tall every 52 dp from y 90. */
    val COLUMN_W = 136.dp
    val ACTION_H = 50.dp
    val ACTION_GAP = 6.dp
    val ACTION_H_WARN = 48.dp
    val ACTION_GAP_WARN = 4.dp
    /** Corner preview: 136 x 74 normally, down to 40 tall before it is dropped. */
    val PREVIEW_H = 74.dp
    val PREVIEW_MIN_H = 40.dp
    /** Centre: from x 152 to 8 dp short of the rail. */
    val CENTRE_LEFT = 152.dp
    /** Right rail: tilt scale 48, tilt keys 49, camera keys 60 (pack 06's glove-sized camera tile), 3 dp apart; 192 tall. */
    val TILT_SCALE_W = 48.dp
    val TILT_KEYS_W = 49.dp
    val CAMERA_KEYS_W = 60.dp
    val RAIL_GAP = 3.dp
    val RAIL_W = TILT_SCALE_W + TILT_KEYS_W + CAMERA_KEYS_W + RAIL_GAP * 2
    val RAIL_H = 192.dp
    val RAIL_CELL = 48.dp
    /** The zoom source tile under the rail: 46 tall, or one 18 dp line when the rail moves down for a warning. */
    val SOURCE_H = 46.dp
    val SOURCE_H_LINE = 18.dp
    /** Bottom row: view switch 216, five readings in between, zoom strip as wide as the rail; 48 tall, 8 dp from the edge. */
    val BOTTOM_H = 48.dp
    val VIEW_W = 216.dp
    val ROW_GAP = 6.dp
    /** Toast lane: 239 x 36 at the top left of the centre, above the reticle. */
    val TOAST_W = 239.dp
    val TOAST_H = 36.dp
    const val TOAST_MS = 2500L
}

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

/** Bright-sun and night colours are for opposite light, so turning one on turns the other off. */
fun setBrightSun(app: com.dronesurvey.app.AppState, on: Boolean) {
    app.settings.update { it.copy(brightSun = on) }
    if (on) app.surveyMode.setNight(false)
}

fun setNightColours(app: com.dronesurvey.app.AppState, on: Boolean) {
    app.surveyMode.setNight(on)
    if (on) app.settings.update { it.copy(brightSun = false) }
}
