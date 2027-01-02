package com.dronesurvey.app.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dronesurvey.app.data.Appearance

/**
 * The app's colours. Since GUI 1 they follow Astra pack 13's flagship tokens (r2d/tokens.json) in three appearances:
 * [Outdoor] (default, sunlight first), [Contrast] (Menu › Settings › Bright-sun colours: black and white with saturated signal
 * colours) and [Amber] (dim warm colours for dusk). [Night] is the older red-on-black set for full dark (Full survey mode).
 * Field names are the ones every screen already uses; the pack's own names are noted beside each.
 *
 * Two deliberate departures from the pack, so nothing gets harder to read: [danger] stays the app's #BF162D (the pack's darker
 * reds are meant only as fills, but some screens still draw warning text in [danger]; new screens use [criticalText] for red
 * text on dark), and Outdoor's [border] is lifted from the pack's #45586A to 3:1 against a panel so controls keep their edges
 * in sunlight. Sizes of the flight screen follow [Pack07]; the pack's type, spacing, radius and outline steps are in [DsType]
 * and [DsTokens] for the screens that move to the flagship layout.
 */
@Immutable
data class Palette(
    /** Pack: base, panel, control, outline. */
    val base: Color, val surface: Color, val raised: Color, val border: Color,
    /** Pack: text, secondary, action, healthy (going home, fine, GO). */
    val text: Color, val secondary: Color, val accent: Color, val goingHome: Color, val disabledText: Color,
    /** Pack: simulation (violet DEMO) is [demo]; caution; danger (fills, with [onDanger] text). */
    val holdTrack: Color, val rec: Color, val demo: Color, val danger: Color, val caution: Color, val info: Color,
    /** Contrast appearance: heavier borders, black panels ([com.dronesurvey.app.fork.ForkStyle] reads it too). */
    val brightSun: Boolean,
    // ---- pack 07 additions ----
    /** A softer panel fill (menu category column). */
    val soft: Color = Color(0xFF101922),
    /** The selected segment or category behind light text. */
    val selected: Color = Color(0xFF155A70),
    /** A value that is still waiting for the drone. */
    val pending: Color = Color(0xFFC5D7E5),
    /** The view-crop warning and the next-spot preview colour. */
    val preview: Color = Color(0xFFFFDA47),
    /** Immediate Stop buttons (stop return, stop landing): always a red fill with [onDanger] text. */
    val stop: Color = Color(0xFFBF162D),
    /** Words on a Stop button: white in every colour set, so a stop never dims at night. */
    val onStop: Color = Color.White,
    /** Camera footprint and area outlines. */
    val area: Color = Color(0xFF19DFFF),
    /** Pack: hold (the fill of a press-and-hold button). */
    val holdFill: Color = Color(0xFF155A70),
    val edge: Color = Color(0xFF95AFC2),
    val divider: Color = Color(0xFF45586A),
    /** Border width of ordinary controls, and of the emphasised ones (selected, safety). */
    val controlBorder: Dp = 1.dp,
    val emphasisedBorder: Dp = 1.2.dp,
    /** Flight values in the bottom row, in sp (17 in bright sun). */
    val flightValueSp: Float = 16f,
    /** Text on a filled danger colour (dark at night, where danger is a bright red). */
    val onDanger: Color = Color.White,
    // ---- pack 13 (flagship) additions ----
    /** Text on a filled caution, going-home, accent or demo colour (pack: onBright). */
    val onBright: Color = Color(0xFF0B1016),
    /** Red text on a dark background: a critical reading or reason (pack: criticalText). */
    val criticalText: Color = Color(0xFFFF686F),
    /** A control while a finger is on it (pack: pressed). */
    val pressed: Color = Color(0xFF38B8D6),
    /** Behind a sheet or dialog over the video (pack: scrim). */
    val scrim: Color = Color(0x95000000),
    /** Map tint under instruments (pack: mapShade). */
    val mapShade: Color = Color(0x40061423),
    /** Verified photo coverage, planned cells and overlap on the map (pack: coverage, planned, overlap). */
    val coverage: Color = Color(0x873FED9C),
    val planned: Color = Color(0x75102433),
    val overlap: Color = Color(0x60FFD269),
    /** Which colour set this is. */
    val appearance: Appearance = Appearance.OUTDOOR,
    /** The Survey view's own accent (view selector, map tools); the camera view uses [accent]. */
    val survey: Color = accent,
    /** Fill of the view selector while Survey is shown ([selected] while the camera is). */
    val surveyFill: Color = selected,
) {
    /** Text on a filled caution, going-home, accent or demo colour (dark, per the pack's foreground rules). */
    val onLight: Color get() = onBright

    companion object {
        /** Pack 13 "outdoor" as it was: Contrast, Amber and Night are built on it, so those three look the same as before. */
        private val Pack13 = Palette(
            base = Color(0xFF0B1016), surface = Color(0xFF141E29), raised = Color(0xFF233344), border = Color(0xFF5E7488),
            text = Color.White, secondary = Color(0xFFBED0DF), accent = Color(0xFF72E6FF), goingHome = Color(0xFF91F2B4),
            disabledText = Color(0xFFA5B6C4), holdTrack = Color(0xFF0E2A36), rec = Color(0xFFFF4144), demo = Color(0xFFDFABFF),
            danger = Color(0xFFBF162D), caution = Color(0xFFFFD269), info = Color(0xFF374C60), brightSun = false,
        )
        /**
         * The default: near-black warm olive, sage for the camera and "fine", tan for survey and DEMO, amber for caution, red for
         * stop and danger (colours measured from the picture Vermin chose on 2027-01-01, docs/COCKPIT.md).
         */
        val Outdoor = Pack13.copy(
            base = Color(0xFF10120F), surface = Color(0xFF14160F), raised = Color(0xFF222720), border = Color(0xFF6A725E),
            text = Color(0xFFFFFFFB), secondary = Color(0xFFC9CCC4), accent = Color(0xFFB4C3A2), goingHome = Color(0xFFB4C3A2),
            disabledText = Color(0xFF9DA295), holdTrack = Color(0xFF1A1D16), demo = Color(0xFFCFB789), danger = Color(0xFFB4251F),
            caution = Color(0xFFFDCA61), info = Color(0xFF3B4133), soft = Color(0xFF181B15), selected = Color(0xFF323D2C),
            pending = Color(0xFFD9DCCF), preview = Color(0xFFFDCA61), stop = Color(0xFFB4251F), area = Color(0xFFCEB58C),
            holdFill = Color(0xFF4A573F), edge = Color(0xFF82866D), divider = Color(0xFF3B4133), onBright = Color(0xFF10120F),
            pressed = Color(0xFF8FA07C), mapShade = Color(0x40101A0C), coverage = Color(0x87B4C3A2), planned = Color(0x75222720),
            survey = Color(0xFFCEB58C), surveyFill = Color(0xFF3B3229),
        )
        /** Pack 13 "contrast" with pack 07's bright-sun sizes (heavier borders, 17 sp flight values). */
        val Contrast = Pack13.copy(
            base = Color.Black, surface = Color(0xFF1C1C1C), raised = Color(0xFF1C1C1C), soft = Color.Black, selected = Color(0xFF103532),
            border = Color.White, text = Color.White, secondary = Color.White, pending = Color.White, edge = Color.White, divider = Color(0xFFDDDDDD),
            accent = Color(0xFF00FFFF), goingHome = Color(0xFF97FF68), caution = Color(0xFFFFFF00), demo = Color(0xFFF7BAFF), area = Color(0xFF00FFFF),
            holdTrack = Color.Black, onBright = Color.Black, brightSun = true, controlBorder = 1.5.dp, emphasisedBorder = 1.8.dp, flightValueSp = 17f,
            appearance = Appearance.CONTRAST,
        )
        /**
         * Pack 13 "amber": dim warm colours for dusk. Warnings keep their shapes, danger stays white text on red, caution stays the
         * pack's yellow and DEMO stays violet; only ordinary text, controls and lines turn amber.
         */
        val Amber = Pack13.copy(
            base = Color(0xFF150C07), surface = Color(0xFF27160F), raised = Color(0xFF392418), soft = Color(0xFF1C100A), selected = Color(0xFF67391A),
            border = Color(0xFFA96C39), text = Color(0xFFFFCD94), secondary = Color(0xFFF2B979), accent = Color(0xFFFFAF54), goingHome = Color(0xFFFFC773),
            disabledText = Color(0xFFB08A66), holdTrack = Color(0xFF2A170C), holdFill = Color(0xFF67391A), info = Color(0xFF3A2616),
            pending = Color(0xFFE8B27A), preview = Color(0xFFFFD269), area = Color(0xFFFFAF54), edge = Color(0xFFC98A52), divider = Color(0xFF5A3A22),
            pressed = Color(0xFFE59443), scrim = Color(0xC9200B03), appearance = Appearance.AMBER,
        )
        /** The old names: Day is Outdoor, BrightSun is Contrast. */
        val Day = Outdoor
        val BrightSun = Contrast
        /**
         * Night colours (Full survey mode, from FieldSurveyCamera's night mode): red on black, so eyes stay used to the dark.
         * Warnings keep their own hues, brighter than the rest. The video and map pictures themselves aren't tinted.
         * Only rec and danger are saturated reds; the normal "fine" accent and going-home colours are pale rose, so GO / Pass
         * never read like NO-GO / Fail and ordinary readouts don't look like the amber caution. Danger is bright enough for
         * small text on black (about 5.7:1) and takes dark text when it is a fill.
         */
        val Night = Pack13.copy(
            base = Color.Black, surface = Color(0xFF0A0202), raised = Color(0xFF1C0606), soft = Color(0xFF0A0202), selected = Color(0xFF3A0B0B),
            border = Color(0xFF7A1E1A), text = Color(0xFFFF6A5A), secondary = Color(0xFFB8463E), accent = Color(0xFFF2A99E),
            goingHome = Color(0xFFD9B8B0), danger = Color(0xFFFF2D2D), onDanger = Color(0xFF140303), disabledText = Color(0xFF6E2C27), holdTrack = Color(0xFF220707), demo = Color(0xFFFF9A40),
            caution = Color(0xFFFFAE49), pending = Color(0xFFE07A6E), preview = Color(0xFFFFA040), area = Color(0xFFFF5A48), holdFill = Color(0xFF5E1212),
            edge = Color(0xFFA0423A), divider = Color(0xFF4A1616), info = Color(0xFF3A1414), onBright = Color(0xFF06141D), criticalText = Color(0xFFFF2D2D),
            pressed = Color(0xFF7A1E1A), stop = Color(0xFFBF162D),
        )

        /** The palette for an appearance. Contrast wins over night colours (the two are for opposite light); night wins over Amber. */
        fun of(look: Appearance, night: Boolean = false): Palette = when {
            look == Appearance.CONTRAST -> Contrast
            night -> Night
            look == Appearance.AMBER -> Amber
            else -> Outdoor
        }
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

/**
 * The cockpit's rectangles (Astra's flight handoff, 2027-01, docs/COCKPIT.md), in dp measured from the edges they belong to.
 * 48 status, 58 telemetry; the picture is everything between. Every touch target is at least 48 x 48.
 */
object Cockpit {
    val STATUS_H = 48.dp
    val TELEMETRY_H = 58.dp
    val HIT = 48.dp
    /** What a warning takes under the status strip: its 48 dp pill, 1 dp above and below. Panels start right after it. */
    val WARN_BAND = 50.dp
    val GAP = 6.dp
    val ACTION_W = 136.dp
    val INSET_W = 174.dp
    /** Three overlay cards fit above it beside the flight buttons; lower while the obstacle sensor card needs the room. */
    val INSET_H = 90.dp
    val INSET_H_LOW = 70.dp
    val STOP_W = 122.dp
    val VIEW_W = 132.dp
    /** Camera rail: the tilt reading beside the camera keys. */
    val TILT_W = 42.dp
    val KEYS_W = 60.dp
    val RAIL_W = TILT_W + GAP + KEYS_W
    /** Share of the width the live camera and mission panel takes in the Survey view. */
    const val SURVEY_PANEL = 0.35f
    /** The menu drawer: 348 dp, never more than 42 % of the usable width at normal text. */
    val DRAWER_W = 348.dp
    const val DRAWER_MAX = 0.42f
    /** Side clearance where the phone is wide enough for the design's own (820 dp and up), else the narrow one. */
    val EDGE_LEFT = 34.dp
    val EDGE_RIGHT = 28.dp
    val EDGE_NARROW = 12.dp
    const val DRAWER_MS = 140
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

/**
 * Pack 13's type scale (tokens.json "type"), in sp, with tabular figures so changing numbers don't jiggle. Sizes still follow
 * the phone's font scale. The flight screen keeps its own measured sizes ([Pack07], [Palette.flightValueSp]) until its GUI PR.
 */
object DsType {
    private fun style(size: Int, line: Int, weight: Int) =
        TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), fontFeatureSettings = "tnum")
    val caption = style(11, 14, 700)
    val badge = style(12, 16, 700)
    val label = style(13, 16, 700)
    val body = style(14, 20, 400)
    val status = style(14, 18, 700)
    val warning = style(15, 20, 700)
    val action = style(16, 22, 700)
    val emergency = style(18, 22, 700)
    val telemetry = style(21, 25, 700)
    val title = style(22, 28, 700)
    val display = style(31, 38, 700)
}

/** Pack 13's spacing, corner radius, outline and size steps (tokens.json "dimensions"), in dp. */
object DsTokens {
    object Space {
        val hair = 2.dp; val xs = 4.dp; val sm = 8.dp; val md = 12.dp; val lg = 16.dp; val xl = 24.dp; val gutter = 32.dp; val xxl = 40.dp
    }
    object Radius {
        val track = 3.dp; val chip = 6.dp; val button = 8.dp; val panel = 9.dp; val sheet = 12.dp
    }
    object Outline {
        val thin = 1.dp; val strong = 2.dp; val halo = 3.dp; val focus = 3.dp
        /** Icon stroke, in the icons' own 24-unit box (FlightIcons draws with it). */
        const val ICON = 1.85f
    }
    object Size {
        /** Every phone action is at least [hit] square; a held action at least [hold]. Read-only chips can be smaller. */
        val hit = 48.dp; val hold = 52.dp; val icon = 24.dp; val chip = 26.dp; val banner = 36.dp
        val sliderThumb = 20.dp; val sliderTrack = 6.dp
    }
}

/**
 * Pack 13's motion steps (tokens.json "motion", Implementation.md motion table), in ms. Danger is 0: a danger warning shows
 * at once, with no fade or slide. The hold time is the pack's example; each held command keeps the app's own hold time.
 */
object DsMotion {
    const val INFO = 140; const val CAUTION = 90; const val DANGER = 0; const val EXIT = 120; const val CANCEL = 80
    const val SHEET_IN = 180; const val SHEET_OUT = 140; const val SWAP = 120; const val LAYOUT = 160; const val FADE = 80; const val ACK = 120
}

/** Bright-sun (Contrast) and night colours are for opposite light, so turning one on turns the other off. */
fun setBrightSun(app: com.dronesurvey.app.AppState, on: Boolean) {
    app.settings.update { it.copy(brightSun = on, appearance = if (on) Appearance.CONTRAST else if (it.appearance == Appearance.CONTRAST) Appearance.OUTDOOR else it.appearance) }
    if (on) app.surveyMode.setNight(false)
}

fun setNightColours(app: com.dronesurvey.app.AppState, on: Boolean) {
    app.surveyMode.setNight(on)
    if (on) app.settings.update { it.copy(brightSun = false, appearance = if (it.appearance == Appearance.CONTRAST) Appearance.OUTDOOR else it.appearance) }
}

/** Pick Outdoor, Contrast or Amber. Night colours go off for Contrast or Amber, so the pick is what shows. */
fun setAppearance(app: com.dronesurvey.app.AppState, look: Appearance) {
    app.settings.update { it.copy(appearance = look, brightSun = look == Appearance.CONTRAST) }
    if (look != Appearance.OUTDOOR) app.surveyMode.setNight(false)
}
