package com.batteryanalyzer.util

/**
 * 屏蔽应用选择器（纯 JVM，可单测）。
 *
 * 为什么不用「录取当前前台应用」：点击录取按钮时本 App 自己就是前台，
 * 会把自身包名录进屏蔽名单；改为让用户从已安装应用列表中主动选择，
 * 并始终过滤掉本 App 自身包名。
 */
object BlockedAppPicker {

    data class AppItem(val packageName: String, val label: String)

    fun isSelectable(packageName: String, selfPackage: String): Boolean {
        val pkg = StylusAppExclusion.normalize(packageName)
        val self = StylusAppExclusion.normalize(selfPackage)
        return StylusAppExclusion.sanitize(listOf(pkg)).contains(pkg) && pkg != self
    }

    fun filter(
        apps: List<AppItem>,
        selfPackage: String,
        query: String,
    ): List<AppItem> {
        val q = query.trim().lowercase()
        return apps.asSequence()
            .filter { isSelectable(it.packageName, selfPackage) }
            .filter { q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
            .distinctBy { StylusAppExclusion.normalize(it.packageName) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label.ifBlank { it.packageName } })
            .toList()
    }
}
