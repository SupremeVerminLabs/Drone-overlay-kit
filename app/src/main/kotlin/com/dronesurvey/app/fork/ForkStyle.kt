package com.dronesurvey.app.fork

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.dronesurvey.app.ui.Palette

/** Astra pack 03 tokens-03.json: the colours the fork adds, day and bright sun. */
data class ForkColors(val pilot: Color, val coverage: Color, val coverageEdge: Color, val profile: Color, val profileStroke: Color) {
    companion object {
        private val Day = ForkColors(Color(0xFF81CDFF), Color(0xFF009C81), Color(0xFF005241), Color(0xFF395769), Color(0xFF96ACB8))
        private val Sun = Day.copy(pilot = Color(0xFFA2E5FF), coverage = Color(0xFF00745C))
        fun of(p: Palette) = if (p.brightSun) Sun else Day
        const val PILOT_HEX = "#81CDFF"
        const val COVERAGE_HEX = "#009C81"
        const val COVERAGE_EDGE_HEX = "#005241"
    }
}

/** Astra pack 03 icons (24 x 24, 2.2 stroke, round caps), as Compose vectors. White; tint where drawn. */
object ForkIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), stroke = SolidColor(Color.White), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    val Tools by lazy { icon("tools", "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z") }
    val Log by lazy { icon("log", "M6 3h14v18H6zM3 7h5M3 12h5M3 17h5M11 8h6M11 12h5") }
    val Coverage by lazy { icon("coverage", "M3 3h12v12H3zM9 9h12v12H9z") }
    val Grid by lazy { icon("grid", "M8 2v20M16 2v20M2 8h20M2 16h20") }
    val Voice by lazy { icon("voice", "M3 9h4l5-5v16l-5-5H3zM16 8q4 4 0 8M19 5q6 7 0 14") }
    val Pilot by lazy { icon("pilot", "M12 3a4 4 0 1 0 .01 0M4 21q0-7 8-7t8 7Z") }
    val Agl by lazy { icon("agl", "M2 21l6-5 6 3 8-5M10 6l4-4 4 4M14 2v12m-4-4 4 4 4-4") }
    val Sun by lazy { icon("sun", "M12 7a5 5 0 1 0 .01 0M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1 1m12 12 1 1M5 19l1-1M18 6l1-1") }
    val Measure by lazy { icon("measure", MEASURE) }
    val Undo by lazy { icon("undo", "M3 10h12a5 5 0 1 1 0 10H9M9 4l-6 6 6 6") }
    val Checklist by lazy { icon("check", "M4 4h16v16H4zM8 12l3 3 5-6") }

    /** Site mark icons (pack 03 J), by SiteType id; also drawn as map bitmaps. */
    val SITE_PATHS = mapOf(
        "portal" to "M2 21V11a10 9 0 0 1 20 0v10H2ZM7 21V11a5 4 0 0 1 10 0v10",
        "shaft" to "M3 5h18M6 5v16M18 5v16M6 10h12M6 15h12M6 20h12",
        "stope" to "M3 7l8-5 10 6-3 13-11-2zM8 10l5-3 3 4-3 4-4-1Z",
        "dump" to "M2 19l6-11 4 5 4-8 6 14Z",
        "mill" to "M3 21V9l7 4V9l6 4V3h4l1 18ZM7 17h1m5 0h1",
        "hazard" to "M12 2 22 12 12 22 2 12ZM12 7v6m0 3v.2",
        "other" to "M12 2a10 10 0 1 0 .01 0M7 12h.2m4.8 0h.2m4.8 0h.2",
    )
    private val siteIcons = HashMap<String, ImageVector>()
    fun site(id: String): ImageVector = siteIcons.getOrPut(id) { icon("site-$id", SITE_PATHS[id] ?: SITE_PATHS.getValue("other")) }
    const val MEASURE = "M2 16 16 2l6 6L8 22ZM6 12l3 3m1-7 2 2m2-6 3 3"

    /** Pack 04: scan frame (corner brackets round a gridded square). */
    val Scan by lazy { icon("scan", "M3 8V3h5m8 0h5v5m0 8v5h-5m-8 0H3v-5M7 7h10v10H7zM7 12h10m-5-5v10") }
    /** Pack 04 icons for the scan panel. */
    val Boundary by lazy { icon("boundary", "M4 6l14-2 3 14-15 3zM3 4h3v3H3zm14-2h3v3h-3zM4 19h3v3H4zm15-3h3v3h-3z") }
    val Spot by lazy { icon("spot", "M12 3a9 9 0 1 0 .01 0M12 9a3 3 0 1 0 .01 0") }
    val Tilt by lazy { icon("tilt", "M4 4h16v5M12 4v6M4 16l6-6 8 7-6 6zM17 12l4 3") }
    val Pass by lazy { icon("pass", "M3 19 19 3m-9 0h9v9M8 21h13V8") }
    val Archive by lazy { icon("archive", "M3 4h18v5H3zM5 9v12h14V9M10 13h4") }
    val Canopy by lazy { icon("canopy", "M12 2 5 11h3l-5 7h18l-5-7h3zM12 18v4") }
    val Los by lazy { icon("los", "M2 20l7-10 6 9 3-4 4 5M2 11l20-8") }
    /** A cube: imported 3D results (WebODM / Meshroom). */
    val Model3d by lazy { icon("model3d", "M12 2l9 5v10l-9 5-9-5V7ZM3 7l9 5 9-5M12 12v10") }
    /** Circular arrow: reset the 3D view. */
    val Reset by lazy { icon("reset", "M4 12a8 8 0 1 0 2.5-5.8M4 3v4h4") }
}
