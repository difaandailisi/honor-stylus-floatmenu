package com.batteryanalyzer.util

import com.batteryanalyzer.model.DeviceKeyMapping

/** 单台设备的映射规则统计（总数与启用数） */
data class MappingCount(val total: Int, val enabled: Int) {
    val isActive: Boolean get() = enabled > 0
}

/**
 * 全设备映射规则聚合（纯 JVM，无 Android 依赖）。
 * 控制中心以此展示「每台设备各有多少条规则、启用几条」，而不是单选一个设备。
 */
object DeviceMappingStats {
    fun countByDevice(mappings: List<DeviceKeyMapping>): Map<Long, MappingCount> =
        mappings.groupBy { it.deviceId }.mapValues { (_, rows) ->
            MappingCount(rows.size, rows.count { it.isEnabled })
        }

    fun totalEnabled(counts: Map<Long, MappingCount>): Int =
        counts.values.sumOf { it.enabled }
}
