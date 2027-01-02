package com.batteryanalyzer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftKeyboardRuleMigrationTest {

    @Test
    fun `未迁移且无745规则时执行迁移`() {
        assertTrue(SoftKeyboardRuleMigration.shouldMigrate(false, listOf(755, 760)))
        assertTrue(SoftKeyboardRuleMigration.shouldMigrate(false, emptyList()))
    }

    @Test
    fun `已存在745规则时不覆盖用户配置`() {
        assertFalse(SoftKeyboardRuleMigration.shouldMigrate(false, listOf(745)))
        assertFalse(SoftKeyboardRuleMigration.shouldMigrate(false, listOf(755, 745, 760)))
    }

    @Test
    fun `迁移标记存在时永不重复迁移`() {
        assertFalse(SoftKeyboardRuleMigration.shouldMigrate(true, emptyList()))
        assertFalse(SoftKeyboardRuleMigration.shouldMigrate(true, listOf(755)))
    }

    @Test
    fun `优先选择含键盘字样的输入设备`() {
        val id = SoftKeyboardRuleMigration.pickHostDevice(
            listOf(
                SoftKeyboardRuleMigration.HostDevice(1, "HONOR Magic-Pencil 3 Mouse"),
                SoftKeyboardRuleMigration.HostDevice(4, "HONOR Smart Touch Keyboard"),
            )
        )
        assertEquals(4L, id)
    }

    @Test
    fun `无显式键盘设备时回退到最后一个输入设备`() {
        val id = SoftKeyboardRuleMigration.pickHostDevice(
            listOf(
                SoftKeyboardRuleMigration.HostDevice(1, "HONOR Magic-Pencil 3 Mouse"),
                SoftKeyboardRuleMigration.HostDevice(7, "2.4G Receiver"),
            )
        )
        assertEquals(7L, id)
    }

    @Test
    fun `无输入设备时返回null不插规则`() {
        assertNull(SoftKeyboardRuleMigration.pickHostDevice(emptyList()))
    }
}
