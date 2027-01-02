package com.batteryanalyzer.util

/**
 * 手动输入键值的纯 JVM 数值解析器（不依赖 Android 运行时字典）。
 *
 * 背景：用户在映射页手动输入超长数字或十六进制时，直接 `toInt()` 会抛
 * `NumberFormatException` 导致界面崩溃；解析失败必须返回 null 交给调用方安全拒绝。
 *
 * 解析顺序与历史行为保持一致：0x 十六进制 → 纯十进制 → 混合文本中的首个数字。
 */
object KeyCodeInputParser {

    private val HEX = Regex("^0[xX]([0-9a-fA-F]+)$")
    private val DECIMAL = Regex("^(-?\\d+)$")
    private val EMBEDDED_NUMBER = Regex("(\\d+)")

    fun parseNumeric(input: String): Int? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        HEX.find(trimmed)?.let { return it.groupValues[1].toIntOrNull(16) }
        DECIMAL.find(trimmed)?.let { return it.groupValues[1].toIntOrNull() }
        return EMBEDDED_NUMBER.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
    }
}
