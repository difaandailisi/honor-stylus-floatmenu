package com.batteryanalyzer.stylus

/**
 * 手写笔使用状态（区别于纯粹的「充电 / 未充电」二元判定）。
 *
 * 业务语义：
 * - 充电中优先：只要硬件或系统报告充电，直接判 CHARGING；
 * - 使用中：悬浮菜单被自动唤醒（笔从磁吸取下并进入活动态），或宽限期内仍有活动；
 * - 待机空闲：未充电、悬浮菜单已收起且超过宽限期无活动，即用户静止放置的状态；
 * - 未连接：BLE 断开；
 * - 未知/兼容：非手写笔设备或没有菜单信号源时，保持原有「使用中」语义，不误报空闲。
 */
enum class StylusUsageState(val label: String) {
    DISCONNECTED("未连接"),
    CHARGING("充电中"),
    IN_USE("使用中"),
    IDLE("待机中"),
    UNKNOWN("未知");
}

/**
 * 纯 JVM 使用状态机，可在单元测试中完整覆盖。
 *
 * [idleGraceMs] 与荣耀悬浮菜单 45 秒空闲超时对齐：菜单收起后仍保留一个宽限窗口，
 * 避免系统收球瞬间把正在使用的笔误判为待机；窗口内无新活动才转 [StylusUsageState.IDLE]。
 */
class StylusUsageStateTracker(
    private val idleGraceMs: Long = IDLE_GRACE_MS
) {
    /** 可空而非 0 哨兵：0 会被误当作「刚刚活跃」，导致充电结束后无法进入待机 */
    private var lastActiveAt: Long? = null

    /** 外部观测到笔身活动（如 evdev 按键）时调用，可立即延长使用中窗口 */
    @Synchronized
    fun onActivity(nowMs: Long = System.currentTimeMillis()) {
        lastActiveAt = nowMs
    }

    @Synchronized
    fun reset() {
        lastActiveAt = null
    }

    @Synchronized
    fun resolve(
        connected: Boolean,
        isCharging: Boolean,
        isHandwritingPen: Boolean,
        hasMenuSignal: Boolean,
        menuVisible: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): StylusUsageState = when {
        !connected -> {
            reset()
            StylusUsageState.DISCONNECTED
        }
        isCharging -> {
            // 充电态不累计活跃时间：取下后若菜单未唤醒，应直接进入待机而非继续使用
            reset()
            StylusUsageState.CHARGING
        }
        !isHandwritingPen || !hasMenuSignal -> StylusUsageState.IN_USE
        menuVisible -> {
            lastActiveAt = nowMs
            StylusUsageState.IN_USE
        }
        else -> {
            val last = lastActiveAt
            if (last != null && nowMs - last < idleGraceMs) StylusUsageState.IN_USE
            else StylusUsageState.IDLE
        }
    }

    companion object {
        const val IDLE_GRACE_MS = 45_000L
    }
}
