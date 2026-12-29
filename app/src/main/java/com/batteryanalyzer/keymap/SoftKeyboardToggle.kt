package com.batteryanalyzer.keymap

/**
 * 745 → 软键盘「按一次打开、再按一次关闭」的状态判定（纯 JVM，可单测）。
 *
 * 为什么需要状态机而不是直接调 `toggleSoftInput`：
 * - `AccessibilityService` 不是 Activity，没有 ServedView/WindowToken，`toggleSoftInput` 在
 *   无障碍上下文里既可能是 no-op，也可能在 IME 已显示时反向关闭，造成「有时能、有时不能」；
 * - 软键盘窗口是异步出现/消失的，按键后 200~400ms 内回读 `windows` 仍可能看到旧状态，
 *   若不设收敛窗口，用户连按两次会连续发出两次 SHOW，第二次永远关不掉。
 *
 * 事实源优先级：
 * 1. `imeWindowVisible`（来自 `AccessibilityService.windows` 的 TYPE_INPUT_METHOD 窗口）；
 * 2. 窗口列表不可用时，回退到短时本地缓存（带 TTL，过期后倾向 SHOW）。
 */
enum class SoftKeyboardIntent { SHOW, HIDE, NO_OP }

class SoftKeyboardToggle(
    private val settleMs: Long = DEFAULT_SETTLE_MS,
    private val fallbackTtlMs: Long = DEFAULT_FALLBACK_TTL_MS,
) {
    private var lastIntent: SoftKeyboardIntent = SoftKeyboardIntent.NO_OP
    private var lastIntentAt = 0L
    private var fallbackShown = false
    private var fallbackAt = 0L

    /**
     * 根据真实 IME 窗口可见性决定本次 745 应该打开还是关闭软键盘。
     * @param imeWindowVisible null 表示当前无法获取窗口列表，走短时缓存兜底。
     */
    @Synchronized
    fun decide(imeWindowVisible: Boolean?, nowMs: Long): SoftKeyboardIntent {
        val pending = lastIntent
        if (pending != SoftKeyboardIntent.NO_OP && lastIntentAt > 0L &&
            nowMs - lastIntentAt in 0 until settleMs
        ) {
            // 上一次动作尚未在窗口树中生效：真实状态还没跟上意图时，忽略重复按键
            val settled = when (pending) {
                SoftKeyboardIntent.SHOW -> imeWindowVisible == true
                SoftKeyboardIntent.HIDE -> imeWindowVisible == false
                else -> true
            }
            if (!settled) return SoftKeyboardIntent.NO_OP
        }

        val effectiveVisible = imeWindowVisible ?: (
            fallbackAt > 0L && nowMs - fallbackAt in 0 until fallbackTtlMs && fallbackShown
        )
        val intent = if (effectiveVisible) SoftKeyboardIntent.HIDE else SoftKeyboardIntent.SHOW
        lastIntent = intent
        lastIntentAt = nowMs
        return intent
    }

    /** 动作执行后记录兜底状态，供窗口列表暂时不可用时参考 */
    @Synchronized
    fun commit(intent: SoftKeyboardIntent, nowMs: Long) {
        if (intent == SoftKeyboardIntent.NO_OP) return
        fallbackShown = intent == SoftKeyboardIntent.SHOW
        fallbackAt = nowMs
    }

    @Synchronized
    fun reset() {
        lastIntent = SoftKeyboardIntent.NO_OP
        lastIntentAt = 0L
        fallbackShown = false
        fallbackAt = 0L
    }

    companion object {
        const val DEFAULT_SETTLE_MS = 350L
        const val DEFAULT_FALLBACK_TTL_MS = 2_000L
    }
}
