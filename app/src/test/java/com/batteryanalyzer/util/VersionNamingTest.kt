package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.fail
import org.junit.Test

class VersionNamingTest {

    @Test
    fun baselineIs30() {
        assertEquals("3.0", VersionNaming.versionNameFor(10))
    }

    @Test
    fun firstFiveReleasesUseAtoE() {
        assertEquals("3.0A", VersionNaming.versionNameFor(11))
        assertEquals("3.0B", VersionNaming.versionNameFor(12))
        assertEquals("3.0C", VersionNaming.versionNameFor(13))
        assertEquals("3.0D", VersionNaming.versionNameFor(14))
        assertEquals("3.0E", VersionNaming.versionNameFor(15))
    }

    @Test
    fun minorIncrementsEveryFiveReleases() {
        assertEquals("3.1F", VersionNaming.versionNameFor(16))
        assertEquals("3.1G", VersionNaming.versionNameFor(17))
        assertEquals("3.1J", VersionNaming.versionNameFor(20))
        assertEquals("3.2K", VersionNaming.versionNameFor(21))
    }

    @Test
    fun lettersRunThroughZBeforeWrapping() {
        assertEquals("3.4Y", VersionNaming.versionNameFor(35))
        assertEquals("3.5Z", VersionNaming.versionNameFor(36))
        assertEquals("3.5A", VersionNaming.versionNameFor(37))
    }

    @Test
    fun everyReleaseHasUniqueVersionName() {
        val names = (10..200).map { VersionNaming.versionNameFor(it) }.toSet()
        assertEquals(191, names.size)
    }

    @Test
    fun belowBaseCodeIsRejected() {
        for (code in listOf(Int.MIN_VALUE, 0, 9)) {
            try {
                VersionNaming.versionNameFor(code)
                fail("versionCode=$code should be rejected")
            } catch (expected: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun apkFileNameHasNoFeatureSuffix() {
        assertEquals("BatteryAnalyzer-v3.0-debug.apk", VersionNaming.apkFileName(10, "debug"))
        assertEquals("BatteryAnalyzer-v3.0A-debug.apk", VersionNaming.apkFileName(11, "debug"))
        assertEquals("BatteryAnalyzer-v3.1F-release.apk", VersionNaming.apkFileName(16, "release"))
    }

    @Test
    fun applicationIdIsFixed() {
        assertEquals("com.batteryanalyzer", VersionNaming.APPLICATION_ID)
        assertNotEquals("com.batteryanalyzer.v3", VersionNaming.APPLICATION_ID)
    }
}
