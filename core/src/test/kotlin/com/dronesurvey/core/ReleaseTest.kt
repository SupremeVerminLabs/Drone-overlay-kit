package com.dronesurvey.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReleaseTest {
    @Test fun readsTheBuildNumberFromTagOrTitle() {
        assertEquals(58, Release.buildNumber("build-58", null))
        assertEquals(58, Release.buildNumber("latest", "DroneSurvey build 58"))
        assertEquals(7, Release.buildNumber(null, "Build 7"))
        assertNull(Release.buildNumber("latest", "Rolling build from main"))
        assertNull(Release.buildNumber("v1.0", ""))
    }

    @Test fun findsTheApkChecksum() {
        val a = "a".repeat(64); val b = "B".repeat(64)
        val sums = "$a  other.apk\n$b *DroneSurvey.apk\n"
        assertEquals("b".repeat(64), Release.shaFor(sums, "DroneSurvey.apk"))
        assertEquals(a, Release.shaFor(sums, "other.apk"))
        assertNull(Release.shaFor(sums, "missing.apk"))
        assertNull(Release.shaFor("not a checksum  DroneSurvey.apk", "DroneSurvey.apk"))
    }
}
