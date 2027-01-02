package com.batteryanalyzer.util

/**
 * 键值映射运行时总门控（纯 JVM，可离线单测）。
 *
 * 背景：控制中心「键值映射」总开关是 DataStore 独立状态，不能仅靠批量改写某台设备的
 * DB 规则来模拟——进程启动时当前设备可能尚未确定（deviceId=-1），且升级迁移可能
 * 新增默认规则，导致用户关闭总开关后 745 仍命中规则并弹出软键盘。
 *
 * 不变量：总开关关闭时，运行时可用规则集合恒为空，与数据库内容、迁移结果、
 * 当前选中设备无关；总开关重新打开后，规则表原样恢复。
 */
object KeyMappingGate {

    fun <T> allowed(masterEnabled: Boolean, rules: List<T>): List<T> =
        if (masterEnabled) rules else emptyList()
}
