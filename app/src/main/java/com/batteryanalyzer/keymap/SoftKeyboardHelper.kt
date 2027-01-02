package com.batteryanalyzer.keymap

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityWindowInfo
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import com.batteryanalyzer.util.EditableCandidate
import com.batteryanalyzer.util.EditableNodePolicy
import com.batteryanalyzer.util.ImeVisibilityDecision
import com.batteryanalyzer.util.ImeVisibilityProbe
import com.batteryanalyzer.util.InputWindowPolicy
import com.batteryanalyzer.util.NodeBounds
import rikka.shizuku.Shizuku

/**
 * 实体键盘连接时唤出/关闭软键盘的辅助入口（745 → 软键盘 toggle）。
 *
 * 关键事实（本机 HONOR CGA-W00 实测）：
 * - `Settings.Secure.SHOW_IME_WITH_HARD_KEYBOARD` 默认为 null（未设置），需在触发时放行；
 * - `AccessibilityService` 不是 Activity，没有 ServedView/WindowToken，
 *   直接调 `InputMethodManager.toggleSoftInput()` 既可能 no-op 也可能反向关闭；
 * - 可仿照前台 App 收到 `VOICE_INPUT` 后自己发起 IME SHOW 的链路：
 *   对聚焦窗口的可编辑节点先 `ACTION_CLICK`，失败则 `dispatchGesture` 点其 bounds 中心，
 *   让前台 App 自己走 `startInput` → `showSoftInput`（`ORIGIN_CLIENT / SHOW_SOFT_INPUT`）；
 * - 唯一可靠的「软键盘是否显示」事实源是 `service.windows` 中的
 *   `AccessibilityWindowInfo.TYPE_INPUT_METHOD` 窗口（配置已含 flagRetrieveInteractiveWindows）；
 * - 候选窗口必须按 [InputWindowPolicy] 以 `isFocused` 绝对优先并禁止跨包名回退；
 * - 隐藏走 `SHOW_MODE_HIDDEN` 并延迟恢复 AUTO；无可用输入节点时直接返回，不改系统开关。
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

    /** 回读当前聚焦 display 上是否存在软键盘窗口；窗口列表不可用时返回 null */
    fun isInputMethodWindowVisible(service: AccessibilityService): Boolean? = try {
        val windows = service.windows ?: return null
        val focusDisplay = focusDisplayId(windows)
        val imeDisplays = windows
            .filter { try { it.type } catch (_: Throwable) { -1 } == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .map { InputWindowPolicy.FocusDisplayEntry(displayIdOf(it)) }
        InputWindowPolicy.imeVisibleOnDisplay(imeDisplays, focusDisplay)
    } catch (_: Throwable) {
        null
    }

    /** API 30+ 读取窗口 displayId；旧版本或异常返回 -1（不参与 display 约束） */
    private fun displayIdOf(window: AccessibilityWindowInfo): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try { window.displayId } catch (_: Throwable) { -1 }
        } else -1

    /** 以聚焦窗口的 display 为锚；AccessibilityNodeInfo 无 displayId API，取不到时返回 -1 不限制 */
    private fun focusDisplayId(windows: List<AccessibilityWindowInfo>): Int {
        val focused = windows.firstOrNull { try { it.isFocused } catch (_: Throwable) { false } }
            ?: return -1
        return displayIdOf(focused)
    }

    /** 只读窗口清单摘要，用于定位虚拟 display / 全屏切换时的误判 */
    private fun windowDiagnostics(windows: List<AccessibilityWindowInfo>): String {
        val parts = windows.mapNotNull { w ->
            try {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION &&
                    w.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD
                ) return@mapNotNull null
                val root = try { w.root } catch (_: Throwable) { null }
                val pkg = try { root?.packageName?.toString() ?: "?" } catch (_: Throwable) { "?" }
                try { root?.recycle() } catch (_: Throwable) {}
                "d=${displayIdOf(w)},t=${w.type},f=${w.isFocused},p=$pkg"
            } catch (_: Throwable) {
                null
            }
        }
        return parts.take(12).joinToString(" | ")
    }

    /**
     * 745 映射动作的唯一入口：按一次打开、再按一次关闭。
     *
     * 状态判定见 [SoftKeyboardToggle]；SHOW 分支绝不调用 `toggleSoftInput`，
     * 避免把「显示」写成「切换」导致连按行为不可预测。
     */
    fun toggleFromAccessibility(service: AccessibilityService): String {
        val windows = try { service.windows } catch (_: Throwable) { null }
        val focusDisplay = if (windows == null) -1 else focusDisplayId(windows)
        val visible = isInputMethodWindowVisible(service)
        // 毫秒级 IMM 窗口高度探测：YOYO 全屏/浮窗大屏下窗口树不暴露 TYPE_INPUT_METHOD，
        // 但系统 mInputShown 与 IME 窗口高度仍真实反映软键盘开关。
        val heightVisible = ImeVisibilityProbe.visibleHeightProbe(service.applicationContext)
        // 仅当窗口树与高度探测都未能给出事实时，才交叉校验系统 mInputShown（有界大快照）。
        val systemShown = if (visible == true || heightVisible == true) null else ImeDiagnostic.dumpInputShownSync()
        val effective = ImeVisibilityDecision.resolve(visible, heightVisible, systemShown)
        val effectiveVisible = ImeVisibilityDecision.asNullable(effective)
        Log.i(TAG, "窗口判定: focusDisplay=$focusDisplay, imeWindow=$visible, heightVisible=$heightVisible, " +
            "inputShown=$systemShown, effective=$effectiveVisible, 清单=${windows?.let { windowDiagnostics(it) } ?: "null"}")
        val now = System.currentTimeMillis()
        if (effectiveVisible == null) {
            return "软键盘状态探测全部失败，忽略745按键(imeWindow=$visible, heightVisible=$heightVisible, " +
                "inputShown=$systemShown, focusDisplay=$focusDisplay)"
        }
        val intent = toggle.decide(effectiveVisible, now)
        if (intent == SoftKeyboardIntent.NO_OP) {
            return "软键盘窗口切换收敛中，忽略重复按键(imeWindowVisible=$visible, heightVisible=$heightVisible, " +
                "inputShown=$systemShown, effective=$effectiveVisible, focusDisplay=$focusDisplay)"
        }
        toggle.commit(intent, now)
        val controller = try { service.softKeyboardController } catch (_: Throwable) { null }
        val pkg = try { service.rootInActiveWindow?.packageName?.toString() ?: "?" } catch (_: Throwable) { "?" }

        return when (intent) {
            SoftKeyboardIntent.HIDE -> hideSoftKeyboard(service, controller, effectiveVisible, pkg)
            SoftKeyboardIntent.SHOW -> showSoftKeyboard(service, controller, effectiveVisible, pkg)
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
        // 无可用输入节点时不改系统开关，避免无效副作用（桌面 / SurfaceView 前台）
        val probeCandidates = collectCandidates(service)
        val probeFound = findEditableTarget(probeCandidates)
        val probeDetail = if (probeFound == null) {
            "无可见可用输入节点(聚焦=${probeCandidates.firstOrNull()?.pkg ?: "?"}, " +
                "display=${probeCandidates.firstOrNull()?.displayId ?: -1}, 候选=${probeCandidates.size})"
        } else {
            try { probeFound.first.recycle() } catch (_: Throwable) {}
            ""
        }
        probeCandidates.forEach { try { it.root.recycle() } catch (_: Throwable) {} }
        if (probeFound == null) {
            return "打开软键盘: pkg=$pkg, $probeDetail，跳过系统开关修改"
        }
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
     * 对聚焦窗口的可编辑节点做「点击」，让目标 App 自己发起 IME 显示流程。
     *
     * 为什么不能只看 rootInActiveWindow：Moonlight V+ 这类串流应用的前台主窗口是
     * 全屏 SurfaceView（不可编辑），真正的输入目标是它另开的 131x131 透明子窗口里的
     * EditText。只查活跃窗口会返回「聚焦节点不可编辑(android.view.SurfaceView)」，
     * 745 映射命中后却什么都没发出。
     *
     * 候选顺序由 [InputWindowPolicy.rank] 决定：`isFocused` 绝对优先，
     * 其次同包名子窗口（兼容 V+ 透明输入子窗），并禁止跨包名回退到旧窗口。
     */
    private fun refocusEditableNode(service: AccessibilityService): String {
        val candidates = collectCandidates(service)
        try {
            if (candidates.isEmpty()) return "焦点窗口无根节点(需 flagRetrieveWindowContent)"
            val focusPkg = candidates.firstOrNull()?.pkg ?: "?"

            val diagnostics = ArrayList<String>()
            for (entry in candidates) {
                val found = findEditableTarget(listOf(entry))
                if (found == null) {
                    diagnostics += "无可见可用输入节点"
                    continue
                }
                val (node, source) = found
                val editable = try { node.isEditable } catch (_: Throwable) { false }
                val cls = try { node.className?.toString() ?: "?" } catch (_: Throwable) { "?" }
                val clickable = try { node.isClickable } catch (_: Throwable) { false }
                val viewId = try { node.viewIdResourceName ?: "" } catch (_: Throwable) { "" }
                if (!editable) {
                    diagnostics += "不可编辑($cls)"
                    try { node.recycle() } catch (_: Throwable) {}
                    continue
                }
                // 可点击输入框优先派发真实触摸（fromUser=true，与用户手点同源），
                // 避免 YOYO 全屏下 ACTION_CLICK 的 fromUser=false SHOW 被 PHASE_CLIENT_APPLY_ANIMATION 取消；
                // 非可点击节点仍先试 ACTION_CLICK，失败再用手势兜底。
                val gesture: String
                val clicked = if (clickable) {
                    val g = tapByGesture(service, node)
                    gesture = g
                    if (g.startsWith("手势(") && g.endsWith("=true")) {
                        true
                    } else {
                        try { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) { false }
                    }
                } else {
                    val c = try { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Throwable) { false }
                    gesture = if (c) "无需手势" else tapByGesture(service, node)
                    c || (gesture.startsWith("手势(") && gesture.endsWith("=true"))
                }
                val how = if (clickable && gesture.startsWith("手势(") && gesture.endsWith("=true")) gesture else "ACTION_CLICK"
                if (clicked) {
                    try { node.recycle() } catch (_: Throwable) {}
                    return "点击($cls)=true($how, id=$viewId, clickable=$clickable, 来源=$source, " +
                        "聚焦=$focusPkg, 目标=${entry.pkg}, 候选=${candidates.size})"
                }
                val cleared = try { node.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS) } catch (_: Throwable) { false }
                val focused = try { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) } catch (_: Throwable) { false }
                try { node.recycle() } catch (_: Throwable) {}
                return "重聚焦($cls)=${cleared && focused}(clear=$cleared, focus=$focused, id=$viewId, " +
                    "clickable=$clickable, 来源=$source, $gesture, 聚焦=$focusPkg, 目标=${entry.pkg}, 候选=${candidates.size})"
            }
            return "聚焦窗口($focusPkg)无可用输入节点(候选=${candidates.size}, ${diagnostics.distinct().joinToString("; ")})"
        } finally {
            // 窗口根节点由 collectCandidates 获取，必须回收，避免每次按键泄漏窗口树引用
            candidates.forEach { try { it.root.recycle() } catch (_: Throwable) {} }
        }
    }

    private data class CandidateRoot(
        val root: AccessibilityNodeInfo,
        val pkg: String?,
        val focused: Boolean,
        val order: Int,
        val displayId: Int,
        val windowBounds: NodeBounds?,
        val occluded: List<NodeBounds>,
        val screen: NodeBounds?,
    )

    private fun rectToBounds(r: android.graphics.Rect): NodeBounds =
        NodeBounds(r.left, r.top, r.right, r.bottom)

    private fun boundsOf(window: AccessibilityWindowInfo): NodeBounds? = try {
        val r = android.graphics.Rect()
        window.getBoundsInScreen(r)
        if (r.isEmpty) null else rectToBounds(r)
    } catch (_: Throwable) {
        null
    }

    private fun screenBounds(context: Context): NodeBounds? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
            val b = wm?.currentWindowMetrics?.bounds ?: return null
            rectToBounds(b)
        } catch (_: Throwable) {
            null
        }
    }

    /** 收集 APPLICATION 窗口与活跃窗口根节点，委托 [InputWindowPolicy] 排序与限域 */
    private fun collectCandidates(service: AccessibilityService): List<CandidateRoot> {
        val entries = ArrayList<Pair<Int, CandidateRoot>>()
        val seen = HashSet<AccessibilityNodeInfo>()
        var order = 0
        val windows = try { service.windows } catch (_: Throwable) { null }.orEmpty()
        val screen = screenBounds(service.applicationContext)
        val focusDisplay = focusDisplayId(windows)
        val imeOccluded = windows
            .filter { try { it.type } catch (_: Throwable) { -1 } == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            .filter { focusDisplay == -1 || displayIdOf(it) == focusDisplay }
            .mapNotNull { boundsOf(it) }
        fun add(root: AccessibilityNodeInfo?, focused: Boolean, displayId: Int = -1, windowBounds: NodeBounds? = null) {
            if (root == null) return
            if (!seen.add(root)) {
                try { root.recycle() } catch (_: Throwable) {}
                return
            }
            val pkg = try { root.packageName?.toString() } catch (_: Throwable) { null }
            entries.add(order to CandidateRoot(root, pkg, focused, order, displayId, windowBounds, imeOccluded, screen))
            order++
        }
        for (w in windows) {
            if (try { w.type } catch (_: Throwable) { -1 } != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            add(
                try { w.root } catch (_: Throwable) { null },
                try { w.isFocused } catch (_: Throwable) { false },
                displayIdOf(w),
                boundsOf(w),
            )
        }
        val activeRoot = try { service.rootInActiveWindow } catch (_: Throwable) { null }
        val activePkg = try { activeRoot?.packageName?.toString() } catch (_: Throwable) { null }
        add(activeRoot, false)

        val policyInput = entries.map { (id, c) ->
            InputWindowPolicy.WindowEntry(
                id = id, pkg = c.pkg, focused = c.focused, order = c.order, displayId = c.displayId,
            )
        }
        val ranked = InputWindowPolicy.rank(policyInput, activePkg)
        val byId = entries.toMap()
        return ranked.mapNotNull { byId[it.id] }
    }

    /**
     * 在窗口树中取输入目标：绝不跨窗口/跨包名回退，保持 [InputWindowPolicy] 的聚焦范围约束。
     * 单窗口内由 [EditableNodePolicy] 排除被遮挡到窗口/屏幕/输入法区域之外的焦点节点，
     * 优先可见且可点击的输入框，解决 YOYO 全屏下「焦点节点被遮挡、手势打空」的问题。
     */
    private fun findEditableTarget(candidates: List<CandidateRoot>): Pair<AccessibilityNodeInfo, String>? {
        for (entry in candidates) {
            val found = pickEditableInRoot(entry)
            if (found != null) return found
        }
        return null
    }

    private fun pickEditableInRoot(entry: CandidateRoot): Pair<AccessibilityNodeInfo, String>? {
        val root = entry.root
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        val collected = ArrayList<Pair<AccessibilityNodeInfo, EditableCandidate>>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 400) {
            val node = queue.removeFirst()
            visited++
            val rect = android.graphics.Rect()
            val gotBounds = try { node.getBoundsInScreen(rect); !rect.isEmpty } catch (_: Throwable) { false }
            val usable = gotBounds && try {
                node.isEditable && node.isEnabled && node.isVisibleToUser
            } catch (_: Throwable) { false }
            if (usable) {
                val focused = try { node.isFocused } catch (_: Throwable) { false }
                val clickable = try { node.isClickable } catch (_: Throwable) { false }
                val label = try { node.viewIdResourceName ?: "" } catch (_: Throwable) { "" }
                val cand = EditableCandidate(
                    order = collected.size,
                    focused = focused,
                    clickable = clickable,
                    usable = true,
                    bounds = rectToBounds(rect),
                    label = label,
                )
                collected += node to cand
            }
            for (i in 0 until minOf(node.childCount, 60)) {
                try { node.getChild(i) } catch (_: Throwable) { null }?.let { queue.add(it) }
            }
        }
        val chosen = EditableNodePolicy.pick(
            collected.map { it.second },
            entry.windowBounds,
            entry.screen,
            entry.occluded,
        )
        val chosenNode = if (chosen == null) null
        else collected.firstOrNull { it.second === chosen }?.first
        if (chosenNode != null) {
            Log.i(TAG, "选点: 来源=${EditableNodePolicy.sourceOf(chosen!!)}, id=${chosen.label}, " +
                "clickable=${chosen.clickable}, focused=${chosen.focused}, " +
                "center=(${chosen.bounds.centerX},${chosen.bounds.centerY}), " +
                "win=${entry.windowBounds}, screen=${entry.screen}, 遮挡=${entry.occluded.size}, 候选=${collected.size}")
        }
        collected.forEach { (node, _) ->
            if (node !== chosenNode && node !== root) {
                try { node.recycle() } catch (_: Throwable) {}
            }
        }
        return if (chosenNode == null || chosen == null) null
        else chosenNode to EditableNodePolicy.sourceOf(chosen)
    }

    /** 向可编辑节点中心派发真实触摸手势（ACTION_CLICK 被目标 App 拒绝时的兜底） */
    private fun tapByGesture(service: AccessibilityService, node: AccessibilityNodeInfo): String {
        val bounds = android.graphics.Rect()
        val gotBounds = try { node.getBoundsInScreen(bounds); true } catch (_: Throwable) { false }
        if (!gotBounds || bounds.isEmpty) return "手势失败(无bounds)"
        val x = (bounds.left + bounds.right) / 2f
        val y = (bounds.top + bounds.bottom) / 2f
        val path = android.graphics.Path().apply { moveTo(x, y) }
        val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60)
        val gesture = android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build()
        val ok = try {
            service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    Log.i(TAG, "dispatchGesture 完成: success=true x=$x y=$y")
                }
                override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    Log.i(TAG, "dispatchGesture 取消: x=$x y=$y")
                }
            }, mainHandler)
        } catch (e: Throwable) {
            Log.w(TAG, "dispatchGesture 异常: ${e.message}")
            false
        }
        return "手势($x,$y)=$ok"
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
