package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StylusAppExclusionTest {

    @Test
    fun `空名单不屏蔽任何应用`() {
        assertFalse(StylusAppExclusion.isBlocked("com.limelight.vplus_debug", emptySet()))
        assertFalse(StylusAppExclusion.isBlocked(null, emptySet()))
    }

    @Test
    fun `前台包名命中屏蔽名单时返回 true`() {
        val blocked = StylusAppExclusion.sanitize(listOf(" com.limelight.vplus_debug ", "com.tencent.mm"))
        assertTrue(StylusAppExclusion.isBlocked("com.limelight.vplus_debug", blocked))
        assertTrue(StylusAppExclusion.isBlocked("COM.LIMELIGHT.VPLUS_DEBUG", blocked))
    }

    @Test
    fun `非名单应用仍可触发`() {
        val blocked = StylusAppExclusion.sanitize(listOf("com.limelight.vplus_debug"))
        assertFalse(StylusAppExclusion.isBlocked("com.hihonor.notepad", blocked))
    }

    @Test
    fun `规范化过滤非法与重复包名`() {
        val clean = StylusAppExclusion.sanitize(
            listOf("  Com.Example.App ", "com.example.app", "ab", "com.bad app", "")
        )
        assertEquals(setOf("com.example.app"), clean)
        assertFalse(StylusAppExclusion.isBlocked(null, clean))
    }

    @Test
    fun `解析 topResumedActivity 行提取包名`() {
        val line = "    topResumedActivity=ActivityRecord{243414663 u0 com.limelight.vplus_debug/com.limelight.Game t363}"
        assertEquals("com.limelight.vplus_debug", StylusAppExclusion.parseTopResumedPackage(line))
    }

    @Test
    fun `无效 topResumedActivity 行返回 null`() {
        assertNull(StylusAppExclusion.parseTopResumedPackage("    mFocusedApp=null"))
        assertNull(StylusAppExclusion.parseTopResumedPackage(""))
    }
}
