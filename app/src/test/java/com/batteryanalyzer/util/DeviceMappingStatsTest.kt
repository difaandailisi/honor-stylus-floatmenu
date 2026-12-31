package com.batteryanalyzer.util

import com.batteryanalyzer.model.DeviceKeyMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 多设备映射统计回归测试：确保控制中心能看到所有设备的规则数而非单一设备 */
class DeviceMappingStatsTest {

    private fun row(deviceId: Long, enabled: Boolean) = DeviceKeyMapping(
        id = deviceId * 10 + if (enabled) 1 else 0,
        deviceId = deviceId,
        sourceKeyCode = 745,
        targetKeyCode = 4,
        isEnabled = enabled
    )

    @Test
    fun `counts every device independently`() {
        val stats = DeviceMappingStats.countByDevice(
            listOf(row(1, true), row(1, true), row(1, false), row(2, true), row(3, false))
        )
        assertEquals(3, stats.size)
        assertEquals(MappingCount(3, 2), stats[1])
        assertEquals(MappingCount(1, 1), stats[2])
        assertEquals(MappingCount(1, 0), stats[3])
        assertTrue(stats[1]!!.isActive)
        assertFalse(stats[3]!!.isActive)
        assertEquals(3, DeviceMappingStats.totalEnabled(stats))
    }

    @Test
    fun `empty mappings yield empty stats`() {
        val stats = DeviceMappingStats.countByDevice(emptyList())
        assertTrue(stats.isEmpty())
        assertEquals(0, DeviceMappingStats.totalEnabled(stats))
    }
}
