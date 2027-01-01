package com.dronesurvey.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The 96 stroke icons from Astra pack 13 (r2d/icons: viewBox 24, 1.85 stroke, round caps and joins), as Compose vectors.
 * Generated from the pack's SVG files; edit the pack and regenerate rather than hand-editing paths. White strokes: tint them
 * where they are drawn (Icon(..., tint = p.text)). Draw them 24 dp inside a 48 dp target. [forCommand] maps the pack's
 * command names (icon-map.json) to icons. [DsIcons] keeps the older pack 01/07 set, so existing screens don't change.
 */
object FlightIcons {
    private fun icon(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), stroke = SolidColor(Color.White), strokeLineWidth = 1.85f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        .build()

    val Abort: ImageVector by lazy { icon("abort", "M4 4L20 20M20 4L4 20") }
    val Aircraft: ImageVector by lazy { icon("aircraft", "M6 6L18 18M18 6L6 18M9 6A3 3 0 1 1 3 6A3 3 0 1 1 9 6M21 6A3 3 0 1 1 15 6A3 3 0 1 1 21 6M9 18A3 3 0 1 1 3 18A3 3 0 1 1 9 18M21 18A3 3 0 1 1 15 18A3 3 0 1 1 21 18") }
    val Area: ImageVector by lazy { icon("area", "M3 5L18 3L21 17L10 21L3 15ZM6 12L11 7M9 16L16 9M14 17L18 13") }
    val Back: ImageVector by lazy { icon("back", "M20 12H4L11 5M4 12L11 19") }
    val Battery: ImageVector by lazy { icon("battery", "M2 6H19V18H2ZM22 10V14M6 10V14M10 10V14M14 10V14") }
    val Blind: ImageVector by lazy { icon("blind", "M2 2L22 22M9 4Q17 1 21 12M4 7Q0 20 15 21M9 12Q9 15 12 15") }
    val Calendar: ImageVector by lazy { icon("calendar", "M3 5H21V21H3ZM7 3V8M17 3V8M3 11H21") }
    val Camera: ImageVector by lazy { icon("camera", "M3 7H7L9 4H15L17 7H21V20H3ZM16 13A4 4 0 1 1 8 13A4 4 0 1 1 16 13Z") }
    val Charge: ImageVector by lazy { icon("charge", "M14 2L5 14H11L10 22L19 10H13Z") }
    val Check: ImageVector by lazy { icon("check", "M4 13L9 18L21 5") }
    val Checklist: ImageVector by lazy { icon("checklist", "M3 6L5 8L9 4M13 6H21M3 16L5 18L9 14M13 16H21") }
    val Clock: ImageVector by lazy { icon("clock", "M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12ZM12 6V12L16 15") }
    val Cloud: ImageVector by lazy { icon("cloud", "M4 9h.5M8 5h.5M12 9h.5M16 5h.5M20 9h.5M8 13h.5M16 13h.5M4 17h.5M12 17h.5M20 17h.5M8 21h.5M16 21h.5") }
    val Collapse: ImageVector by lazy { icon("collapse", "M5 15L12 8L19 15") }
    val Compare: ImageVector by lazy { icon("compare", "M12 2V22M8 5H3V19H8M16 5H21V19H16") }
    val Corridor: ImageVector by lazy { icon("corridor", "M2 16L8 10L14 12L20 4M5 20L10 15L16 17L23 8") }
    val Coverage: ImageVector by lazy { icon("coverage", "M3 3H21V21H3ZM9 3V21M15 3V21M3 9H21M3 15H21") }
    val Cube: ImageVector by lazy { icon("cube", "M12 2L21 7V17L12 22L3 17V7ZM3 7L12 12L21 7M12 12V22") }
    val Delete: ImageVector by lazy { icon("delete", "M3 6H21M6 6L7 21H17L18 6M9 3H15M10 10V17M14 10V17") }
    val Distance: ImageVector by lazy { icon("distance", "M3 18L18 3L22 7L7 22ZM8 13L10 15M12 9L14 11M16 5L18 7") }
    val DoubleGrid: ImageVector by lazy { icon("double-grid", "M3 21V3H9V21H15V3H21V21M2 6H22M2 12H22M2 18H22") }
    val Edit: ImageVector by lazy { icon("edit", "M3 21L4 16L17 3L21 7L8 20ZM14 6L18 10") }
    val Emergency: ImageVector by lazy { icon("emergency", "M8 2H16L22 8V16L16 22H8L2 16V8ZM12 7V13M12 17h.1") }
    val Ev: ImageVector by lazy { icon("ev", "M3 3H21V21H3ZM3 21L21 3M6 8H10M8 6V10M14 16H18") }
    val Expand: ImageVector by lazy { icon("expand", "M5 9L12 16L19 9") }
    val Export: ImageVector by lazy { icon("export", "M4 14V21H20V14M12 15V3M7 8L12 3L17 8") }
    val Facade: ImageVector by lazy { icon("facade", "M4 21V6L20 2V21ZM8 10L16 8V12L8 14V18L16 16") }
    val File: ImageVector by lazy { icon("file", "M5 2H14L20 8V22H5ZM14 2V8H20") }
    val Frustum: ImageVector by lazy { icon("frustum", "M12 2L2 17L15 21L22 15L9 12L2 17M12 2L15 21M12 2L22 15M12 2L9 12") }
    val Gimbal: ImageVector by lazy { icon("gimbal", "M3 5H19V13M6 5V12A6 6 0 0 0 18 12M15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12Z") }
    val Gps: ImageVector by lazy { icon("gps", "M3 4L8 9M16 16L21 21M5 12L12 5L19 12L12 19ZM4 14Q4 20 10 20") }
    val Grid: ImageVector by lazy { icon("grid", "M3 21V3H9V21H15V3H21V21") }
    val Haptics: ImageVector by lazy { icon("haptics", "M8 4H16V20H8ZM4 8V16M20 8V16") }
    val Heading: ImageVector by lazy { icon("heading", "M12 2L20 21L12 16L4 21Z") }
    val Health: ImageVector by lazy { icon("health", "M2 12H7L10 4L14 20L17 12H22") }
    val Height: ImageVector by lazy { icon("height", "M12 3V21M7 8L12 3L17 8M7 16L12 21L17 16M3 3V21") }
    val Hide: ImageVector by lazy { icon("hide", "M2 2L22 22M3 10L2 12Q6 19 14 18M9 6Q17 4 22 12L20 15") }
    val Home: ImageVector by lazy { icon("home", "M3 11L12 3L21 11M5 10V21H19V10M10 21V15H14V21") }
    val Horizon: ImageVector by lazy { icon("horizon", "M2 12H7L9 14M22 12H17L15 14M8 5H16M6 19H18M12 12h.1") }
    val Import: ImageVector by lazy { icon("import", "M4 14V21H20V14M12 3V15M7 10L12 15L17 10") }
    val Info: ImageVector by lazy { icon("info", "M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12ZM12 11V17M12 7h.1") }
    val Inset: ImageVector by lazy { icon("inset", "M3 4H21V20H3ZM11 11H18V17H11Z") }
    val Land: ImageVector by lazy { icon("land", "M3 21H21M12 3V17M6 11L12 17L18 11") }
    val Layers: ImageVector by lazy { icon("layers", "M2 7L12 2L22 7L12 12ZM3 12L12 17L21 12M3 17L12 22L21 17") }
    val Layout: ImageVector by lazy { icon("layout", "M3 4H11V11H3ZM15 4H21V20H15ZM3 15H11V20H3Z") }
    val Locate: ImageVector by lazy { icon("locate", "M3 11L21 3L13 21L11 13Z") }
    val Lock: ImageVector by lazy { icon("lock", "M5 10H19V21H5ZM8 10V6A4 4 0 0 1 16 6V10M12 14V17") }
    val Log: ImageVector by lazy { icon("log", "M5 3H20V21H5ZM3 8H7M3 16H7M11 9H17M11 14H17") }
    val Maintenance: ImageVector by lazy { icon("maintenance", "M4 17L12 9Q11 2 18 3L15 6L18 9L21 6Q22 13 15 12L7 21Z") }
    val Map: ImageVector by lazy { icon("map", "M3 5L9 3L15 5L21 3V19L15 21L9 19L3 21ZM9 3V19M15 5V21") }
    val Mark: ImageVector by lazy { icon("mark", "M4 10A8 8 0 1 1 20 10Q20 15 12 22Q4 15 4 10M8 10H16M12 6V14") }
    val Minus: ImageVector by lazy { icon("minus", "M3 12H21") }
    val More: ImageVector by lazy { icon("more", "M5 12h.3M12 12h.3M19 12h.3") }
    val Move: ImageVector by lazy { icon("move", "M2 12H22M12 2V22M5 9L2 12L5 15M19 9L22 12L19 15M9 5L12 2L15 5M9 19L12 22L15 19") }
    val Next: ImageVector by lazy { icon("next", "M4 12H20L13 5M20 12L13 19") }
    val Night: ImageVector by lazy { icon("night", "M19 16Q8 16 9 3A9 9 0 1 0 21 16Z") }
    val Note: ImageVector by lazy { icon("note", "M3 3H21V15L15 21H3ZM15 21V15H21M7 8H16M7 12H11") }
    val Orbit: ImageVector by lazy { icon("orbit", "M20 7A9 9 0 1 0 21 15M15 7H21V2M14 12A2 2 0 1 1 10 12A2 2 0 1 1 14 12Z") }
    val Pair: ImageVector by lazy { icon("pair", "M10 7H8A5 5 0 0 0 8 17H10M14 7H16A5 5 0 0 1 16 17H14M8 12H16") }
    val Pause: ImageVector by lazy { icon("pause", "M6 4H9V20H6ZM15 4H18V20H15Z") }
    val Pin: ImageVector by lazy { icon("pin", "M20 10Q20 15 12 22Q4 15 4 10A8 8 0 1 1 20 10ZM15 10A3 3 0 1 1 9 10A3 3 0 1 1 15 10Z") }
    val Play: ImageVector by lazy { icon("play", "M6 3L20 12L6 21Z") }
    val Plus: ImageVector by lazy { icon("plus", "M3 12H21M12 3V21") }
    val Qr: ImageVector by lazy { icon("qr", "M3 3H9V9H3ZM15 3H21V9H15ZM3 15H9V21H3ZM14 14H17V17H21V21M14 20H16") }
    val Radar: ImageVector by lazy { icon("radar", "M21 12A9 9 0 1 1 12 3M17 12A5 5 0 1 1 12 7M12 12L20 4") }
    val Refresh: ImageVector by lazy { icon("refresh", "M20 9A8 8 0 1 0 20 16M15 9H21V3") }
    val Remote: ImageVector by lazy { icon("remote", "M4 8H20L22 20H18L15 16H9L6 20H2ZM7 4V8M17 4V8M6 12H10M8 10V14M16 12H17") }
    val Report: ImageVector by lazy { icon("report", "M5 2H19V22H5ZM9 8H15M9 12H15M9 16H12") }
    val Return: ImageVector by lazy { icon("return", "M20 11A8 8 0 1 0 12 20H21M17 16L21 20L17 23M9 8V14M15 8V14M9 11H15") }
    val Route: ImageVector by lazy { icon("route", "M3 20H16A4 4 0 0 0 16 12H8A4 4 0 0 1 8 4H21M17 1L21 4L17 7") }
    val Save: ImageVector by lazy { icon("save", "M3 3H17L21 7V21H3ZM8 3V9H16V3M8 21V14H16V21") }
    val Settings: ImageVector by lazy { icon("settings", "M3 6H7M11 6H21M3 18H13M17 18H21M7 3H11V9H7ZM13 15H17V21H13Z") }
    val Share: ImageVector by lazy { icon("share", "M3 10H8V15H3ZM16 3H21V8H16ZM16 16H21V21H16ZM8 11L16 6M8 14L16 18") }
    val Shutter: ImageVector by lazy { icon("shutter", "M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12ZM17 12A5 5 0 1 1 7 12A5 5 0 1 1 17 12Z") }
    val Signal: ImageVector by lazy { icon("signal", "M4 20V17M9 20V13M14 20V9M19 20V4") }
    val Site: ImageVector by lazy { icon("site", "M3 6H10L13 9H21V20H3Z") }
    val Skip: ImageVector by lazy { icon("skip", "M4 5L15 12L4 19ZM19 5V19") }
    val Sound: ImageVector by lazy { icon("sound", "M3 9H7L12 4V20L7 15H3ZM16 9Q19 12 16 15M19 5Q25 12 19 19") }
    val Spiral: ImageVector by lazy { icon("spiral", "M9 22V3H15V22M3 7C3 15 21 10 21 6S3 11 3 15S21 18 21 13") }
    val Split: ImageVector by lazy { icon("split", "M3 4H21V20H3ZM12 4V20") }
    val Stop: ImageVector by lazy { icon("stop", "M5 5H19V19H5Z") }
    val Swap: ImageVector by lazy { icon("swap", "M3 7H20L16 3M21 17H4L8 21") }
    val Takeoff: ImageVector by lazy { icon("takeoff", "M3 20H21M12 16V3M6 9L12 3L18 9") }
    val Target: ImageVector by lazy { icon("target", "M12 2V7M12 17V22M2 12H7M17 12H22M20 12A8 8 0 1 1 4 12A8 8 0 1 1 20 12Z") }
    val Terrain: ImageVector by lazy { icon("terrain", "M2 20L8 12L13 16L18 9L22 16M2 12L8 4L13 8L18 2L22 8") }
    val Thermal: ImageVector by lazy { icon("thermal", "M9 14V5A3 3 0 1 1 15 5V14A5 5 0 1 1 9 14ZM12 9V18M18 6H21M18 10H20") }
    val Undo: ImageVector by lazy { icon("undo", "M3 10H15A6 6 0 0 1 15 22M8 5L3 10L8 15") }
    val Usb: ImageVector by lazy { icon("usb", "M12 22V3L9 6M12 3L15 6M6 8V12L12 17L18 12V8M16 8H20") }
    val Video: ImageVector by lazy { icon("video", "M3 6H15V18H3ZM15 10L21 6V18L15 14") }
    val View: ImageVector by lazy { icon("view", "M2 12Q12 -2 22 12Q12 26 2 12ZM15 12A3 3 0 1 1 9 12A3 3 0 1 1 15 12Z") }
    val Volume: ImageVector by lazy { icon("volume", "M3 7L12 3L21 7V18L12 22L3 18ZM3 7L12 11L21 7M12 11V22M3 12L12 16L21 12") }
    val Warning: ImageVector by lazy { icon("warning", "M12 3L22 21H2ZM12 10V14M12 17h.1") }
    val Waypoint: ImageVector by lazy { icon("waypoint", "M3 15H8V20H3ZM16 4H21V9H16ZM5 15V7H16M9 17H19V12") }
    val Wide: ImageVector by lazy { icon("wide", "M3 9V4H9M15 4H21V9M21 15V20H15M9 20H3V15M7 12H17M10 9L7 12L10 15M14 9L17 12L14 15") }
    val Wind: ImageVector by lazy { icon("wind", "M3 8H14A3 3 0 1 0 11 5M3 12H19A2 2 0 1 0 17 10M3 16H13A3 3 0 1 1 10 19") }
    val Zoom: ImageVector by lazy { icon("zoom", "M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10ZM15 15L21 21M7 10H13M10 7V13") }

    /** Every icon by its pack file name (without .svg). */
    val byName: Map<String, () -> ImageVector> = mapOf(
        "abort" to { Abort },
        "aircraft" to { Aircraft },
        "area" to { Area },
        "back" to { Back },
        "battery" to { Battery },
        "blind" to { Blind },
        "calendar" to { Calendar },
        "camera" to { Camera },
        "charge" to { Charge },
        "check" to { Check },
        "checklist" to { Checklist },
        "clock" to { Clock },
        "cloud" to { Cloud },
        "collapse" to { Collapse },
        "compare" to { Compare },
        "corridor" to { Corridor },
        "coverage" to { Coverage },
        "cube" to { Cube },
        "delete" to { Delete },
        "distance" to { Distance },
        "double-grid" to { DoubleGrid },
        "edit" to { Edit },
        "emergency" to { Emergency },
        "ev" to { Ev },
        "expand" to { Expand },
        "export" to { Export },
        "facade" to { Facade },
        "file" to { File },
        "frustum" to { Frustum },
        "gimbal" to { Gimbal },
        "gps" to { Gps },
        "grid" to { Grid },
        "haptics" to { Haptics },
        "heading" to { Heading },
        "health" to { Health },
        "height" to { Height },
        "hide" to { Hide },
        "home" to { Home },
        "horizon" to { Horizon },
        "import" to { Import },
        "info" to { Info },
        "inset" to { Inset },
        "land" to { Land },
        "layers" to { Layers },
        "layout" to { Layout },
        "locate" to { Locate },
        "lock" to { Lock },
        "log" to { Log },
        "maintenance" to { Maintenance },
        "map" to { Map },
        "mark" to { Mark },
        "minus" to { Minus },
        "more" to { More },
        "move" to { Move },
        "next" to { Next },
        "night" to { Night },
        "note" to { Note },
        "orbit" to { Orbit },
        "pair" to { Pair },
        "pause" to { Pause },
        "pin" to { Pin },
        "play" to { Play },
        "plus" to { Plus },
        "qr" to { Qr },
        "radar" to { Radar },
        "refresh" to { Refresh },
        "remote" to { Remote },
        "report" to { Report },
        "return" to { Return },
        "route" to { Route },
        "save" to { Save },
        "settings" to { Settings },
        "share" to { Share },
        "shutter" to { Shutter },
        "signal" to { Signal },
        "site" to { Site },
        "skip" to { Skip },
        "sound" to { Sound },
        "spiral" to { Spiral },
        "split" to { Split },
        "stop" to { Stop },
        "swap" to { Swap },
        "takeoff" to { Takeoff },
        "target" to { Target },
        "terrain" to { Terrain },
        "thermal" to { Thermal },
        "undo" to { Undo },
        "usb" to { Usb },
        "video" to { Video },
        "view" to { View },
        "volume" to { Volume },
        "warning" to { Warning },
        "waypoint" to { Waypoint },
        "wide" to { Wide },
        "wind" to { Wind },
        "zoom" to { Zoom }
    )

    /** The pack's command names (icon-map.json) to icon file names; several commands share one icon. */
    private val commands: Map<String, String> = mapOf(
        "home" to "home",
        "return" to "return",
        "takeoff" to "takeoff",
        "land" to "land",
        "stop" to "stop",
        "emergency" to "emergency",
        "abort" to "abort",
        "pause" to "pause",
        "play" to "play",
        "skip" to "skip",
        "pin" to "pin",
        "mark" to "mark",
        "target" to "target",
        "locate" to "locate",
        "wind" to "wind",
        "horizon" to "horizon",
        "heading" to "heading",
        "radar" to "radar",
        "blind" to "blind",
        "map" to "map",
        "layers" to "layers",
        "split" to "split",
        "inset" to "inset",
        "swap" to "swap",
        "layout" to "layout",
        "move" to "move",
        "night" to "night",
        "camera" to "camera",
        "video" to "video",
        "shutter" to "shutter",
        "zoom" to "zoom",
        "wide" to "wide",
        "thermal" to "thermal",
        "ev" to "ev",
        "gimbal" to "gimbal",
        "grid" to "grid",
        "double-grid" to "double-grid",
        "corridor" to "corridor",
        "orbit" to "orbit",
        "facade" to "facade",
        "spiral" to "spiral",
        "terrain" to "terrain",
        "waypoint" to "waypoint",
        "route" to "route",
        "coverage" to "coverage",
        "battery" to "battery",
        "charge" to "charge",
        "health" to "health",
        "aircraft" to "aircraft",
        "remote" to "remote",
        "pair" to "pair",
        "usb" to "usb",
        "signal" to "signal",
        "gps" to "gps",
        "site" to "site",
        "log" to "log",
        "clock" to "clock",
        "calendar" to "calendar",
        "share" to "share",
        "view" to "view",
        "hide" to "hide",
        "file" to "file",
        "report" to "report",
        "note" to "note",
        "export" to "export",
        "import" to "import",
        "qr" to "qr",
        "compare" to "compare",
        "cube" to "cube",
        "cloud" to "cloud",
        "distance" to "distance",
        "area" to "area",
        "height" to "height",
        "volume" to "volume",
        "frustum" to "frustum",
        "warning" to "warning",
        "info" to "info",
        "check" to "check",
        "checklist" to "checklist",
        "settings" to "settings",
        "undo" to "undo",
        "edit" to "edit",
        "delete" to "delete",
        "save" to "save",
        "lock" to "lock",
        "refresh" to "refresh",
        "back" to "back",
        "next" to "next",
        "expand" to "expand",
        "collapse" to "collapse",
        "plus" to "plus",
        "minus" to "minus",
        "more" to "more",
        "maintenance" to "maintenance",
        "sound" to "sound",
        "haptics" to "haptics",
        "resume" to "play",
        "preview" to "play",
        "confirm" to "check",
        "close" to "abort",
        "sign-out" to "back",
        "cancel" to "abort",
        "recenter" to "locate",
        "open" to "site",
        "load" to "import",
        "add" to "plus",
        "remove" to "delete",
        "select" to "check",
        "pan" to "move",
        "drag" to "move",
        "batch-edit" to "edit",
        "inspect" to "view",
        "enable" to "check",
        "disable" to "minus",
        "report-cover" to "report",
        "csv" to "file",
        "pdf" to "report",
        "wpml" to "file",
        "kmz" to "layers",
        "kml" to "layers",
        "reset" to "refresh",
        "retry" to "refresh",
        "update" to "import",
        "replay" to "refresh",
        "history" to "log",
        "sync" to "refresh",
        "coverage-gap" to "coverage",
        "measure" to "distance",
        "run-checks" to "checklist",
        "jump" to "target",
        "orthomosaic" to "map",
        "elevation" to "terrain",
        "mesh" to "cube",
        "point-cloud" to "cloud",
        "orbit-view" to "orbit",
        "share-end" to "abort",
        "end-session" to "abort",
        "start" to "play",
        "onboarding" to "info",
        "approve" to "check",
        "retire" to "warning",
        "hold" to "clock",
        "action-list" to "more",
        "airspace" to "layers",
        "ar" to "target",
        "record" to "video",
        "speed" to "wind",
        "pitch" to "gimbal",
        "clear" to "abort",
        "offline" to "blind",
        "sort" to "swap",
        "redo-scan" to "refresh"
    )

    /** The icon for a command such as "return", "recenter" or "export", or null when the pack has none. */
    fun forCommand(command: String): ImageVector? = commands[command]?.let { byName[it]?.invoke() }
}
