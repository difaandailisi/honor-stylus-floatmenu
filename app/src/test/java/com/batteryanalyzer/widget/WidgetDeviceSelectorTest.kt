package com.batteryanalyzer.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetDeviceSelectorTest {

    @Test
    fun `多设备卡片过滤无电量输入设备且手写笔优先显示`() {
        val candidates = listOf(
            WidgetDeviceSelector.Candidate(1, false, 9_000L), // INPUT_DEVICE 鼠标
            WidgetDeviceSelector.Candidate(2, false, 8_000L), // INPUT_DEVICE 键盘
            WidgetDeviceSelector.Candidate(3, false, 7_000L), // INPUT_DEVICE 触摸
            WidgetDeviceSelector.Candidate(4, true, 6_000L),  // BLE 手写笔
        )
        assertEquals(setOf(4L), WidgetDeviceSelector.pickMulti(candidates))
    }

    @Test
    fun `多设备卡片按最近活跃排序并限制行数`() {
        val candidates = listOf(
            WidgetDeviceSelector.Candidate(10, true, 1_000L),
            WidgetDeviceSelector.Candidate(11, true, 5_000L),
            WidgetDeviceSelector.Candidate(12, true, 3_000L),
        )
        assertEquals(setOf(11L, 12L), WidgetDeviceSelector.pickMulti(candidates, maxRows = 2))
    }

    @Test
    fun `单设备卡片在选中设备无电量时回退到有电量设备`() {
        val candidates = listOf(
            WidgetDeviceSelector.Candidate(2, false, 9_000L),
            WidgetDeviceSelector.Candidate(4, true, 6_000L),
        )
        assertEquals(4L, WidgetDeviceSelector.resolveSingle(2L, candidates))
        assertEquals(4L, WidgetDeviceSelector.resolveSingle(4L, candidates))
    }

    @Test
    fun `全部无电量时保留原选中ID显示占位`() {
        val candidates = listOf(WidgetDeviceSelector.Candidate(2, false, 9_000L))
        assertEquals(2L, WidgetDeviceSelector.resolveSingle(2L, candidates))
    }
}
