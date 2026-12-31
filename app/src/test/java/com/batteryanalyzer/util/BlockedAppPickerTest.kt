package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockedAppPickerTest {

    private val self = "com.batteryanalyzer"
    private val apps = listOf(
        BlockedAppPicker.AppItem("com.batteryanalyzer", "手写笔电量分析"),
        BlockedAppPicker.AppItem("com.limelight.vplus_debug", "Moonlight V+"),
        BlockedAppPicker.AppItem("com.hihonor.notes", "荣耀笔记"),
        BlockedAppPicker.AppItem("com.limelight.vplus_debug", "重复包名"),
        BlockedAppPicker.AppItem("  ", "空包名"),
    )

    @Test
    fun selfPackageIsNeverSelectable() {
        assertFalse(BlockedAppPicker.isSelectable(self, self))
        assertFalse(BlockedAppPicker.isSelectable(" COM.BATTERYANALYZER ", self))
        assertTrue(BlockedAppPicker.isSelectable("com.limelight.vplus_debug", self))
    }

    @Test
    fun filterRemovesSelfAndDuplicates() {
        // 契约：过滤自身与非法包名、按包名去重后，按应用名（空则包名）大小写不敏感排序
        val result = BlockedAppPicker.filter(apps, self, "")
        assertEquals(listOf("com.limelight.vplus_debug", "com.hihonor.notes"), result.map { it.packageName })
    }

    @Test
    fun filterMatchesLabelAndPackageCaseInsensitively() {
        assertEquals(
            listOf("com.limelight.vplus_debug"),
            BlockedAppPicker.filter(apps, self, "VPLUS").map { it.packageName }
        )
        assertEquals(
            listOf("com.hihonor.notes"),
            BlockedAppPicker.filter(apps, self, "笔记").map { it.packageName }
        )
    }
}
