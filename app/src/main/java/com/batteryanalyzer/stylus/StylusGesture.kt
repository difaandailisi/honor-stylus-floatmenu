package com.batteryanalyzer.stylus

/**
 * 真笔「键值开关悬浮菜单」的触发手势。
 *
 * 事实来源（HONOR CGA-W00 / MagicOS 真机 `getevent -il` + `.kl` + 12,936 行按键日志）：
 * - 笔身按键在 evdev 层只有唯一键码 **evdev 240**（`getevent -l` 显示为 `KEY_UNKNOWN`），
 *   经 `Vendor_09c6_Product_0506.kl` 的 `key 240 STYLUS_DOUBLE_CLICK` 映射为 Android **755**；
 * - 755 是系统识别双击后发出的瞬时键（按下即抬起），**不存在持续按住的长按信号**，
 *   因此只提供「双击」与「单击」两种可由时间序列可靠区分的手势；
 * - 荣耀官方另提供双击广播 `com.hihonor.stylus.action.STYLUS_DOUBLE_CLICK`
 *   （Activity 获焦时注册，MagicOS 7.0+），仅覆盖双击，无法替代后台常驻手势监听。
 */
enum class StylusTriggerGesture(
    val id: Int,
    val title: String,
    val subtitle: String
) {
    DOUBLE(0, "双击笔身", "两次 755 短按 · 推荐"),
    SINGLE(1, "单击笔身", "单次 755 短按 · 自动避开双击");

    companion object {
        val DEFAULT = DOUBLE

        /** 旧版本曾持久化 id=2（长按），回退到默认双击，避免历史配置选中不存在手势 */
        fun fromId(id: Int): StylusTriggerGesture = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * 纯 JVM 手势识别状态机：把笔身唯一键码 evdev 240（Android 755）的 DOWN/UP 序列
 * 翻译成用户选定的单击 / 双击。
 *
 * 关键防误触设计：
 * 1. 一次短按抬起后进入 [SINGLE_CONFIRM_DELAY_MS] 确认窗口；窗口内出现第二次 240 DOWN
 *    即判定双击，并撤销待确认的单击，避免「双击被误判为两次单击」；
 * 2. 双击的第二次 DOWN 立即消费，其配对 UP 不再进入状态机；
 * 3. 按住超过 [MAX_SINGLE_HOLD_MS] 的异常长按下不视为单击；
 * 4. 每种手势各自做 [TRIGGER_DEBOUNCE_MS] 防抖，避免系统重复上报造成悬浮菜单反复开关。
 */
class StylusGestureDetector(
    private var gesture: StylusTriggerGesture = StylusTriggerGesture.DEFAULT
) {
    private var pressedAt: Long? = null
    private var pendingSingleAt: Long? = null
    private val lastTriggerByGesture = HashMap<StylusTriggerGesture, Long>()

    @Synchronized
    fun setGesture(newGesture: StylusTriggerGesture) {
        gesture = newGesture
        reset()
    }

    @Synchronized
    fun currentGesture(): StylusTriggerGesture = gesture

    @Synchronized
    fun reset() {
        pressedAt = null
        pendingSingleAt = null
    }

    /**
     * 处理一行 evdev 按键事件。
     * @return 命中的手势（仅当与当前选中手势一致时），否则 null。
     */
    @Synchronized
    fun onKey(evdevCode: Int, isDown: Boolean, nowMs: Long): StylusTriggerGesture? {
        if (evdevCode != EVDEV_STYLUS_DOUBLE_CLICK) return null

        if (isDown) {
            // 双击的第二次按下：距上一次短按抬起 < DOUBLE_GAP_MS
            val pending = pendingSingleAt
            if (pending != null && nowMs - pending < DOUBLE_GAP_MS) {
                pendingSingleAt = null
                pressedAt = null       // 第二次按下已被双击消费，其 UP 不再处理
                if (gesture == StylusTriggerGesture.DOUBLE &&
                    canTrigger(StylusTriggerGesture.DOUBLE, nowMs)
                ) {
                    markTriggered(StylusTriggerGesture.DOUBLE, nowMs)
                    return StylusTriggerGesture.DOUBLE
                }
                return null
            }
            pressedAt = nowMs
            pendingSingleAt = null
            return null
        }

        val start = pressedAt ?: return null
        pressedAt = null
        val held = nowMs - start
        if (held in 0 until MAX_SINGLE_HOLD_MS) {
            pendingSingleAt = nowMs
        }
        return null
    }

    /** 周期检查单击确认窗口，需在监听线程按 ~100ms 调用 */
    @Synchronized
    fun onTick(nowMs: Long): StylusTriggerGesture? {
        if (gesture == StylusTriggerGesture.SINGLE) {
            val pending = pendingSingleAt
            if (pending != null && nowMs - pending >= SINGLE_CONFIRM_DELAY_MS &&
                canTrigger(StylusTriggerGesture.SINGLE, nowMs)
            ) {
                pendingSingleAt = null
                markTriggered(StylusTriggerGesture.SINGLE, nowMs)
                return StylusTriggerGesture.SINGLE
            }
        }
        return null
    }

    private fun canTrigger(kind: StylusTriggerGesture, nowMs: Long): Boolean {
        val last = lastTriggerByGesture[kind] ?: return true
        return nowMs - last >= TRIGGER_DEBOUNCE_MS
    }

    private fun markTriggered(kind: StylusTriggerGesture, nowMs: Long) {
        lastTriggerByGesture[kind] = nowMs
    }

    companion object {
        /** 笔身唯一物理键码：getevent -l 为 KEY_UNKNOWN(240)，.kl 映射为 STYLUS_DOUBLE_CLICK(755) */
        const val EVDEV_STYLUS_DOUBLE_CLICK = 240
        /** 真机日志中两次笔身按键间隔约 463ms，留足 500ms 捕获双击 */
        const val DOUBLE_GAP_MS = 500L
        /** 必须大于 DOUBLE_GAP_MS，否则双击尚未到达就被误判为单击 */
        const val SINGLE_CONFIRM_DELAY_MS = 550L
        /** 超过此按住时长视为异常长按，不触发单击 */
        const val MAX_SINGLE_HOLD_MS = 700L
        const val TRIGGER_DEBOUNCE_MS = 800L
    }
}
