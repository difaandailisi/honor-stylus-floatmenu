package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 悬浮窗拖动几何回归测试：
 * 复现「在桌面主页/全屏应用下撞到假边界后无法移动」的根因场景。
 */
class FloatingWindowGeometryTest {

    private val landscape = DisplayBounds(3200, 2136)
    private val portrait = DisplayBounds(2136, 3200)

    @Test
    fun `initial position is clamped to current display bounds`() {
        val g = FloatingWindowGeometry()
        g.setPosition(2126, 695, landscape, 304, 193)
        assertEquals(2126, g.x)
        assertEquals(695, g.y)

        // 初始位置超出真实屏幕宽高时必须被拉回
        g.setPosition(3100, 2100, landscape, 304, 193)
        assertEquals(2896, g.x)
        assertEquals(1943, g.y)
    }

    @Test
    fun `drag beyond right edge then reverse does not jump or stick`() {
        val g = FloatingWindowGeometry()
        g.setPosition(2800, 600, landscape, 304, 193)

        // 向右拖出屏幕 500px，应停在 maxX=2896
        g.moveBy(500, 0, landscape, 304, 193)
        assertEquals(2896, g.x)
        assertEquals(600, g.y)

        // 旧版 initialWindowX + dx 在这里会算成 2800-100=2700 而反向「跳回」，
        // 增量累加应停在 2896-100=2796
        g.moveBy(-100, 0, landscape, 304, 193)
        assertEquals(2796, g.x)
    }

    @Test
    fun `drag to top and bottom edges uses full screen without fake status or nav bar inset`() {
        val g = FloatingWindowGeometry()
        g.setPosition(0, 1000, landscape, 304, 193)

        g.moveBy(0, -5000, landscape, 304, 193)
        assertEquals(0, g.y) // 允许贴到屏幕顶，不再被静态 statusBarHeightPx 挡住

        g.moveBy(0, 5000, landscape, 304, 193)
        assertEquals(1943, g.y) // 2136 - 193，不再被估算导航栏高度压缩
    }

    @Test
    fun `rotation to portrait re-clamps position using fresh bounds`() {
        val g = FloatingWindowGeometry()
        g.setPosition(2800, 600, landscape, 304, 193)

        // 旋屏后屏幕宽 2136，旧缓存 maxX=2896 会让窗口飞出屏幕
        g.setPosition(g.x, g.y, portrait, 304, 193)
        assertEquals(1832, g.x)
        assertEquals(600, g.y)
    }

    @Test
    fun `window larger than screen is clamped to origin`() {
        val g = FloatingWindowGeometry()
        g.setPosition(-20, -20, DisplayBounds(200, 100), 400, 300)
        assertEquals(0, g.x)
        assertEquals(0, g.y)
    }

    @Test
    fun `zero-sized incremental drags accumulate without drift`() {
        val g = FloatingWindowGeometry()
        g.setPosition(100, 200, landscape, 304, 193)
        repeat(10) {
            g.moveBy(3, -2, landscape, 304, 193)
        }
        assertEquals(130, g.x)
        assertEquals(180, g.y)
    }

    @Test
    fun `rotation rescales relative position into new portrait bounds`() {
        val g = FloatingWindowGeometry()
        g.setPosition(2126, 983, landscape, 304, 193)

        assertTrue(g.rescaleOnBoundsChanged(landscape, portrait, 304, 193))
        // 相对位置 2126/2896 映射到 1832，983/1943 映射到 3007
        assertEquals(1345, g.x)
        assertEquals(1521, g.y)
        assertTrue(g.x in 0..1832)
        assertTrue(g.y in 0..3007)
    }

    @Test
    fun `same bounds never report a spurious layout change`() {
        val g = FloatingWindowGeometry()
        g.setPosition(800, 500, landscape, 304, 193)
        assertFalse(g.rescaleOnBoundsChanged(landscape, landscape, 304, 193))
        assertFalse(g.clampToBounds(landscape, 304, 193))
        assertEquals(800, g.x)
        assertEquals(500, g.y)
    }

    @Test
    fun `bounds change with window larger than screen stays at origin`() {
        val g = FloatingWindowGeometry()
        g.setPosition(900, 400, landscape, 4000, 3000)
        assertEquals(0, g.x)
        assertEquals(0, g.y)
        assertFalse(g.clampToBounds(portrait, 4000, 3000))
        assertFalse(g.rescaleOnBoundsChanged(landscape, portrait, 4000, 3000))
        assertEquals(0, g.x)
        assertEquals(0, g.y)
    }
}
