package com.batteryanalyzer.util

/**
 * 可编辑输入框选点策略（纯 JVM，可单测）。
 *
 * 真机教训（YOYO 全屏，CGA-W00）：
 * - `root.findFocus(FOCUS_INPUT)` 可能返回一个「仍持有输入焦点、但已被输入法或浮层遮挡」
 *   的 EditText（实测中心点 (1908, 2010.5)），对其派发手势虽然 `dispatchGesture success=true`，
 *   却不会让前台 App 发出 SHOW_SOFT_INPUT；
 * - 同窗口内另一个可见可点输入框（实测中心点 (2343, 1678)）被点击后立刻 `onShown`。
 *
 * 因此不能无条件优先焦点节点：先过滤掉中心点落在窗口可视范围、屏幕范围或输入法遮挡区之外的
 * 节点，再按「可点击 + 聚焦 > 可点击 > 聚焦 > 其它」排序，同级保持 BFS 顺序。
 */
data class NodeBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val valid: Boolean get() = right - left > 4 && bottom - top > 4
    fun contains(x: Int, y: Int): Boolean = x in left..right && y in top..bottom
}

data class EditableCandidate(
    val order: Int,
    val focused: Boolean,
    val clickable: Boolean,
    val usable: Boolean,
    val bounds: NodeBounds,
    val label: String = "",
)

object EditableNodePolicy {
    fun pick(
        candidates: List<EditableCandidate>,
        windowBounds: NodeBounds? = null,
        screenBounds: NodeBounds? = null,
        occludedBounds: List<NodeBounds> = emptyList(),
    ): EditableCandidate? {
        val valid = candidates.filter { c ->
            c.usable && c.bounds.valid &&
                (windowBounds == null || windowBounds.contains(c.bounds.centerX, c.bounds.centerY)) &&
                (screenBounds == null || screenBounds.contains(c.bounds.centerX, c.bounds.centerY)) &&
                occludedBounds.none { it.contains(c.bounds.centerX, c.bounds.centerY) }
        }
        return valid.minWithOrNull(
            compareBy<EditableCandidate> { !it.clickable }
                .thenBy { !it.focused }
                .thenBy { it.order }
        )
    }

    /** 焦点优先且可用时标记来源为「焦点」，否则为「同窗首个」（仅用于诊断日志） */
    fun sourceOf(chosen: EditableCandidate): String =
        if (chosen.focused) "焦点" else "同窗首个"
}
