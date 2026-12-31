package com.batteryanalyzer.util

import kotlin.math.roundToInt

/**
 * 悬浮窗拖动几何与边界约束（纯 JVM，无 Android 依赖）。
 *
 * 关键不变量：
 * 1. 边界必须由调用方每次现取当前 WindowMetrics 传入，禁止在服务 onCreate 缓存
 *    （横竖屏、分屏、桌面主页与全屏应用切换时缓存值会失效，形成看不见的假边界）。
 * 2. 只保证窗口完整落在屏幕内，不减 status_bar_height / navigation_bar_height
 *    等静态资源估算值；那些「安全区」在 Launcher 手势区与全屏应用下会变成拖动障碍。
 * 3. 拖动采用增量累加法，geometry 始终保存「已 clamp 的真实停点」，
 *    避免旧版 initialWindowX + dx 在撞到边界后基准错位、反向拖动跳变或卡死。
 */
data class DisplayBounds(val width: Int, val height: Int) {
    init {
        require(width >= 0 && height >= 0) { "DisplayBounds must be non-negative" }
    }
}

class FloatingWindowGeometry {
    var x: Int = 0
        private set
    var y: Int = 0
        private set

    /** 设定绝对位置并约束在当前屏幕内 */
    fun setPosition(
        x: Int,
        y: Int,
        bounds: DisplayBounds,
        windowWidth: Int,
        windowHeight: Int
    ) {
        this.x = clamp(x, bounds.width - windowWidth.coerceAtLeast(0))
        this.y = clamp(y, bounds.height - windowHeight.coerceAtLeast(0))
    }

    /** 从真实停点按增量移动；越过边界后反向增量仍从停点继续，不产生跳变 */
    fun moveBy(
        dx: Int,
        dy: Int,
        bounds: DisplayBounds,
        windowWidth: Int,
        windowHeight: Int
    ) {
        setPosition(x + dx, y + dy, bounds, windowWidth, windowHeight)
    }

    /** 仅按当前边界重新约束停点；返回位置是否发生变化 */
    fun clampToBounds(
        bounds: DisplayBounds,
        windowWidth: Int,
        windowHeight: Int
    ): Boolean {
        val nx = clamp(x, bounds.width - windowWidth.coerceAtLeast(0))
        val ny = clamp(y, bounds.height - windowHeight.coerceAtLeast(0))
        val changed = nx != x || ny != y
        x = nx
        y = ny
        return changed
    }

    /**
     * 屏幕尺寸或方向变化后，按在旧屏幕中的相对位置映射到新屏幕并约束在屏内。
     * 返回是否需要重新 updateViewLayout。
     */
    fun rescaleOnBoundsChanged(
        oldBounds: DisplayBounds,
        newBounds: DisplayBounds,
        windowWidth: Int,
        windowHeight: Int
    ): Boolean {
        if (oldBounds == newBounds) return clampToBounds(newBounds, windowWidth, windowHeight)
        val maxOldX = (oldBounds.width - windowWidth.coerceAtLeast(0)).coerceAtLeast(0)
        val maxNewX = (newBounds.width - windowWidth.coerceAtLeast(0)).coerceAtLeast(0)
        val maxOldY = (oldBounds.height - windowHeight.coerceAtLeast(0)).coerceAtLeast(0)
        val maxNewY = (newBounds.height - windowHeight.coerceAtLeast(0)).coerceAtLeast(0)
        val nx = if (maxOldX > 0) (x.toFloat() / maxOldX * maxNewX).roundToInt() else 0
        val ny = if (maxOldY > 0) (y.toFloat() / maxOldY * maxNewY).roundToInt() else 0
        val changed = nx != x || ny != y
        setPosition(nx, ny, newBounds, windowWidth, windowHeight)
        return changed
    }

    private fun clamp(value: Int, max: Int): Int = value.coerceIn(0, max.coerceAtLeast(0))
}
