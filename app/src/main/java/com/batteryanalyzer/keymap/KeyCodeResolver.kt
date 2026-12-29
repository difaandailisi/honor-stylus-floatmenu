package com.batteryanalyzer.keymap

/**
 * 键码命名空间隔离与解析核心（纯 Kotlin，无 Android Framework 依赖，便于 JVM 单元测试）。
 *
 * 设计动机（Shift Left）：
 * 历史上 DeviceKeyMapping.sourceKeyCode / targetKeyCode 用裸 Int 承载了三种互不相通的编号：
 *   1) Android KeyEvent.keyCode（荣耀 OEM 扩展可达 745–763）
 *   2) Linux evdev KEY_* 码（KeyEvent.scanCode / getevent 的 code 列）
 *   3) HID Usage ID（来自 EV_MSC MSC_SCAN 的 value 列，如 000c02c7）
 * 直接比较裸 Int 会导致：学习模式把 Linux 码当 Android 码存库、映射模式用 scanCode 兜底
 * 误命中、OEM 键码被当成「未知键值」丢弃。此处用 [KeyRef] 在类型层隔离三个空间，
 * 所有跨空间转换必须显式经过 [KeyCodeResolver]。
 */

/** 键值所属命名空间；不同空间的整数禁止直接比较。 */
enum class KeySpace {
    /** android.view.KeyEvent.keyCode（含厂商 OEM 扩展，如 HONOR_SEARCH=760） */
    ANDROID,
    /** Linux evdev KEY_* 码（对应 KeyEvent.scanCode） */
    EVDEV,
    /** HID Usage ID（来自 EV_MSC MSC_SCAN，如 000c02c7） */
    HID_USAGE,
}

/** 带命名空间的键值引用。 */
data class KeyRef(val space: KeySpace, val code: Int) {
    init {
        require(code > 0) { "键值必须为正整数，实际为 $code ($space)" }
    }

    companion object {
        fun android(code: Int) = KeyRef(KeySpace.ANDROID, code)
        fun evdev(code: Int) = KeyRef(KeySpace.EVDEV, code)
        fun hidUsage(code: Int) = KeyRef(KeySpace.HID_USAGE, code)
    }
}

/**
 * getevent -t 解析出的原始事件。
 * [evdevCode] 是 Linux evdev 码（EV_KEY 的 code 列），
 * [hidUsage] 是同一设备最近一次 EV_MSC MSC_SCAN 的 value 列（HID Usage）。
 */
data class RawKeyEvent(
    val device: String,
    val evdevCode: Int? = null,
    val hidUsage: Int? = null,
    val isDown: Boolean = false,
    val rawLine: String = "",
)

object KeyCodeResolver {

    private const val EV_KEY = 0x0001
    private const val EV_MSC = 0x0004
    private const val MSC_SCAN = 0x0004

    /**
     * getevent -t 输出格式:
     *   [ 12485.123] /dev/input/event13: 0004 0004 000c02c7
     *   [ 12485.123] /dev/input/event13: 0001 0234 00000001
     * 不带 -t 时无时间戳前缀；数字均为十六进制。
     */
    private val EVENT_LINE = Regex(
        """^(?:\[\s*\d+\.\d+\]\s+)?(/dev/input/event\d+)\s*:\s*([0-9a-fA-F]+)\s+([0-9a-fA-F]+)\s+([0-9a-fA-F]+)\s*$"""
    )
    private val KL_KEY_LINE = Regex("""^\s*key\s+(\d+)\s+([A-Za-z0-9_]+)""", RegexOption.MULTILINE)

    /**
     * 解析系统 .kl 键布局，建立 Linux evdev 码 → Android KeyEvent 码映射。
     *
     * .kl 格式: `key <evdevCode> <AndroidKeyName> [flags...]`
     * 例: `key 608 HONOR_SEARCH` → 608 → 760（由 resolveAndroidName 从设备 framework 解析）
     *
     * @param resolveAndroidName 把 Android 键名（自动补 KEYCODE_ 前缀）解析为键码，
     *                           例如 "KEYCODE_HONOR_SEARCH" → 760；无法解析返回 null
     */
    fun parseKeyLayout(
        content: String,
        resolveAndroidName: (String) -> Int?,
    ): Map<Int, Int> {
        val result = LinkedHashMap<Int, Int>()
        for (match in KL_KEY_LINE.findAll(content)) {
            val evdevCode = match.groupValues[1].toIntOrNull() ?: continue
            val rawName = match.groupValues[2].uppercase()
            val androidCode = resolveAndroidName("KEYCODE_$rawName")
                ?: resolveAndroidName(rawName)
                ?: continue
            if (evdevCode > 0 && androidCode > 0) {
                result[evdevCode] = androidCode
            }
        }
        return result
    }

    /** 有状态的 getevent 行解析器：按设备路径记住最近的 EV_MSC MSC_SCAN。 */
    class GeteventLineParser {
        private val lastScanByDevice = mutableMapOf<String, Int>()

        fun parse(line: String): RawKeyEvent? {
            val match = EVENT_LINE.find(line.trim()) ?: return null
            val device = match.groupValues[1]
            val type = match.groupValues[2].toIntOrNull(16) ?: return null
            val code = match.groupValues[3].toIntOrNull(16) ?: return null
            val value = match.groupValues[4].toIntOrNull(16) ?: return null

            if (type == EV_MSC && code == MSC_SCAN) {
                lastScanByDevice[device] = value
                return null
            }
            if (type != EV_KEY) return null

            return RawKeyEvent(
                device = device,
                evdevCode = code,
                hidUsage = lastScanByDevice[device],
                isDown = value == 1, // 1=DOWN, 0=UP, 2=REPEAT
                rawLine = line,
            )
        }

        fun reset() = lastScanByDevice.clear()
    }

    /**
     * 把 getevent 捕获的原始事件转换为 Android KeyEvent 空间。
     *
     * 只有 .kl 明确给出 evdev → Android 映射时才返回 [KeyRef.android]；
     * 否则宁可返回 null（提示用户该键在无障碍层不可见），绝不把 Linux 码当 Android 码存库。
     */
    fun toAndroidRef(raw: RawKeyEvent, linuxToAndroid: Map<Int, Int>): KeyRef? {
        val evdev = raw.evdevCode ?: return null
        return linuxToAndroid[evdev]?.let { KeyRef.android(it) }
    }

    /**
     * 把数据库中历史存储的裸 Int 源键规整为带命名空间的 [KeyRef]。
     *
     * 存储约定为 Android KeyEvent 码；若某个历史值明显不是已知 Android 码，
     * 但存在于 .kl 的 evdev 键中，则识别为遗留 Linux 码并走 EVDEV 转换，
     * 避免把不同空间的数值巧合当作匹配成功。
     */
    fun coerceStoredSource(
        storedCode: Int,
        knownAndroidCodes: Set<Int>,
        linuxToAndroid: Map<Int, Int>,
    ): KeyRef? {
        if (storedCode <= 0) return null
        if (storedCode in knownAndroidCodes) return KeyRef.android(storedCode)
        if (storedCode in linuxToAndroid) return KeyRef.evdev(storedCode)
        // 用户手动输入的未知 Android 码（如新 OEM 键），仍按 Android 空间对待
        return KeyRef.android(storedCode)
    }

    /**
     * 命名空间安全的源键匹配。
     *
     * - ANDROID: 仅与 [androidKeyCode] 精确比较
     * - EVDEV: 优先经 .kl 转 Android 后比较；无映射时才与 [evdevScanCode] 比较
     * - HID_USAGE: 无障碍层拿不到 HID usage，无法直接匹配
     */
    fun matchesSource(
        source: KeyRef,
        androidKeyCode: Int,
        evdevScanCode: Int,
        linuxToAndroid: Map<Int, Int>,
    ): Boolean = when (source.space) {
        KeySpace.ANDROID -> source.code == androidKeyCode
        KeySpace.EVDEV -> {
            val mapped = linuxToAndroid[source.code]
            if (mapped != null) mapped == androidKeyCode
            else evdevScanCode == source.code
        }
        KeySpace.HID_USAGE -> false
    }
}
