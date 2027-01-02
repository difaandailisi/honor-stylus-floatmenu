package com.batteryanalyzer.keymap

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.batteryanalyzer.model.DeviceKeyMapping

/**
 * 键值映射无障碍服务 v6.4
 *
 * 两大模式：
 * 1. 学习模式 — 拦截所有按键，根据 [KeyMappingManager.learnTarget] 学习原始键值或目标键值
 * 2. 映射模式 — 遍历当前设备所有已启用映射，匹配源键值后注入对应目标键值
 *
 * v6.0: 支持一设备多条映射规则，通过 [KeyMappingManager.getEnabledMappings] 遍历匹配。
 * v6.12: 键值命名空间隔离 — 源键经由 [KeyMappingManager.matchesSourceKey] 按 Android KeyEvent /
 *        Linux evdev 空间显式匹配，不再用裸 scanCode 兜底，避免 745–763 等 OEM 键码失效或误命中。
 *
 * 用户必须在「设置 → 无障碍」中手动开启此服务。
 */
class KeyMappingService : AccessibilityService() {

    companion object {
        private const val TAG = "KeyMappingService"

        @Volatile
        var isRunning = false
            private set

        @Volatile
        private var instance: KeyMappingService? = null

        /** 当前无障碍可见的前台应用包名；服务未运行时返回 null，由调用方降级到 Shizuku */
        fun currentForegroundPackage(): String? = try {
            instance?.rootInActiveWindow?.packageName?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 不使用窗口事件
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val scanCode = event.scanCode
        val action = event.action

        // v6.5: 诊断日志 — 同时记录 keyCode 和 scanCode，用于排查 Linux/Android 键值翻译
        Log.d(TAG, "onKeyEvent: keyCode=$keyCode, scanCode=$scanCode, action=$action, deviceId=${event.deviceId}, source=${event.source}")

        // v6.5: 日志文件 — 记录每一个到达无障碍服务的按键事件 (诊断760被拦截的关键入口)
        KeyMappingLogger.logKeyEventReceived(
            keyCode = keyCode, scanCode = scanCode, action = action,
            eventDeviceId = event.deviceId, eventSource = event.source,
            accessibilityRunning = isRunning,
            shizukuGranted = KeyMappingManager.shizukuPermissionGranted.value,
        )

        // 仅处理 DOWN 事件，忽略 UP 和 FLAG_CANCELED
        if (action != KeyEvent.ACTION_DOWN) return false

        // 获取当前设备信息用于日志
        val deviceId = KeyMappingManager.currentDeviceId.value
        val devName = resolveDeviceName(deviceId)
        val devType = resolveDeviceType(deviceId)
        val devIdentifier = resolveDeviceIdentifier(deviceId)

        // ====== 模式 1: 学习模式 ======
        if (KeyMappingManager.learnModeActive.value) {
            Log.d(TAG, "学习模式捕获键值: keyCode=$keyCode, scanCode=$scanCode, target=${KeyMappingManager.learnTarget.value.name}")

            // v6.5: 日志文件 — 学习模式捕获
            KeyMappingLogger.logLearnCapture(
                keyCode = keyCode, scanCode = scanCode,
                learnTarget = KeyMappingManager.learnTarget.value,
                mappingId = KeyMappingManager.currentEditingMappingId.value,
                deviceId = deviceId, deviceName = devName,
                deviceType = devType, deviceIdentifier = devIdentifier,
                accessibilityRunning = isRunning,
                shizukuGranted = KeyMappingManager.shizukuPermissionGranted.value,
                isKnownKey = KeyMappingManager.isKnownKeyCode(keyCode),
            )

            // v6.4: 学习模式同时传递 keyCode 和 scanCode，让 Manager 建立双向映射
            KeyMappingManager.onKeyDetected(keyCode, scanCode)

            // 学习模式下吞掉事件，避免触发系统默认行为
            return true
        }

        // ====== 模式 2: 映射模式 — 命名空间安全匹配 ======
        // 关键修复: 不再用裸 `keyCode == code || scanCode == code` 比较，
        // 避免 Android KeyEvent 760 与 Linux evdev 760 数值巧合误命中，
        // 并让荣耀 OEM 键码（745–763）按 Android KeyEvent 空间正确匹配。
        val enabledMappings = KeyMappingManager.getEnabledMappings()
        if (enabledMappings.isEmpty()) {
            // v6.5: 日志文件 — 无活跃映射规则
            KeyMappingLogger.logMappingNoMatch(
                keyCode = keyCode, scanCode = scanCode,
                activeMappingCount = 0,
                accessibilityRunning = isRunning,
                deviceId = deviceId,
            )
            return false
        }

        var anyMatched = false
        for (mapping in enabledMappings) {
            val code = mapping.sourceKeyCode
            if (code <= 0) continue

            val matched = KeyMappingManager.matchesSourceKey(code, keyCode, scanCode)

            if (matched) {
                anyMatched = true
                val matchType = if (keyCode == code) "keyCode精确匹配" else "跨命名空间映射匹配"
                Log.d(TAG, "映射命中($matchType): keyCode=$keyCode, scanCode=$scanCode → target=${mapping.targetKeyCode} (mappingId=${mapping.id})")

                // v6.5: 日志文件 — 映射命中
                KeyMappingLogger.logMappingMatch(
                    sourceKeyCode = mapping.sourceKeyCode, targetKeyCode = mapping.targetKeyCode,
                    scanCode = scanCode, matchedKeyCode = if (keyCode == code) keyCode else scanCode,
                    matchType = matchType, mappingId = mapping.id,
                    deviceId = deviceId, deviceName = devName,
                    deviceType = devType, deviceIdentifier = devIdentifier,
                    accessibilityRunning = isRunning,
                    shizukuGranted = KeyMappingManager.shizukuPermissionGranted.value,
                    activeMappingCount = enabledMappings.size,
                )

                // 动作分发：软键盘 toggle（仅在实体/蓝牙键盘连接时生效）
                // 该动作由 SoftKeyboardToggle 的收敛窗口统一防连按，跳过 300ms 通用防抖，
                // 否则「按一次打开、再按一次关闭」的第二次按键会被通用防抖吞掉。
                if (mapping.actionType == DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD) {
                    val physicalKeyboard = SoftKeyboardHelper.hasPhysicalKeyboard(applicationContext)
                    if (!physicalKeyboard) {
                        Log.i(TAG, "软键盘动作已跳过：未连接实体/蓝牙键盘（放行原键）")
                        return false
                    }
                    val result = SoftKeyboardHelper.toggleFromAccessibility(this)
                    Log.i(TAG, "映射命中→软键盘切换(实体键盘=$physicalKeyboard): $result")
                    // 只读诊断：记录系统 IME 跟踪的真实 SHOW 结果，不改变弹窗动作
                    ImeDiagnostic.scheduleAfterToggle()
                    return true
                }

                // 防抖（按源键隔离，不同键连按不互相吞掉）
                if (KeyMappingManager.shouldDebounce(mapping.sourceKeyCode)) {
                    Log.d(TAG, "防抖拦截")
                    KeyMappingLogger.logDebounceBlocked(
                        keyCode = keyCode, mappingId = mapping.id,
                        deviceId = deviceId, deviceName = devName,
                    )
                    return true
                }

                // 注入对应的目标键值
                KeyMappingManager.injectTargetKey(mapping.targetKeyCode)

                // return true = 拦截原键值行为
                return true
            }
        }

        // v6.5: 日志文件 — 未匹配到任何规则
        if (!anyMatched) {
            KeyMappingLogger.logMappingNoMatch(
                keyCode = keyCode, scanCode = scanCode,
                activeMappingCount = enabledMappings.size,
                accessibilityRunning = isRunning,
                deviceId = deviceId,
            )
        }

        return false // 放行其他键值
    }

    // v6.5: 辅助方法 — 从 KeyMappingManager 获取设备信息用于日志
    private fun resolveDeviceName(deviceId: Long): String {
        // 通过全局字段获取 (简化实现，完整设备名由 Screen 端注入)
        return KeyMappingLogger.deviceNameOverride ?: "设备#$deviceId"
    }

    private fun resolveDeviceType(deviceId: Long): String {
        return KeyMappingLogger.deviceTypeOverride ?: ""
    }

    private fun resolveDeviceIdentifier(deviceId: Long): String {
        return KeyMappingLogger.deviceIdentifierOverride ?: ""
    }

    override fun onInterrupt() {
        Log.w(TAG, "无障碍服务被中断")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // 服务可能早于 Activity 启动；先确保全设备映射规则已初始化，再处理按键
        KeyMappingManager.init(applicationContext)
        isRunning = true
        instance = this
        KeyMappingManager.accessibilityService = this
        KeyMappingManager.onAccessibilityServiceStateChanged(true)
        KeyMappingManager.refreshInjectionMethodPublic()
        KeyMappingLogger.logServiceState(connected = true)
        Log.i(TAG, "键值映射服务已启动")

        // 硬件按键过滤由 accessibility_service_config.xml 的
        // canRequestFilterKeyEvents="true" + flagRequestFilterKeyEvents 在连接时生效。
        // AccessibilityService 没有 requestFilterKeyEvents() 方法，旧版反射调用纯属无效噪音。
        val filterFlag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        val enabled = serviceInfo?.flags?.and(filterFlag) == filterFlag
        Log.i(TAG, "按键过滤标志: $enabled (SDK=${Build.VERSION.SDK_INT})")

        // canPerformGestures 是 capability 而非 flag；ACTION_CLICK 被拒绝时需 dispatchGesture 兜底
        val cap = android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES
        Log.i(TAG, "手势能力: ${serviceInfo?.capabilities?.and(cap) == cap} (caps=${serviceInfo?.capabilities})")
    }

    override fun onDestroy() {
        KeyMappingManager.accessibilityService = null
        KeyMappingManager.onAccessibilityServiceStateChanged(false)
        KeyMappingManager.refreshInjectionMethodPublic()
        KeyMappingManager.stopLearnMode()
        KeyMappingLogger.logServiceState(connected = false)
        isRunning = false
        instance = null
        super.onDestroy()
        Log.i(TAG, "键值映射服务已停止")
    }
}
