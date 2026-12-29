package com.batteryanalyzer.stylus

import org.junit.Assert.assertEquals
import org.junit.Test

class StylusUsageStateTest {

    private fun tracker() = StylusUsageStateTracker(idleGraceMs = 45_000L)

    @Test
    fun `disconnected wins and clears active window`() {
        val t = tracker()
        assertEquals(
            StylusUsageState.DISCONNECTED,
            t.resolve(false, false, true, true, true, nowMs = 1_000L)
        )
        assertEquals(
            StylusUsageState.IDLE,
            t.resolve(true, false, true, true, false, nowMs = 100_000L)
        )
    }

    @Test
    fun `charging wins over menu visible and does not keep active window`() {
        val t = tracker()
        assertEquals(
            StylusUsageState.CHARGING,
            t.resolve(true, true, true, true, true, nowMs = 1_000L)
        )
        assertEquals(
            StylusUsageState.IDLE,
            t.resolve(true, false, true, true, false, nowMs = 2_000L)
        )
    }

    @Test
    fun `menu visible means in use and idle after menu disappears past grace`() {
        val t = tracker()
        assertEquals(
            StylusUsageState.IN_USE,
            t.resolve(true, false, true, true, true, nowMs = 10_000L)
        )
        // 菜单刚收起，仍在宽限期内
        assertEquals(
            StylusUsageState.IN_USE,
            t.resolve(true, false, true, true, false, nowMs = 30_000L)
        )
        // 超过 45s 宽限且无活动 → 待机
        assertEquals(
            StylusUsageState.IDLE,
            t.resolve(true, false, true, true, false, nowMs = 56_000L)
        )
    }

    @Test
    fun `activity refreshes in use window`() {
        val t = tracker()
        t.resolve(true, false, true, true, true, nowMs = 10_000L)
        t.onActivity(50_000L)
        assertEquals(
            StylusUsageState.IN_USE,
            t.resolve(true, false, true, true, false, nowMs = 80_000L)
        )
        assertEquals(
            StylusUsageState.IDLE,
            t.resolve(true, false, true, true, false, nowMs = 96_000L)
        )
    }

    @Test
    fun `non pen or missing menu signal keeps legacy in use semantics`() {
        val t = tracker()
        assertEquals(
            StylusUsageState.IN_USE,
            t.resolve(true, false, false, true, false, nowMs = 100_000L)
        )
        assertEquals(
            StylusUsageState.IN_USE,
            t.resolve(true, false, true, false, false, nowMs = 100_000L)
        )
    }
}
