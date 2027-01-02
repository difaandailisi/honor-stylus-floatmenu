package com.batteryanalyzer.util

/**
 * 745 软键盘规则的一次性迁移判定（纯 JVM，可离线单测）。
 *
 * 背景：3.0A 之前实验包用硬触发响应 745，不写映射规则；转正后改为正式规则链路，
 * 升级用户若从未点过「一键配置」，数据库里没有 745 规则，导致 745 事件到达无障碍服务
 * 却无规则命中、按键被静默放行。
 *
 * 核心不变量：
 * 1. 仅当「从未迁移过」且「全设备不存在任何 745 规则」时才插入默认启用规则；
 *    已存在 745 规则（哪怕被用户禁用）说明用户做过选择，绝不覆盖或重新启用；
 * 2. 迁移只执行一次，由 SharedPreferences 标记持久化；
 * 3. 默认规则宿主优先选名称含「键盘 / Keyboard」的输入设备，与用户一键配置等价。
 */
object SoftKeyboardRuleMigration {

    const val KEY_MIGRATED = "key_745_soft_keyboard_rule_migrated"
    const val SOURCE_KEY_VOICE_INPUT = 745

    data class HostDevice(val id: Long, val name: String)

    fun shouldMigrate(migrated: Boolean, existingSourceKeys: Collection<Int>): Boolean =
        !migrated && SOURCE_KEY_VOICE_INPUT !in existingSourceKeys

    /** 优先选实体键盘设备；没有显式键盘设备时回退到最后一个输入设备；无设备则返回 null */
    fun pickHostDevice(devices: List<HostDevice>): Long? {
        if (devices.isEmpty()) return null
        val keyboards = devices.filter {
            "键盘" in it.name || "keyboard" in it.name.lowercase()
        }
        return (keyboards.ifEmpty { devices }).maxByOrNull { it.id }?.id
    }
}
