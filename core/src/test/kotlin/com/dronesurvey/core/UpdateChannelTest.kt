package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateChannelTest {
    private val sums = Release.SUMS_NAME to "https://x/SHA256SUMS"
    private fun main(n: Int, pre: Boolean = false) = ReleaseInfo("build-$n", "DroneSurvey build $n", false, pre, mapOf(Release.APK_NAME to "https://x/a", sums))
    private fun fork(n: Int, pre: Boolean = true) = ReleaseInfo("fork-build-$n", "DroneSurvey feature fork, build $n", false, pre, mapOf("DroneSurvey-fork.apk" to "https://x/f", sums))

    @Test fun eachChannelOnlySeesItsOwnReleases() {
        val list = listOf(main(60), fork(65), main(62), fork(63))
        assertEquals(62, ReleasePick.newest(UpdateChannel.MAIN, list)!!.first)
        assertEquals(65, ReleasePick.newest(UpdateChannel.FORK, list)!!.first)
    }

    @Test fun mismarkedOrIncompleteReleasesAreSkipped() {
        // a fork build not marked pre-release, a main build marked pre-release, a draft, and one missing its checksums
        val list = listOf(fork(70, pre = false), main(71, pre = true), main(72).copy(draft = true), main(73).copy(assets = mapOf(Release.APK_NAME to "u")), main(61))
        assertEquals(61, ReleasePick.newest(UpdateChannel.MAIN, list)!!.first)
        assertNull(ReleasePick.newest(UpdateChannel.FORK, list))
        // a fork tag carrying the main APK name is still not a main release
        assertNull(ReleasePick.newest(UpdateChannel.MAIN, listOf(ReleaseInfo("fork-build-80", null, false, false, mapOf(Release.APK_NAME to "u", sums)))))
    }

    @Test fun channelFromNameTagAndVersion() {
        assertEquals(UpdateChannel.FORK, UpdateChannel.of("fork"))
        assertEquals(UpdateChannel.MAIN, UpdateChannel.of(null))
        assertEquals(UpdateChannel.FORK, UpdateChannel.ofTag("fork-build-3"))
        assertEquals(UpdateChannel.MAIN, UpdateChannel.ofTag("build-3"))
        assertEquals(UpdateChannel.FORK, UpdateChannel.ofVersionName("0.2.64-fork"))
        assertEquals(UpdateChannel.MAIN, UpdateChannel.ofVersionName("0.2.64"))
        assertEquals(UpdateChannel.MAIN, UpdateChannel.FORK.other)
    }
}
