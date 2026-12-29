package com.batteryanalyzer.stylus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 键源回归守卫：本机笔身只有 evdev 240（Android 755），331 不允许再作为手势触发源；
 * 755 为瞬时键，不提供长按手势。
 */
class StylusGestureDetectorTest {

    private val pen = StylusGestureDetector.EVDEV_STYLUS_DOUBLE_CLICK

    @Test
    fun doubleClick_usesTwoEvdev240PressesAndDebounces() {
        val d = StylusGestureDetector(StylusTriggerGesture.DOUBLE)
        assertNull(d.onKey(pen, true, 1_000L))
        assertNull(d.onKey(pen, false, 1_060L))
        assertEquals(StylusTriggerGesture.DOUBLE, d.onKey(pen, true, 1_463L))
        // 第二次按下的抬起已被消费，不重复处理
        assertNull(d.onKey(pen, false, 1_500L))

        // 800ms 防抖：437ms 后再次形成双击，但距上次触发仅 437ms < 800ms
        assertNull(d.onKey(pen, true, 1_700L))
        assertNull(d.onKey(pen, false, 1_750L))
        assertNull(d.onKey(pen, true, 1_900L))
        assertNull(d.onKey(pen, false, 1_950L))

        // 331 一律忽略（防止回到错误键源）
        assertNull(d.onKey(331, true, 2_200L))
        assertNull(d.onKey(331, false, 2_300L))

        // 防抖窗口过后恢复正常双击触发
        assertNull(d.onKey(pen, true, 2_700L))
        assertNull(d.onKey(pen, false, 2_750L))
        assertEquals(StylusTriggerGesture.DOUBLE, d.onKey(pen, true, 3_100L))
    }

    @Test
    fun singleClick_confirmsAfterDoubleWindowAndSuppressesDoubleBurst() {
        val d = StylusGestureDetector(StylusTriggerGesture.SINGLE)
        assertNull(d.onKey(pen, true, 1_000L))
        assertNull(d.onKey(pen, false, 1_060L))
        // 双击窗口内尚未触发
        assertNull(d.onTick(1_200L))
        // 463ms 后的第二次按下 → 判定双击，撤销待确认单击
        assertNull(d.onKey(pen, true, 1_463L))
        assertNull(d.onKey(pen, false, 1_500L))
        assertNull(d.onTick(2_500L))

        // 真正的单击：550ms 内无第二次按下
        assertNull(d.onKey(pen, true, 3_000L))
        assertNull(d.onKey(pen, false, 3_080L))
        assertNull(d.onTick(3_080L + StylusGestureDetector.SINGLE_CONFIRM_DELAY_MS - 1))
        assertEquals(
            StylusTriggerGesture.SINGLE,
            d.onTick(3_080L + StylusGestureDetector.SINGLE_CONFIRM_DELAY_MS)
        )
        // 不重复触发
        assertNull(d.onTick(4_500L))
    }

    @Test
    fun abnormalLongHoldNeverFiresSingleClick() {
        val d = StylusGestureDetector(StylusTriggerGesture.SINGLE)
        assertNull(d.onKey(pen, true, 1_000L))
        // 异常超长按住：不视为单击
        assertNull(d.onKey(pen, false, 1_000L + StylusGestureDetector.MAX_SINGLE_HOLD_MS + 10))
        assertNull(d.onTick(3_000L))
    }

    @Test
    fun gestureMappingAndSwitchingResetsTransientState() {
        assertEquals(StylusTriggerGesture.DOUBLE, StylusTriggerGesture.fromId(0))
        assertEquals(StylusTriggerGesture.SINGLE, StylusTriggerGesture.fromId(1))
        // 旧版本持久化过 id=2（长按），必须安全回退到默认双击
        assertEquals(StylusTriggerGesture.DOUBLE, StylusTriggerGesture.fromId(2))
        assertEquals(StylusTriggerGesture.DOUBLE, StylusTriggerGesture.fromId(99))
        assertEquals(240, StylusGestureDetector.EVDEV_STYLUS_DOUBLE_CLICK)
        assertEquals(2, StylusTriggerGesture.entries.size)

        val d = StylusGestureDetector()
        assertNull(d.onKey(pen, true, 1_000L))
        d.setGesture(StylusTriggerGesture.SINGLE)
        assertNull(d.onTick(2_000L)) // 旧按下态已清空，不会误发单击
    }
}
