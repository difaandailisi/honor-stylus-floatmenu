package com.batteryanalyzer.keymap

import org.junit.Assert.assertEquals
import org.junit.Test

class SoftKeyboardToggleTest {

    @Test
    fun `按一次打开再按一次关闭`() {
        val toggle = SoftKeyboardToggle()
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_000L))
        toggle.commit(SoftKeyboardIntent.SHOW, 1_000L)

        // 300ms 后窗口树已反映 IME 可见 → 第二次按应关闭
        assertEquals(SoftKeyboardIntent.HIDE, toggle.decide(true, 1_400L))
        toggle.commit(SoftKeyboardIntent.HIDE, 1_400L)

        // 再过 400ms 窗口已消失 → 第三次按应再次打开
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_800L))
    }

    @Test
    fun `窗口异步未生效时连按不重复发SHOW`() {
        val toggle = SoftKeyboardToggle()
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_000L))
        // IME 窗口还没渲染出来，立刻又按一次：必须收敛，否则永远关不掉
        assertEquals(SoftKeyboardIntent.NO_OP, toggle.decide(false, 1_100L))
        assertEquals(SoftKeyboardIntent.NO_OP, toggle.decide(false, 1_300L))
        // 超过 settle 窗口后，真实状态仍不可见 → 允许再次尝试
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_400L))
    }

    @Test
    fun `隐藏动作未生效时连按不重复发HIDE`() {
        val toggle = SoftKeyboardToggle()
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_000L))
        assertEquals(SoftKeyboardIntent.HIDE, toggle.decide(true, 1_500L))
        assertEquals(SoftKeyboardIntent.NO_OP, toggle.decide(true, 1_600L))
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 2_000L))
    }

    @Test
    fun `窗口列表不可用时用短时缓存兜底且过期后倾向打开`() {
        val toggle = SoftKeyboardToggle()
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_000L))
        toggle.commit(SoftKeyboardIntent.SHOW, 1_000L)
        assertEquals(SoftKeyboardIntent.HIDE, toggle.decide(null, 1_500L))
        toggle.commit(SoftKeyboardIntent.HIDE, 1_500L)
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(null, 2_000L))
        // 缓存 TTL 过期后再次失去窗口列表 → 倾向打开
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(null, 10_000L))
    }

    @Test
    fun `reset清空收敛窗口与缓存`() {
        val toggle = SoftKeyboardToggle()
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_000L))
        toggle.reset()
        assertEquals(SoftKeyboardIntent.SHOW, toggle.decide(false, 1_050L))
    }
}
