package com.batteryanalyzer.util

/**
 * 版本命名单一事实源（AGENTS.md 不变量 36）。
 *
 * - applicationId 永久固定，禁止随版本变更，否则系统视为新应用，覆盖升级失败且配置/授权全丢。
 * - versionCode 单调递增整数，是 Android 系统判定升级的唯一依据。
 * - versionName = 3.<minor><A-Z>：A-Z 逐版推进，每 5 次发布 minor +1。
 *   基线 versionCode=10 对应 "3.0"；11→3.0A，15→3.0E，16→3.1F，36→3.5Z，37→3.5A（字母回绕，minor 仍按每 5 次进位）。
 * - APK 文件名固定 BatteryAnalyzer-v<versionName>-<buildType>.apk，禁止功能后缀。
 */
object VersionNaming {
    const val BASE_CODE = 10
    const val BASE_VERSION = "3.0"
    const val APPLICATION_ID = "com.batteryanalyzer"
    const val APK_PREFIX = "BatteryAnalyzer-v"
    private const val STEP_PER_MINOR = 5
    private const val LETTER_COUNT = 26

    fun versionNameFor(code: Int): String {
        require(code >= BASE_CODE) { "versionCode must be >= $BASE_CODE" }
        val step = code - BASE_CODE
        if (step == 0) return BASE_VERSION
        val minor = (step - 1) / STEP_PER_MINOR
        val letter = ('A'.code + (step - 1) % LETTER_COUNT).toChar()
        return "3.$minor$letter"
    }

    fun apkFileName(code: Int, buildType: String): String =
        "$APK_PREFIX${versionNameFor(code)}-$buildType.apk"
}
