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
    val Scan by lazy { icon("scan", "M3 3h18v18H3zM8 8h.01M12 8h.01M16 8h.01M8 12h.01M12 12h.01M16 12h.01M8 16h.01M12 16h.01M16 16h.01") }
    val Los by lazy { icon("los", "M2 20l7-10 6 9 3-4 4 5M2 11l20-8") }
    /** A cube: imported 3D results (WebODM / Meshroom). */
    val Model3d by lazy { icon("model3d", "M12 2l9 5v10l-9 5-9-5V7ZM3 7l9 5 9-5M12 12v10") }
    /** Circular arrow: reset the 3D view. */
    val Reset by lazy { icon("reset", "M4 12a8 8 0 1 0 2.5-5.8M4 3v4h4") }
}
