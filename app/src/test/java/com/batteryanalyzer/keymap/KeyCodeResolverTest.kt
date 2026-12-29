package com.batteryanalyzer.keymap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 键码命名空间隔离的回归测试。
 *
 * 防止以下历史 BUG 复发：
 * 1. 把 getevent 的 Linux evdev 码当成 Android KeyEvent 码存入映射规则
 * 2. 用 scanCode == code 兜底导致跨命名空间数值巧合误命中
 * 3. 荣耀 OEM 键名（HONOR_SEARCH / NOTEPAD / APP1 / APP2 / VOICE_INPUT）被 .kl 解析跳过
 * 4. 忽略 EV_MSC MSC_SCAN，导致 Consumer Control 上多个 HID usage 无法区分
 */
class KeyCodeResolverTest {

    /** 模拟荣耀设备 framework 的 KeyEvent 常量表（含 OEM 745–763） */
    private val honorAndroidKeyCodes = mapOf(
        "KEYCODE_VOICE_INPUT" to 745,
        "KEYCODE_MIC_MUTE" to 758,
        "KEYCODE_CAMERA_FRONT" to 759,
        "KEYCODE_HONOR_SEARCH" to 760,
        "KEYCODE_NOTEPAD" to 761,
        "KEYCODE_APP1" to 762,
        "KEYCODE_APP2" to 763,
        "KEYCODE_META_LEFT" to 117,
        "KEYCODE_F1" to 131,
        "KEYCODE_VOLUME_UP" to 24,
        "KEYCODE_CAPS_LOCK" to 115,
    )
    private val resolveAndroidName: (String) -> Int? = { honorAndroidKeyCodes[it] }

    @Test
    fun parseKeyLayout_resolvesHonorOemKeyNames() {
        val kl = """
            key 230 VOICE_INPUT
            key 176 MIC_MUTE
            key 579 CAMERA_FRONT
            key 608 HONOR_SEARCH
            key 609 NOTEPAD
            key 610 APP1
            key 611 APP2
            key 125 META_LEFT
            key 999 KEY_UNRECOGNIZED_BY_ANDROID
        """.trimIndent()

        val map = KeyCodeResolver.parseKeyLayout(kl, resolveAndroidName)
        assertEquals(760, map[608])
        assertEquals(761, map[609])
        assertEquals(762, map[610])
        assertEquals(763, map[611])
        assertEquals(745, map[230])
        assertEquals(758, map[176])
        assertEquals(759, map[579])
        assertEquals(117, map[125])
        assertFalse(map.containsKey(999))
    }

    @Test
    fun geteventLineParser_pairsMscScanAndEvdevCode() {
        val parser = KeyCodeResolver.GeteventLineParser()
        assertNull(parser.parse("[ 12485.123] /dev/input/event13: 0004 0004 000c02c7"))
        val raw = parser.parse("[ 12485.123] /dev/input/event13: 0001 0260 00000001")
        assertTrue(raw!!.isDown)
        assertEquals(0x0260, raw.evdevCode)
        assertEquals(0x000c02c7, raw.hidUsage)

        // 同设备另一个 HID usage（用于区分 760/762 等），usage 必须更新
        parser.parse("[ 12485.200] /dev/input/event13: 0004 0004 000c02c9")
        val raw2 = parser.parse("[ 12485.200] /dev/input/event13: 0001 0262 00000001")
        assertEquals(0x0262, raw2!!.evdevCode)
        assertEquals(0x000c02c9, raw2.hidUsage)

        // 不同设备的 MSC_SCAN 不能串台
        parser.parse("[ 12485.300] /dev/input/event12: 0004 0004 000700e3")
        val raw3 = parser.parse("[ 12485.300] /dev/input/event13: 0001 0234 00000001")
        assertEquals(0x0234, raw3!!.evdevCode)
        assertEquals(0x000c02c9, raw3.hidUsage)
    }

    @Test
    fun geteventLineParser_filtersUpAndRepeatAndNonKeyEvents() {
        val parser = KeyCodeResolver.GeteventLineParser()
        val up = parser.parse("/dev/input/event13: 0001 0260 00000000") // UP
        assertFalse(up!!.isDown)
        val repeat = parser.parse("/dev/input/event13: 0001 0260 00000002") // REPEAT
        assertFalse(repeat!!.isDown)
        assertNull(parser.parse("/dev/input/event13: 0003 0000 00000001")) // EV_ABS (touch)
    }

    @Test
    fun toAndroidRef_convertsOnlyExplicitMapping() {
        val kl = KeyCodeResolver.parseKeyLayout("key 608 HONOR_SEARCH", resolveAndroidName)
        val raw = RawKeyEvent("/dev/input/event13", 608, 0x000c02c7, true)
        assertEquals(KeyRef.android(760), KeyCodeResolver.toAndroidRef(raw, kl))
        // 没有 .kl 映射的 Linux 码绝不伪装成 Android 码
        assertNull(KeyCodeResolver.toAndroidRef(RawKeyEvent("/dev/input/event13", 767, 0x000c02c9, true), kl))
    }

    @Test
    fun matchesSource_preventsCrossNamespaceCollision() {
        // 关键回归：Android KEYCODE_HONOR_SEARCH=760 与 Linux scanCode=760 不是同一个键
        val kl = KeyCodeResolver.parseKeyLayout("key 608 HONOR_SEARCH", resolveAndroidName)
        val androidRule = KeyRef.android(760)

        assertTrue(KeyCodeResolver.matchesSource(androidRule, 760, 608, kl))
        assertFalse(KeyCodeResolver.matchesSource(androidRule, 131, 760, kl))
        assertFalse(KeyCodeResolver.matchesSource(androidRule, 131, 767, kl))

        // 遗留 Linux 码规则（608）经 .kl 转换后仍能命中 Android 760
        val legacyLinuxRule = KeyRef.evdev(608)
        assertTrue(KeyCodeResolver.matchesSource(legacyLinuxRule, 760, 608, kl))
        assertFalse(KeyCodeResolver.matchesSource(legacyLinuxRule, 761, 609, kl))

        // HID usage 无法在无障碍层直接匹配
        assertFalse(KeyCodeResolver.matchesSource(KeyRef.hidUsage(0x000c02c7), 760, 608, kl))
    }

    @Test
    fun coerceStoredSource_classifiesLegacyLinuxCode() {
        val kl = KeyCodeResolver.parseKeyLayout("key 608 HONOR_SEARCH", resolveAndroidName)
        val knownAndroid = honorAndroidKeyCodes.values.toSet()
        assertEquals(KeyRef.android(760), KeyCodeResolver.coerceStoredSource(760, knownAndroid, kl))
        assertEquals(KeyRef.evdev(608), KeyCodeResolver.coerceStoredSource(608, knownAndroid, kl))
        assertNull(KeyCodeResolver.coerceStoredSource(-1, knownAndroid, kl))
    }
}
