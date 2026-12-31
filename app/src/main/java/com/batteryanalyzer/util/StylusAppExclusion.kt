package com.batteryanalyzer.util

/**
 * 真笔「键值开关悬浮菜单」前台应用屏蔽判定（纯 JVM，可单测）。
 *
 * 用户可指定一组包名；当其中一个应用处于前台时，笔身单击/双击不切换悬浮菜单，
 * 其余应用照常生效。包名统一 trim + lowercase 规范化，避免手输空格或大小写导致漏屏蔽。
 */
object StylusAppExclusion {

    fun normalize(packageName: String): String = packageName.trim().lowercase()

    fun sanitize(packages: Collection<String>): Set<String> =
        packages.map(::normalize)
            .filter { it.length in 3..150 && isValidPackage(it) }
            .toSet()

    fun isBlocked(foregroundPackage: String?, blockedPackages: Set<String>): Boolean {
        val fg = foregroundPackage?.let(::normalize) ?: return false
        return blockedPackages.contains(fg)
    }

    /**
     * 解析 `dumpsys activity activities` 的 topResumedActivity 行：
     * `topResumedActivity=ActivityRecord{243414663 u0 com.limelight.vplus_debug/com.limelight.Game t363}`
     * → `com.limelight.vplus_debug`
     */
    fun parseTopResumedPackage(line: String): String? {
        val m = Regex("""topResumedActivity=ActivityRecord\{[^}]*?\s([a-zA-Z0-9_.]+)/[a-zA-Z0-9_.$]+""")
            .find(line) ?: return null
        return normalize(m.groupValues[1]).takeIf { isValidPackage(it) }
    }

    private fun isValidPackage(pkg: String): Boolean =
        pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }
}
