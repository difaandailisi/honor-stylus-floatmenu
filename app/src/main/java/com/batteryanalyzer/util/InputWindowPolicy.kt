package com.batteryanalyzer.util

/**
 * 多窗口输入目标选择策略（纯 JVM，可离线单测）。
 *
 * 背景（HONOR CGA-W00 实测）：
 * 多窗口并排打开 A/B 两个应用时，若按窗口列表原始顺序遍历，745 可能点到旧窗口 A 的
 * EditText，导致「用户最后点击的窗口是 B，软键盘却在 A 唤醒」。
 *
 * 核心不变量：
 * 1. `AccessibilityWindowInfo.isFocused == true` 的窗口绝对优先；
 * 2. 存在聚焦窗口时，只允许聚焦窗口及其同包名子窗口（兼容 V+ 透明输入子窗），
 *    绝不跨包名回退到旧窗口；宁可返回「聚焦窗口无可用输入节点」，也不点错地方；
 * 3. 聚焦窗口带有有效 displayId（>=0）时，候选必须同 display，禁止跨虚拟 display
 *    点到工作台其他小窗（OpenWorkbench 为每个应用窗口建独立 VirtualDisplay）；
 * 4. 没有聚焦窗口时，才按「活跃包名优先」排序并保留全部候选。
 */
object InputWindowPolicy {

    data class WindowEntry(
        val id: Int,
        val pkg: String?,
        val focused: Boolean,
        val order: Int,
        /** API 30+ 的 displayId；-1 表示该窗口无法取得 display 信息（旧版本/未知） */
        val displayId: Int = -1,
    )

    /** 存在聚焦窗口时返回允许候选的 id 集合；无聚焦窗口时返回全部 id（不限制）。 */
    fun focusedScope(entries: List<WindowEntry>): Set<Int> {
        val focused = entries.filter { it.focused }
        if (focused.isEmpty()) return entries.map { it.id }.toSet()
        val focusedPkgs = focused.mapNotNull { it.pkg }.toSet()
        val focusedDisplays = focused.map { it.displayId }.filter { it >= 0 }.toSet()
        return entries
            .filter { e ->
                val pkgOk = e.focused || (e.pkg != null && e.pkg in focusedPkgs)
                val displayOk = focusedDisplays.isEmpty() || e.displayId < 0 || e.displayId in focusedDisplays
                pkgOk && displayOk
            }
            .map { it.id }
            .toSet()
    }

    /** 按「聚焦 > 同聚焦 display > 同聚焦包名 > 活跃包名 > 原始顺序」稳定排序，并施加聚焦范围约束。 */
    fun rank(entries: List<WindowEntry>, activePkg: String?): List<WindowEntry> {
        val scope = focusedScope(entries)
        val focusedPkgs = entries.filter { it.focused }.mapNotNull { it.pkg }.toSet()
        val focusedDisplays = entries.filter { it.focused }.map { it.displayId }.filter { it >= 0 }.toSet()
        return entries
            .filter { it.id in scope }
            .sortedWith(
                compareByDescending<WindowEntry> { it.focused }
                    .thenByDescending { it.displayId >= 0 && it.displayId in focusedDisplays }
                    .thenByDescending { it.pkg != null && it.pkg in focusedPkgs }
                    .thenByDescending { it.pkg != null && it.pkg == activePkg }
                    .thenBy { it.order }
            )
    }

    /**
     * 软键盘窗口可见性判定（纯 JVM，可离线单测）：
     * 多虚拟 display 下，其他 display 残留的 TYPE_INPUT_METHOD 窗口不能代表当前聚焦窗口
     * 已显示软键盘，否则 745 会被误判成「关闭」而永远唤不出软键盘。
     */
    fun imeVisibleOnDisplay(
        imeEntries: List<FocusDisplayEntry>,
        focusDisplayId: Int,
    ): Boolean = imeEntries.any { it.displayId < 0 || focusDisplayId < 0 || it.displayId == focusDisplayId }

    data class FocusDisplayEntry(val displayId: Int)
}
