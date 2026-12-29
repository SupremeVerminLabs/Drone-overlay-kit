package com.dronesurvey.core

/** Takes personal data out of crash report text: places, file paths, links, email addresses and serial numbers. */
object CrashScrub {
    private val rules = listOf(
        Regex("""\b(?:https?|content|file)://[^\s"')]+""") to "[link]",
        // a path can hold a file name with spaces, so it runs to the next ": ", quote or bracket
        Regex("""/(?:data|storage|sdcard|mnt|home|Users)/(?:(?!: )[^\n"'()])*""") to "[path]",
        Regex("""[\w.+-]+@[\w-]+\.[\w.-]+""") to "[email]",
        // any number with two or more decimals could be a coordinate
        Regex("""-?\d{1,3}[.,]\d{2,}""") to "[number]",
        Regex("""\b(?=[A-Z0-9]*\d)[A-Z0-9]{10,}\b""") to "[id]",
    )
    fun text(s: String): String = rules.fold(s) { t, (re, to) -> re.replace(t, to) }
}
