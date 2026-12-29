package com.batteryanalyzer.stylus

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真笔单一事实源回归测试。
 *
 * 覆盖曾导致「系统 conn=2 + HONOR Magic-Pencil 3 在线，UI 却报检测不到真笔」
 * 以及「A/C 伪造 conn=2 污染真笔判定」两类根因。
 */
class RealPenResolverTest {

    @Test
    fun `system conn 2 without forgery means real pen`() {
        assertTrue(RealPenResolver.hasRealPen(2, connForgedByUs = false, bleConnected = false))
    }

    @Test
    fun `system conn 1 without forgery means real pen`() {
        assertTrue(RealPenResolver.hasRealPen(1, connForgedByUs = false, bleConnected = false))
    }

    @Test
    fun `ble connected means real pen even if system conn is zero`() {
        assertTrue(RealPenResolver.hasRealPen(0, connForgedByUs = false, bleConnected = true))
    }

    @Test
    fun `forged conn 2 must not be mistaken for real pen`() {
        assertFalse(RealPenResolver.hasRealPen(2, connForgedByUs = true, bleConnected = false))
    }

    @Test
    fun `forged conn 2 with real ble still means real pen`() {
        assertTrue(RealPenResolver.hasRealPen(2, connForgedByUs = true, bleConnected = true))
    }

    @Test
    fun `no signal means no real pen`() {
        assertFalse(RealPenResolver.hasRealPen(0, connForgedByUs = false, bleConnected = false))
        assertFalse(RealPenResolver.hasRealPen(-1, connForgedByUs = false, bleConnected = false))
    }
}
