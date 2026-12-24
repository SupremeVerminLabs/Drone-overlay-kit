package com.dronesurvey.core

/** How a published release is read by the in-app updater: names, build number and checksum lines. */
object Release {
    const val APK_NAME = "DroneSurvey.apk"
    const val SUMS_NAME = "SHA256SUMS"

    /** The build number from a tag like "build-58" or a title like "DroneSurvey build 58"; null when neither has one. */
    fun buildNumber(tag: String?, title: String?): Int? {
        val re = Regex("""(?i)\bbuild[\s_-]*(\d{1,9})\b""")
        for (s in listOf(tag, title)) re.find(s ?: continue)?.let { return it.groupValues[1].toInt() }
        return null
    }

    /** The SHA-256 for [file] from a sha256sum-style text ("<64 hex>  name" or "<64 hex> *name"), lower case; null if absent. */
    fun shaFor(sums: String, file: String): String? = sums.lineSequence().map { it.trim() }.mapNotNull { line ->
        val m = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""").find(line) ?: return@mapNotNull null
        if (m.groupValues[2].trim() == file) m.groupValues[1].lowercase() else null
    }.firstOrNull()
}
