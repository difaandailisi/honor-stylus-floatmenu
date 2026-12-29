package com.batteryanalyzer.keymap

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 防抖必须按源键隔离：不同映射键连按不得相互吞掉。 */
class KeyDebounceTest {

    @Test
    fun differentSourceKeysAreIndependent() {
        val debounce = KeyDebounce(windowMs = 300L)
        assertFalse(debounce.shouldDebounce(745, 1000L))
        assertFalse(debounce.shouldDebounce(755, 1010L))
        assertFalse(debounce.shouldDebounce(760, 1020L))
    }

    @Test
    fun sameSourceKeyWithinWindowIsBlocked() {
        val debounce = KeyDebounce(windowMs = 300L)
        assertFalse(debounce.shouldDebounce(745, 1000L))
        assertTrue(debounce.shouldDebounce(745, 1200L))
        assertFalse(debounce.shouldDebounce(745, 1301L))
    }

    @Test
    fun resetClearsAllSourceKeys() {
        val debounce = KeyDebounce(windowMs = 300L)
        assertFalse(debounce.shouldDebounce(745, 1000L))
        assertTrue(debounce.shouldDebounce(745, 1100L))
        debounce.reset()
        assertFalse(debounce.shouldDebounce(745, 1101L))
    }
}
