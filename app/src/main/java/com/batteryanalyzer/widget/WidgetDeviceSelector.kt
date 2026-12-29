package com.batteryanalyzer.widget

/**
 * 桌面小组件设备筛选（纯 JVM，可单测）。
 *
 * 背景：`INPUT_DEVICE` 类型的键盘/鼠标/触摸设备不采集 BLE 电量，没有 battery_records；
 * 多设备卡片高度有限，若把它们排在前面，真正有电量的手写笔会被挤出可见区域，
 * 用户看到的就是「桌面卡片不显示手写笔电量」。
 */
object WidgetDeviceSelector {

    data class Candidate(
        val deviceId: Long,
        val hasBatteryLevel: Boolean,
        val lastSeenTime: Long = 0L,
    )

    /** 多设备卡片：只保留有电量读数的设备，按最近活跃降序，最多 maxRows 台 */
    fun pickMulti(
        candidates: List<Candidate>,
        maxRows: Int = DEFAULT_MAX_ROWS,
    ): Set<Long> = candidates
        .filter { it.hasBatteryLevel }
        .sortedByDescending { it.lastSeenTime }
        .take(maxRows)
        .map { it.deviceId }
        .toSet()

    /**
     * 单设备卡片：优先用户配置/选中的设备（须有电量读数），
     * 否则回退到最近活跃的有电量设备；若全部无读数，保留原选中 ID 以显示「--」。
     */
    fun resolveSingle(
        preferredId: Long,
        candidates: List<Candidate>,
    ): Long {
        val withLevel = candidates.filter { it.hasBatteryLevel }
        if (preferredId > 0 && withLevel.any { it.deviceId == preferredId }) return preferredId
        return withLevel.maxByOrNull { it.lastSeenTime }?.deviceId ?: preferredId
    }

    const val DEFAULT_MAX_ROWS = 5
}
