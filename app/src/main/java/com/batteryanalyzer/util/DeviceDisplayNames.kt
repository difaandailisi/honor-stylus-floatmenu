package com.batteryanalyzer.util

/**
 * 设备显示名规范化：只影响 UI 呈现，不修改 BLE 解析结果或数据库原始名称。
 *
 * 背景：荣耀/华为手写笔的广播名或 GATT 推断名常带 "HONOR " / "HUAWEI " 品牌前缀，
 * 而 "Magic-Pencil" / "M-Pencil" 中的 "Magic" / "M" 同样是产品品牌词。
 * 悬浮窗宽度有限，品牌词会把真正有用的产品/型号信息挤出截断范围。
 *
 * 规则：
 * 1. 先剥离开头的厂商品牌（HONOR / HUAWEI）；
 * 2. 手写笔产品名统一收敛为「Pencil + 型号」（如 Magic-Pencil 3 → Pencil 3），
 *    既隐藏 Magic/HONOR/HUAWEI 品牌，又保留用户熟悉的 Pencil 系列与代数信息；
 * 3. 若剥离后为空（设备名本身即品牌），保留原名。
 */
object DeviceDisplayNames {

    private val BRAND_PREFIX = Regex("""(?i)^(?:HONOR|HUAWEI)[\s_-]*""")
    private val PENCIL_PRODUCT = Regex("""(?i)^(?:magic[\s_-]*pencil|m[\s_-]*pencil)(.*)$""")
    private val GEN_2 = Regex("""(?i)(?:2nd\s*gen|(^|[\s_-])2\b)""")
    private val GEN_3 = Regex("""(?i)(?:3rd\s*gen|(^|[\s_-])3\b)""")

    /** 悬浮窗固定宽度下，14 字符足以完整呈现「Pencil 3 / FreeBuds Pro」等名称 */
    const val DEFAULT_MAX_CHARS = 14

    /** 去掉厂商与产品品牌；手写笔统一显示为「Pencil + 型号」。 */
    fun shortName(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return "未连接"
        val unbranded = BRAND_PREFIX.replaceFirst(trimmed, "").trimStart(' ', '_', '-')
        val pencilMatch = PENCIL_PRODUCT.find(unbranded)
        if (pencilMatch != null) {
            val tail = pencilMatch.groupValues[1].trimStart(' ', '_', '-')
            val suffix = when {
                tail.contains("pro", true) -> " Pro"
                GEN_3.containsMatchIn(tail) -> " 3"
                GEN_2.containsMatchIn(tail) -> " 2"
                else -> ""
            }
            return "Pencil$suffix"
        }
        return unbranded.ifBlank { trimmed }
    }

    /** 悬浮窗紧凑显示：先去品牌，再按最大字符数截断。 */
    fun compact(raw: String?, maxChars: Int = DEFAULT_MAX_CHARS): String {
        val short = shortName(raw)
        return if (short.length > maxChars) short.take(maxChars) + "..." else short
    }
}
