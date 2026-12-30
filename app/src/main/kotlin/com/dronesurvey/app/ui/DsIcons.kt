package com.dronesurvey.app.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The 30 stroke icons from Astra pack 01 (its icons folder, 24 x 24, 2.2 stroke, round caps), as Compose vectors.
 * White strokes; tint them where they are drawn.
 */
object DsIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), stroke = SolidColor(Color.White), strokeLineWidth = 2.2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    val Compass: ImageVector by lazy { icon("compass", "M12 2a10 10 0 1 0 .01 0M16 8l-6 2-2 6 6-2Z") }
    val Battery: ImageVector by lazy { icon("battery", "M2 6h17v12H2zM22 10v4M6 10v4m4-4v4m4-4v4") }
    val Camera: ImageVector by lazy { icon("camera", "M2 7h5l2-3h6l2 3h5v13H2ZM12 10a3.5 3.5 0 1 0 .01 0") }
    val Center: ImageVector by lazy { icon("center", "M12 5a7 7 0 1 0 .01 0M12 2v5m0 10v5M2 12h5m10 0h5M12 11v2") }
    val Check: ImageVector by lazy { icon("check", "M3 12l6 6L21 5") }
    val Close: ImageVector by lazy { icon("close", "M5 5l14 14M19 5 5 19") }
    val Airport: ImageVector by lazy { icon("airport", "M12 2q2 0 2 3v4l8 5v2l-8-2v4l3 2v2l-5-1-5 1v-2l3-2v-4l-8 2v-2l8-5V5q0-3 2-3Z") }
    val Down: ImageVector by lazy { icon("down", "M5 9l7 7 7-7") }
    /** An arrow into a tray, for saving or fetching something; Down is a chevron and reads as "open this". */
    val Download: ImageVector by lazy { icon("download", "M12 3v12M7 10l5 5 5-5M5 20h14") }
    val Drone: ImageVector by lazy { icon("drone", "M12 2 3 21l9-4 9 4Z") }
    val Expand: ImageVector by lazy { icon("expand", "M4 10V4h6M14 20h6v-6M4 4l6 6m4 4 6 6") }
    val File: ImageVector by lazy { icon("file", "M5 2h9l5 5v15H5ZM14 2v6h5M9 13h6m-6 4h5") }
    val Gps: ImageVector by lazy { icon("gps", "M5 3l5 5-3 3-5-5zM16 14l5 5-3 3-5-5zM8 12l4 4 5-5-5-5zM4 15q0 5 5 5M16 3q5 0 5 5") }
    val Hold: ImageVector by lazy { icon("hold", "M8 14V5a2 2 0 0 1 4 0v6q10-2 9 5l-2 6H9l-6-8q0-4 5 0") }
    val Home: ImageVector by lazy { icon("home", "M2 11 12 3l10 8M5 9v12h14V9M9 12v6m6-6v6m-6-3h6") }
    val Info: ImageVector by lazy { icon("info", "M12 2a10 10 0 1 0 .01 0M12 11v6m0-10v.3") }
    val Land: ImageVector by lazy { icon("land", "M12 3v13m-6-6 6 6 6-6M3 20h18") }
    val Layers: ImageVector by lazy { icon("layers", "M2 7l10-5 10 5-10 5ZM2 12l10 5 10-5M2 17l10 5 10-5") }
    val Level: ImageVector by lazy { icon("level", "M2 12h7m6 0h7M12 9v6") }
    val Link: ImageVector by lazy { icon("link", "M10 7l3-3a5 5 0 0 1 7 7l-3 3M14 17l-3 3a5 5 0 0 1-7-7l3-3M8 16l8-8") }
    val Menu: ImageVector by lazy { icon("menu", "M3 5h18M3 12h18M3 19h18") }
    val Minus: ImageVector by lazy { icon("minus", "M3 12h18") }
    val Nadir: ImageVector by lazy { icon("nadir", "M5 5l7 7 7-7M5 12l7 7 7-7") }
    val Mic: ImageVector by lazy { icon("mic", "M9 5a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0ZM5 11a7 7 0 0 0 14 0M12 18v4M8 22h8") }
    val Play: ImageVector by lazy { icon("play", "M7 4l13 8-13 8Z") }
    val Pin: ImageVector by lazy { icon("pin", "M12 22Q4 14 4 10a8 8 0 1 1 16 0q0 4-8 12ZM12 7a3 3 0 1 0 .01 0") }
    val Plus: ImageVector by lazy { icon("plus", "M3 12h18M12 3v18") }
    val Right: ImageVector by lazy { icon("right", "M9 5l7 7-7 7") }
    val Signal: ImageVector by lazy { icon("signal", "M4 19v-3m5 3v-7m5 7V8m5 11V4") }
    val Stop: ImageVector by lazy { icon("stop", "M5 5h14v14H5Z") }
    val Switch: ImageVector by lazy { icon("switch", "M2 7h19l-4-4m5 14H3l4 4") }
    val Takeoff: ImageVector by lazy { icon("takeoff", "M12 17V3M6 9l6-6 6 6M3 21h18") }
    val Time: ImageVector by lazy { icon("time", "M12 4a9 9 0 1 0 .01 0M12 8v5l4 2M10 1h4") }
    val Up: ImageVector by lazy { icon("up", "M5 15l7-7 7 7") }
    val Video: ImageVector by lazy { icon("video", "M2 6h13v12H2ZM15 10l7-4v12l-7-4") }
    val Warn: ImageVector by lazy { icon("warn", "M12 2 1 21h22ZM12 9v5m0 3v.1") }
    val Zoom: ImageVector by lazy { icon("zoom", "M10 3a7 7 0 1 0 .01 0M15 15l6 6M7 10h6M10 7v6") }

    // ---- pack 07 (its icons folder: 24 x 24, 2.1 stroke) ----
    val Route: ImageVector by lazy { icon("route", "M3 18A3 3 0 1 0 9 18A3 3 0 1 0 3 18M15 6A3 3 0 1 0 21 6A3 3 0 1 0 15 6M9 18H18A3 3 0 0 0 18 12H6A3 3 0 0 1 6 6H15") }
    val Exposure: ImageVector by lazy { icon("exposure", "M3 3H21V21H3ZM4 20L20 4M6 8H10M8 6V10M14 16H18") }
    val Settings: ImageVector by lazy { icon("settings", "M3 6H8M12 6H21M8 4V8H12V4ZM3 17H13M17 17H21M13 15V19H17V15Z") }
    val Remote: ImageVector by lazy { icon("remote", "M5 7L3 3M19 7L21 3M3 9H21L22 20L16 17H8L2 20ZM6 13H9M7.5 11.5V14.5M16 13H18") }
    val StopSign: ImageVector by lazy { icon("stopsign", "M7 2H17L22 7V17L17 22H7L2 17V7ZM9 9H15V15H9Z") }
    val MapIcon: ImageVector by lazy { icon("map", "M2 5L9 3L15 6L22 4V19L15 21L9 18L2 20ZM9 3V18M15 6V21") }
    val Shield: ImageVector by lazy { icon("shield", "M12 2L21 6V12Q20 19 12 22Q4 19 3 12V6ZM8 12L11 15L16 9") }
    val Checklist: ImageVector by lazy { icon("list", "M3 6L5 8L8 4M12 6H21M3 16L5 18L8 14M12 16H21") }
    val Lock: ImageVector by lazy { icon("lock", "M5 10H19V21H5ZM8 10V7A4 4 0 1 1 16 7V10M12 14V17") }
    val Sun: ImageVector by lazy { icon("sun", "M7 12A5 5 0 1 1 17 12A5 5 0 1 1 7 12M12 2V4M12 20V22M2 12H4M20 12H22M5 5L6 6M18 18L19 19M5 19L6 18M18 6L19 5") }
    val Hand: ImageVector by lazy { icon("hand", "M6 12V6A1.8 1.8 0 1 1 9.6 6V11V4A1.8 1.8 0 1 1 13.2 4V11V5.5A1.8 1.8 0 1 1 16.8 5.5V12V8A1.8 1.8 0 1 1 20.4 8V15Q20 22 14 22H11Q8 22 5 17L2 13Q2 9 6 12Z") }
    val Terrain: ImageVector by lazy { icon("terrain", "M2 19L9 6L13 13L16 8L22 19ZM7 10L9 12L11 10") }
    val Survey: ImageVector by lazy { icon("survey", "M3 8V3H8M16 3H21V8M21 16V21H16M8 21H3V16M5 15L10 10L13 13L16 10L19 13") }
    val Wind: ImageVector by lazy { icon("wind", "M3 8h11a3 3 0 1 0-3-3M3 12h16a3 3 0 1 1-3 3M3 16h8") }
}
