package com.batteryanalyzer.keymap

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityWindowInfo
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku

/**
 * 实体键盘连接时唤出/关闭软键盘的辅助入口（745 → 软键盘 toggle）。
 *
 * 关键事实（本机 HONOR CGA-W00 实测）：
 * - `Settings.Secure.SHOW_IME_WITH_HARD_KEYBOARD` 默认为 null（未设置），需在触发时放行；
 * - `AccessibilityService` 不是 Activity，没有 ServedView/WindowToken，
 *   所以 `InputMethodManager.toggleSoftInput()` 在无障碍上下文里既可能 no-op，
 *   也可能在 IME 已显示时反向关闭 —— 这是「有时能、有时不能」的直接原因；
 * - 唯一可靠的「软键盘是否显示」事实源是 `service.windows` 中的
 *   `AccessibilityWindowInfo.TYPE_INPUT_METHOD` 窗口（配置已含 flagRetrieveInteractiveWindows）；
 * - 显示走 `SHOW_MODE_IGNORE_HARD_KEYBOARD` + 重聚焦可编辑节点，由目标 App 自己的
 *   ImeFocusController 发起 IME 显示；隐藏走 `SHOW_MODE_HIDDEN` 并延迟恢复 AUTO。
 */
object SoftKeyboardHelper {

    private const val KEY_SHOW_IME = "show_ime_with_hard_keyboard"
    private const val TAG = "SoftKeyboardHelper"
    private val toggle = SoftKeyboardToggle()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isSystemOptionEnabled(context: Context): Boolean = try {
        Settings.Secure.getInt(context.contentResolver, KEY_SHOW_IME, 0) == 1
    } catch (_: Throwable) {
        false
    }

    /**
     * 是否已连接实体键盘（USB / 蓝牙 / 磁吸键盘）。
     * 复用 [InputDeviceScanner] 的外部实体过滤链，天然排除虚拟软键盘与平板自带输入。
     */
    fun hasPhysicalKeyboard(context: Context): Boolean = try {
        InputDeviceScanner.scanInputDevices(context).any { "键盘" in it.sources }
    } catch (_: Throwable) {
        false
    }

    fun show(context: Context): String {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            ?: return "无法获取 InputMethodManager"
        val optionOk = ensureSystemOption(context)
        imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
        val focus = (context as? Activity)?.currentFocus
        if (focus != null) {
            imm.showSoftInput(focus, InputMethodManager.SHOW_FORCED)
        }
        val ime = Settings.Secure.getString(context.contentResolver, "default_input_method") ?: "未知输入法"
        val note = if (optionOk) "系统开关已放行" else "系统开关未能写入（需 Shizuku 或 WRITE_SECURE_SETTINGS）"
        return "已请求显示软键盘（$note，当前输入法：$ime）。若仍未弹出，是该输入法的 onEvaluateInputViewShown() 拒绝，需切换输入法或检查其设置。"
    }

    /** 回读当前是否存在软键盘窗口；窗口列表不可用时返回 null */
    fun isInputMethodWindowVisible(service: AccessibilityService): Boolean? = try {
        val windows = service.windows ?: return null
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    } catch (_: Throwable) {
        null
    }

    /**
     * 745 映射动作的唯一入口：按一次打开、再按一次关闭。
     *
     * 状态判定见 [SoftKeyboardToggle]；SHOW 分支绝不调用 `toggleSoftInput`，
     * 避免把「显示」写成「切换」导致连按行为不可预测。
     */
    fun toggleFromAccessibility(service: AccessibilityService): String {
        val visible = isInputMethodWindowVisible(service)
        val now = System.currentTimeMillis()
        val intent = toggle.decide(visible, now)
        if (intent == SoftKeyboardIntent.NO_OP) {
            return "软键盘窗口切换收敛中，忽略重复按键(imeWindowVisible=$visible)"
        }
        toggle.commit(intent, now)
        val controller = try { service.softKeyboardController } catch (_: Throwable) { null }
        val pkg = try { service.rootInActiveWindow?.packageName?.toString() ?: "?" } catch (_: Throwable) { "?" }

        return when (intent) {
            SoftKeyboardIntent.HIDE -> hideSoftKeyboard(service, controller, visible, pkg)
            SoftKeyboardIntent.SHOW -> showSoftKeyboard(service, controller, visible, pkg)
            SoftKeyboardIntent.NO_OP -> ""
        }
    }

    /** 显示分支：放行硬键盘抑制 + 重聚焦可编辑节点，由目标 App 发起 IME 显示 */
    private fun showSoftKeyboard(
        service: AccessibilityService,
        controller: AccessibilityService.SoftKeyboardController?,
        visibleBefore: Boolean?,
        pkg: String,
    ): String {
        val appCtx = service.applicationContext
        val modeBefore = try { controller?.showMode } catch (_: Throwable) { null }
        val setOk = try {
            controller?.setShowMode(AccessibilityService.SHOW_MODE_IGNORE_HARD_KEYBOARD) == true
        } catch (_: Throwable) {
            false
        }
        val modeAfter = try { controller?.showMode } catch (_: Throwable) { null }
        val optionOk = ensureSystemOption(appCtx)
        val imm = appCtx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        val acceptingText = try { imm?.isAcceptingText } catch (_: Throwable) { null }
        val focusInfo = if (visibleBefore == true) {
            "IME窗口已显示(跳过重聚焦)"
        } else {
            refocusEditableNode(service)
        }

        // 按键事件与 IME 焦点评估可能错开一帧；若 showMode 被系统复位，再补设一次
        mainHandler.postDelayed({
            try {
                if (controller != null && controller.showMode != AccessibilityService.SHOW_MODE_IGNORE_HARD_KEYBOARD) {
                    controller.setShowMode(AccessibilityService.SHOW_MODE_IGNORE_HARD_KEYBOARD)
                }
                val immLater = appCtx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                Log.i(TAG, "显示延迟复查: pkg=$pkg, imeWindow=${isInputMethodWindowVisible(service)}, " +
                    "isAcceptingText=${immLater?.isAcceptingText}, showMode=${controller?.showMode}")
            } catch (_: Throwable) {}
        }, 150)

        val ime = Settings.Secure.getString(appCtx.contentResolver, "default_input_method") ?: "未知输入法"
        return "打开软键盘: pkg=$pkg, imeWindow=$visibleBefore, showMode=$modeBefore→$modeAfter(set=$setOk), " +
            "系统开关=$optionOk, isAcceptingText=$acceptingText, $focusInfo, IME=$ime"
    }

    /** 隐藏分支：使用官方 SHOW_MODE_HIDDEN，随后恢复 AUTO 以免挡住用户主动点输入框 */
    private fun hideSoftKeyboard(
        service: AccessibilityService,
        controller: AccessibilityService.SoftKeyboardController?,
        visibleBefore: Boolean?,
        pkg: String,
    ): String {
        val modeBefore = try { controller?.showMode } catch (_: Throwable) { null }
        val setOk = try {
            controller?.setShowMode(AccessibilityService.SHOW_MODE_HIDDEN) == true
        } catch (_: Throwable) {
            false
        }
        val modeAfter = try { controller?.showMode } catch (_: Throwable) { null }

        mainHandler.postDelayed({
            try {
                if (controller?.showMode == AccessibilityService.SHOW_MODE_HIDDEN) {
                    controller.setShowMode(AccessibilityService.SHOW_MODE_AUTO)
                }
                Log.i(TAG, "隐藏延迟复查: pkg=$pkg, imeWindow=${isInputMethodWindowVisible(service)}, " +
                    "showMode=${controller?.showMode}")
            } catch (_: Throwable) {}
        }, 400)

        return "关闭软键盘: pkg=$pkg, imeWindow=$visibleBefore, showMode=$modeBefore→$modeAfter(set=$setOk)"
    }

    /**
     * 对所有应用窗口的可编辑节点做「失焦→重聚焦」，触发目标 App 的 IME 显示流程。
     *
     * 为什么不能只看 rootInActiveWindow：Moonlight V+ 这类串流应用的前台主窗口是
     * 全屏 SurfaceView（不可编辑），真正的输入目标是它另开的 131x131 透明子窗口里的
     * EditText。只查活跃窗口会返回「聚焦节点不可编辑(android.view.SurfaceView)」，
     * 745 映射命中后却什么都没发出。
     *
     * 候选顺序：活跃窗口优先，随后遍历其余 APPLICATION 窗口（跳过不可编辑的 SurfaceView 主画面）。
     */
    private fun refocusEditableNode(service: AccessibilityService): String {
        val visited = HashSet<AccessibilityNodeInfo>()
        val roots = ArrayList<AccessibilityNodeInfo>()
        fun addRoot(root: AccessibilityNodeInfo?) {
            if (root != null && visited.add(root)) roots.add(root)
        }
        addRoot(try { service.rootInActiveWindow } catch (_: Throwable) { null })

        val windows = try { service.windows } catch (_: Throwable) { null }.orEmpty()
        for (w in windows) {
            if (try { w.type } catch (_: Throwable) { -1 } != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            addRoot(try { w.root } catch (_: Throwable) { null })
        }
        if (roots.isEmpty()) return "焦点窗口无根节点(需 flagRetrieveWindowContent)"

        val diagnostics = ArrayList<String>()
        for (root in roots) {
            val node = try { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (_: Throwable) { null }
                ?: findFocusedEditable(root)
            if (node == null) {
                diagnostics += "无输入节点"
                continue
            }
            val editable = try { node.isEditable } catch (_: Throwable) { false }
            val cls = try { node.className?.toString() ?: "?" } catch (_: Throwable) { "?" }
            if (!editable) {
                diagnostics += "不可编辑($cls)"
                try { node.recycle() } catch (_: Throwable) {}
                continue
            }
            val cleared = try { node.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS) } catch (_: Throwable) { false }
            val focused = try { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) } catch (_: Throwable) { false }
            try { node.recycle() } catch (_: Throwable) {}
            return "重聚焦($cls)=${cleared && focused}(clear=$cleared, focus=$focused, 窗口数=${roots.size})"
        }
        return "全部 ${roots.size} 个窗口均无可用输入节点(${diagnostics.distinct().joinToString("; ")})"
    }

    /** findFocus(FOCUS_INPUT) 为空时的兜底：在窗口树内找 isFocused 且可编辑的节点 */
    private fun findFocusedEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 200) {
            val node = queue.removeFirst()
            visited++
            val focused = try { node.isFocused } catch (_: Throwable) { false }
            val editable = try { node.isEditable } catch (_: Throwable) { false }
            if (focused && editable) return node
            for (i in 0 until minOf(node.childCount, 60)) {
                try { node.getChild(i) } catch (_: Throwable) { null }?.let { queue.add(it) }
            }
        }
        return null
    }

    /** 确保系统允许「有实体键盘时显示软键盘」，优先直写，否则经 Shizuku */
    private fun ensureSystemOption(context: Context): Boolean {
        if (isSystemOptionEnabled(context)) return true
        if (ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.WRITE_SECURE_SETTINGS
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return try {
                Settings.Secure.putInt(context.contentResolver, KEY_SHOW_IME, 1)
                isSystemOptionEnabled(context)
            } catch (_: Throwable) {
                false
            }
        }
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            method.isAccessible = true
            val result = ShizukuProcessRunner.run(
                method, arrayOf("settings", "put", "secure", KEY_SHOW_IME, "1")
            )
            isSystemOptionEnabled(context) && result.completed && !result.combined.contains("Error", ignoreCase = true)
        } catch (_: Throwable) {
            false
        }
    }
}
