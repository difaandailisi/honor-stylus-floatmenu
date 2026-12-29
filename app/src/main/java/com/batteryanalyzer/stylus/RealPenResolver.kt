package com.batteryanalyzer.stylus

/**
 * 「真笔在连」的单一事实源。
 *
 * 历史 BUG：UI 只认 App 自己的 BLE 连接（`env.bleConnected`），引擎却认
 * `bleConnected || hasRealPen`，而 `hasRealPen` 又直接读
 * `honor_bt_pencil_connection_state` —— 该键会被 A 模式 / C 模式伪造，
 * 于是同一时刻界面与引擎各执一词：系统已用 conn=2 + HONOR Magic-Pencil 3
 * 证明真笔在线，界面却禁用 B 模式并报「未检测到已连接的手写笔」。
 *
 * 统一规则（按优先级）：
 * 1. App BLE 已连 → 真笔在连（蓝牙栈信号，无法被 Settings 伪造）。
 * 2. 系统 `connection_state >= 1`，且**当前 conn 不是我们伪造的** → 真笔在连。
 * 3. 若我们正在伪造 conn（A 模式 / C 模式开闸瞬间），conn 不得作为真笔证据。
 *
 * 纯函数、无 Android 依赖，便于单元测试。
 */
object RealPenResolver {

    fun hasRealPen(
        connectionState: Int,
        connForgedByUs: Boolean,
        bleConnected: Boolean
    ): Boolean {
        if (bleConnected) return true
        if (connForgedByUs) return false
        return connectionState >= 1
    }
}
