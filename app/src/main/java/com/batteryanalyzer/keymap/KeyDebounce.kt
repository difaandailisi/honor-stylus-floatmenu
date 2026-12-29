package com.batteryanalyzer.keymap

/**
 * 按源键维度去重的防抖器（纯 JVM，可单测）。
 *
 * 设计约束：防抖必须按「源键值」隔离，不能用全局时间戳。
 * 全局 300ms 会把连续按下的不同映射键（或软键盘动作）误吞，
 * 造成「第一个键生效、后面几个键全无反应」的假故障。
 */
class KeyDebounce(private val windowMs: Long = DEFAULT_WINDOW_MS) {

    private val lastTriggerBySource = HashMap<Int, Long>()

    @Synchronized
    fun shouldDebounce(sourceKey: Int, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (windowMs <= 0L) return false
        val last = lastTriggerBySource[sourceKey]
        if (last != null && nowMillis - last < windowMs) return true
        lastTriggerBySource[sourceKey] = nowMillis
        return false
    }

    @Synchronized
    fun reset() {
        lastTriggerBySource.clear()
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 300L
    }
}
