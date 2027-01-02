package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputWindowPolicyTest {

    private fun entry(id: Int, pkg: String?, focused: Boolean, order: Int = id) =
        InputWindowPolicy.WindowEntry(id = id, pkg = pkg, focused = focused, order = order)

    @Test
    fun focusedWindowBeatsOlderWindowRegardlessOfOriginalOrder() {
        val entries = listOf(
            entry(0, "com.honor.magicclaw", focused = false),
            entry(1, "com.tencent.workbuddy.app", focused = true),
        )
        val ranked = InputWindowPolicy.rank(entries, activePkg = "com.tencent.workbuddy.app")
        assertEquals(listOf(1), ranked.map { it.id })
    }

    @Test
    fun focusedWindowSamePackageSubWindowIsAllowed() {
        val entries = listOf(
            entry(0, "com.limelight.qiin", focused = false),
            entry(1, "com.limelight.qiin", focused = true),
            entry(2, "com.limelight.qiin", focused = false),
        )
        val ranked = InputWindowPolicy.rank(entries, activePkg = "com.limelight.qiin")
        assertEquals(listOf(1, 0, 2), ranked.map { it.id })
    }

    @Test
    fun noCrossPackageFallbackEvenWhenFocusedWindowHasNoEditableNode() {
        val entries = listOf(
            entry(0, "com.honor.browser", focused = false),
            entry(1, "com.tencent.workbuddy.app", focused = true),
        )
        val scope = InputWindowPolicy.focusedScope(entries)
        assertEquals(setOf(1), scope)
        assertTrue(0 !in scope)
    }

    @Test
    fun focusedWindowWithNullPackageDoesNotLeakToOtherPackages() {
        val entries = listOf(
            entry(0, "com.honor.magicclaw", focused = false),
            entry(1, null, focused = true),
        )
        assertEquals(setOf(1), InputWindowPolicy.focusedScope(entries))
    }

    @Test
    fun withoutFocusedWindowActivePackageWins() {
        val entries = listOf(
            entry(0, "com.honor.browser", focused = false),
            entry(1, "com.hihonor.notepad", focused = false),
            entry(2, null, focused = false),
        )
        val ranked = InputWindowPolicy.rank(entries, activePkg = "com.hihonor.notepad")
        assertEquals(listOf(1, 0, 2), ranked.map { it.id })
    }

    @Test
    fun emptyInputProducesEmptyOutput() {
        assertTrue(InputWindowPolicy.rank(emptyList(), "com.hihonor.notepad").isEmpty())
        assertTrue(InputWindowPolicy.focusedScope(emptyList()).isEmpty())
    }

    @Test
    fun virtualDisplayFocusDoesNotLeakToOtherDisplays() {
        val entries = listOf(
            InputWindowPolicy.WindowEntry(0, "com.amaze.filemanager", false, 0, displayId = 222),
            InputWindowPolicy.WindowEntry(1, "tv.danmaku.bili", true, 1, displayId = 224),
            InputWindowPolicy.WindowEntry(2, "tv.danmaku.bili", false, 2, displayId = 220),
        )
        assertEquals(setOf(1), InputWindowPolicy.focusedScope(entries))
        assertEquals(listOf(1), InputWindowPolicy.rank(entries, "com.amaze.filemanager").map { it.id })
    }

    @Test
    fun sameDisplaySamePackageSubWindowIsAllowedAcrossVirtualDisplays() {
        val entries = listOf(
            InputWindowPolicy.WindowEntry(0, "com.limelight.qiin", false, 0, displayId = 0),
            InputWindowPolicy.WindowEntry(1, "com.limelight.qiin", true, 1, displayId = 224),
            InputWindowPolicy.WindowEntry(2, "com.limelight.qiin", false, 2, displayId = 224),
        )
        assertEquals(setOf(1, 2), InputWindowPolicy.focusedScope(entries))
    }

    @Test
    fun imeWindowOnOtherDisplayDoesNotCountAsVisible() {
        val imeWindows = listOf(
            InputWindowPolicy.FocusDisplayEntry(224),
            InputWindowPolicy.FocusDisplayEntry(222),
        )
        assertEquals(false, InputWindowPolicy.imeVisibleOnDisplay(imeWindows, focusDisplayId = 220))
        assertEquals(true, InputWindowPolicy.imeVisibleOnDisplay(imeWindows, focusDisplayId = 224))
        assertEquals(true, InputWindowPolicy.imeVisibleOnDisplay(imeWindows, focusDisplayId = -1))
    }
}
