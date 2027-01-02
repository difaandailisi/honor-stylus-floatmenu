package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditableNodePolicyTest {
    private val screen = NodeBounds(0, 0, 2880, 2400)

    @Test
    fun focusedButOccludedNodeIsRejected() {
        // YOYO 全屏实测复现：焦点节点中心在输入法遮挡区 (1908, 2010)，
        // 同窗口可点输入框中心 (2343, 1678) 才是真正可见目标。
        val focusedOccluded = EditableCandidate(
            order = 0, focused = true, clickable = true, usable = true,
            bounds = NodeBounds(1700, 1950, 2116, 2070), label = "focused-hidden",
        )
        val visibleClickable = EditableCandidate(
            order = 7, focused = false, clickable = true, usable = true,
            bounds = NodeBounds(2100, 1650, 2586, 1706), label = "fw_va_fullscreen_txt_input",
        )
        val picked = EditableNodePolicy.pick(
            listOf(focusedOccluded, visibleClickable),
            windowBounds = screen,
            screenBounds = screen,
            occludedBounds = listOf(NodeBounds(0, 1800, 2880, 2400)),
        )
        assertEquals("fw_va_fullscreen_txt_input", picked?.label)
        assertEquals("同窗首个", picked?.let { EditableNodePolicy.sourceOf(it) })
    }

    @Test
    fun clickableFocusedBeatsClickableOnlyWhenBothVisible() {
        val focused = EditableCandidate(2, true, true, true, NodeBounds(100, 100, 400, 160), "A")
        val other = EditableCandidate(0, false, true, true, NodeBounds(500, 100, 800, 160), "B")
        assertEquals("A", EditableNodePolicy.pick(listOf(other, focused), screen, screen)?.label)
    }

    @Test
    fun clickableBeatsFocusedNonClickable() {
        val focused = EditableCandidate(0, true, false, true, NodeBounds(100, 100, 400, 160), "hint")
        val clickable = EditableCandidate(5, false, true, true, NodeBounds(500, 100, 800, 160), "input")
        assertEquals("input", EditableNodePolicy.pick(listOf(focused, clickable), screen, screen)?.label)
    }

    @Test
    fun outOfWindowOrScreenCenterIsRejected() {
        val outside = EditableCandidate(0, true, true, true, NodeBounds(100, 2300, 400, 2360), "offscreen")
        assertNull(EditableNodePolicy.pick(listOf(outside), NodeBounds(0, 0, 2880, 1800), screen))
    }

    @Test
    fun unusableNodeIsNeverPicked() {
        val unusable = EditableCandidate(0, true, true, false, NodeBounds(100, 100, 400, 160), "invisible")
        assertNull(EditableNodePolicy.pick(listOf(unusable), screen, screen))
    }
}
