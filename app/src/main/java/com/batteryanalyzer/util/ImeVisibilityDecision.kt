package com.batteryanalyzer.util

/**
 * 软键盘可见性事实源融合（纯 JVM，可单测）。
 *
 * 背景：YOYO 智能体全屏 / 浮窗大屏下，系统 `ImeTracker` 已 `onShown` 且 `dumpsys input_method`
 * 的 `mInputShown=true`，但无障碍 `service.windows` 不暴露 `TYPE_INPUT_METHOD` 窗口；
 * 仅凭窗口树会把「已显示」误判为「未显示」，745 反复走 SHOW 打断系统正在显示的 IME。
 *
 * 事实源优先级（读到即采信，读不到绝不猜 false）：
 * 1. `systemShown`：系统 `mInputShown`，最权威；
 * 2. `imeWindow == true`：聚焦 display 上存在 `TYPE_INPUT_METHOD` 窗口，确定已显示；
 * 3. `heightVisible`：`InputMethodManager.getInputMethodWindowVisibleHeight() > 0`，
 *    直接来自 IMM 的 IME 窗口高度，无需解析大快照；
 * 4. `imeWindow == false`：窗口树可用且其它探测均不可用时，作为兜底；
 * 5. 全部未知 → [ImeVisibility.UNKNOWN]，745 必须 NO_OP，禁止默认按「隐藏」继续点击。
 */
enum class ImeVisibility { SHOWN, HIDDEN, UNKNOWN }

object ImeVisibilityDecision {
    fun resolve(
        imeWindow: Boolean?,
        heightVisible: Boolean?,
        systemShown: Boolean?,
    ): ImeVisibility = when {
        systemShown != null -> if (systemShown) ImeVisibility.SHOWN else ImeVisibility.HIDDEN
        imeWindow == true -> ImeVisibility.SHOWN
        heightVisible != null -> if (heightVisible) ImeVisibility.SHOWN else ImeVisibility.HIDDEN
        imeWindow == false -> ImeVisibility.HIDDEN
        else -> ImeVisibility.UNKNOWN
    }

    /** 供 [SoftKeyboardToggle.decide] 使用的可空布尔；UNKNOWN 时返回 null 且上层应直接 NO_OP */
    fun asNullable(visibility: ImeVisibility): Boolean? = when (visibility) {
        ImeVisibility.SHOWN -> true
        ImeVisibility.HIDDEN -> false
        ImeVisibility.UNKNOWN -> null
    }
}
