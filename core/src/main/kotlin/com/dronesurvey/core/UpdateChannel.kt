package com.dronesurvey.core

/**
 * Feature fork: the main app and the fork's test builds are published to the same public releases repo, kept apart by name.
 * Main builds are normal releases tagged build-N with DroneSurvey.apk and marked Latest. Fork builds are pre-releases tagged
 * fork-build-N with DroneSurvey-fork.apk, never Latest. An install only updates within its own channel; moving to the other
 * one is a separate choice the pilot makes in About.
 */
enum class UpdateChannel(val apkName: String, val label: String) {
    MAIN(Release.APK_NAME, "main app"),
    FORK("DroneSurvey-fork.apk", "feature fork (test builds)");

    val other: UpdateChannel get() = if (this == MAIN) FORK else MAIN

    companion object {
        const val FORK_TAG_PREFIX = "fork-build-"
        /** The version name suffix fork builds carry (app/build.gradle.kts, DS_VERSION_SUFFIX), so a downloaded APK can be told apart. */
        const val FORK_VERSION_SUFFIX = "-fork"

        fun of(name: String?): UpdateChannel = if (name.equals("fork", ignoreCase = true)) FORK else MAIN

        /** Which channel a release belongs to, from its tag. */
        fun ofTag(tag: String?): UpdateChannel = if (tag?.startsWith(FORK_TAG_PREFIX) == true) FORK else MAIN

        /** Which channel a downloaded APK belongs to, from its version name. */
        fun ofVersionName(versionName: String?): UpdateChannel = if (versionName?.endsWith(FORK_VERSION_SUFFIX) == true) FORK else MAIN
    }
}

/** What the updater needs from one release in the repo's list. */
data class ReleaseInfo(val tag: String, val title: String?, val draft: Boolean, val prerelease: Boolean, val assets: Map<String, String>)

object ReleasePick {
    /**
     * The newest release of [channel] from a list (any order): drafts are skipped, a main release must not be a pre-release,
     * a fork release must be one, and it must have a build number, its channel's APK and SHA256SUMS. Null when none fits.
     */
    fun newest(channel: UpdateChannel, releases: List<ReleaseInfo>): Pair<Int, ReleaseInfo>? = releases.asSequence()
        .filter { !it.draft && UpdateChannel.ofTag(it.tag) == channel && it.prerelease == (channel == UpdateChannel.FORK) }
        .filter { it.assets.containsKey(channel.apkName) && it.assets.containsKey(Release.SUMS_NAME) }
        .mapNotNull { r -> Release.buildNumber(r.tag, r.title)?.let { it to r } }
        .maxByOrNull { it.first }
}
