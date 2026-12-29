package com.batteryanalyzer.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 每设备键值映射表
 *
 * 每个设备拥有独立的源键值→目标键值映射规则。
 * [isEnabled] 同时充当"启用锁定"：开启后映射生效且UI禁止编辑，关闭后方可修改。
 */
@Entity(
    tableName = "device_key_mappings",
    foreignKeys = [
        ForeignKey(
            entity = DeviceInfo::class,
            parentColumns = ["id"],
            childColumns = ["deviceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["deviceId"])]  // v6: 移除 unique，允许每设备多条映射
)
data class DeviceKeyMapping(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: Long,                       // 关联设备 (FK → DeviceInfo.id)
    val sourceKeyCode: Int = -1,              // 原始键值
    val targetKeyCode: Int = -1,              // 映射目标键值（ACTION_SHOW_SOFT_KEYBOARD 时可为 -1）
    val sourceLabel: String = "",             // 原始键值友好名称
    val targetLabel: String = "",             // 目标键值友好名称
    val isEnabled: Boolean = false,           // 启用锁定开关（启用后映射激活+UI锁定）
    val injectionMethod: String = "",         // 注入方式 (SHIZUKU/ACCESSIBILITY/SHELL)
    val actionType: String = ACTION_KEY,      // KEY=注入目标键值；SHOW_SOFT_KEYBOARD=唤出软键盘
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val ACTION_KEY = "KEY"
        const val ACTION_SHOW_SOFT_KEYBOARD = "SHOW_SOFT_KEYBOARD"

        /** 判定一条映射配置是否完整：软键盘动作不需要目标键值，其余动作必须配置目标键值 */
        fun isRuleReady(m: DeviceKeyMapping): Boolean =
            m.sourceKeyCode > 0 &&
                (m.actionType == ACTION_SHOW_SOFT_KEYBOARD || m.targetKeyCode > 0)
    }
}
