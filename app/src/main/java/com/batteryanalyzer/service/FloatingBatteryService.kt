package com.batteryanalyzer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.batteryanalyzer.MainActivity
import com.batteryanalyzer.ble.BleManager
import com.batteryanalyzer.data.BatteryRepository
import com.batteryanalyzer.data.PreferencesManager
import com.batteryanalyzer.notification.BatteryNotificationManager
import com.batteryanalyzer.notification.DeviceIconProvider
import com.batteryanalyzer.notification.NotificationIdHelper
import com.batteryanalyzer.stylus.RemarkSyncManager
import com.batteryanalyzer.stylus.StylusUsageState
import com.batteryanalyzer.util.DeviceDisplayNames
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.firstOrNull
import kotlin.math.abs

/**
 * 悬浮窗电量显示服务
 * 支持自由拖动交互（已移除贴边吸附隐藏逻辑）
 * 适配 13.3 英寸及以上大尺寸平板
 */
class FloatingBatteryService : Service() {

    companion object {
        private const val TAG = "FloatingBatteryService"
        private const val CHANNEL_ID = "floating_battery"
        // NOTIFICATION_ID 已迁移至 NotificationIdHelper.floatingServiceId()
        private const val STATUS_BAR_OFFSET_DP = 60f    // 状态栏偏移(dp)
        /** 固定宽度：避免 WRAP_CONTENT 在软键盘弹出/应用内测量时被压成窄条导致名称截断 */
        private const val CARD_WIDTH_DP = 116f
        /** 长按关闭阈值：必须大于系统长按时间且要求零位移，避免拖动过程误关悬浮窗 */
        private const val LONG_PRESS_CLOSE_MS = 900L
        /** 轻触即移动：仅需极小位移消除手抖，避免旧版 8dp 阈值带来的拖拽发黏 */
        private const val DRAG_START_THRESHOLD_DP = 2f
    }

    // 窗口层级
    private val layoutType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private lateinit var windowManager: WindowManager
    private var rootContainer: LinearLayout? = null
    private var batteryText: TextView? = null
    private var deviceText: TextView? = null
    private var statusText: TextView? = null
    private lateinit var bleManager: BleManager
    private lateinit var prefs: PreferencesManager
    private lateinit var repo: BatteryRepository
    private lateinit var notificationManager: BatteryNotificationManager
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // 拖动状态
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var initialWindowX = 0
    private var initialWindowY = 0
    private var isDragging = false
    private var dragThresholdPx = 0f
    private var windowLayoutParams: WindowManager.LayoutParams? = null
    private var pendingX = 0
    private var pendingY = 0
    private var frameCallbackScheduled = false
    private val longPressRunnable = Runnable { closeFloatingWindow() }

    // 窗口添加状态（防止重复 addView）
    private var isWindowAdded = false

    // 屏幕尺寸
    private var screenWidth = 0
    private var screenHeight = 0
    private var density = 1f
    private var statusBarHeightPx = 0
    private var usableHeight = 0           // 可用高度（排除导航栏/状态栏）

    // 电量状态缓存（跨线程读写，需 @Volatile）
    @Volatile
    private var lastBatteryLevel = -1
    @Volatile
    private var lastIsCharging = false
    @Volatile
    private var lastSnapshotTime = 0L
    @Volatile
    private var lastUsageState: StylusUsageState? = null
    private var currentDeviceName = "未连接"
    private var currentDeviceId: Long = -1

    /** 备注更新广播接收器 */
    private var remarkReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = checkNotNull(getSystemService(WINDOW_SERVICE)) as WindowManager
        bleManager = BleManager.getInstance(this)
        prefs = PreferencesManager(this)
        repo = BatteryRepository(this)
        notificationManager = BatteryNotificationManager(this)

        // 监听设备备注变更（全局同步）
        remarkReceiver = RemarkSyncManager.register(this) { deviceId, _, displayName ->
            if (deviceId == currentDeviceId && displayName != currentDeviceName) {
                currentDeviceName = displayName
                deviceText?.post {
                    deviceText?.text = DeviceDisplayNames.compact(displayName)
                }
            }
        }

        density = resources.displayMetrics.density
        dragThresholdPx = DRAG_START_THRESHOLD_DP * density

        screenWidth = resources.displayMetrics.widthPixels
        screenHeight = resources.displayMetrics.heightPixels

        // 获取状态栏高度
        val resourceId = resources.getIdentifier("status_bar_height", "dimen", "android")
        statusBarHeightPx = if (resourceId > 0) resources.getDimensionPixelSize(resourceId) else 0
        if (statusBarHeightPx == 0) {
            statusBarHeightPx = (24 * density).toInt()
        }

        // 计算可用高度：屏幕高度减去底部导航栏估算
        // 大屏平板（13.3"+）通常有系统导航栏
        val navBarResId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val navBarHeight = if (navBarResId > 0) resources.getDimensionPixelSize(navBarResId) else 0
        usableHeight = screenHeight - navBarHeight
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!canShowOverlay()) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NotificationIdHelper.floatingServiceId(), createNotification())
        showFloatingWindow()
        startMonitoring()

        // 【省电优化 #2】悬浮窗是 UI 服务，被系统杀死后不应自动重启。
        // 用户可手动重新开启；BatteryMonitorService 的 START_STICKY 已保证数据不中断。
        return START_NOT_STICKY
    }

    private fun canShowOverlay(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else true
    }

    // ========================= 创建悬浮窗 =========================

    private fun showFloatingWindow() {
        if (isWindowAdded || rootContainer != null) return

        val pad = (10 * density).toInt()
        val statusOffsetPx = (STATUS_BAR_OFFSET_DP * density).toInt()
        val cardWidthPx = (CARD_WIDTH_DP * density).toInt()

        // === 内容卡片 (直接使用 LinearLayout 作为根容器) ===
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(Color.argb(230, 30, 30, 30))
                cornerRadius = (12 * density)
            }
        }

        // 设备名称：MATCH_PARENT + 省略号，保证任何测量环境下名称都不会被硬裁切
        deviceText = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            text = "---"
            textSize = 11f
            setTextColor(Color.argb(200, 255, 255, 255))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        rootContainer?.addView(deviceText)

        // 电量大字
        batteryText = TextView(this).apply {
            text = "--%"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        rootContainer?.addView(batteryText)

        // 状态文字
        statusText = TextView(this).apply {
            text = "未连接"
            textSize = 11f
            setTextColor(Color.argb(180, 255, 255, 255))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        rootContainer?.addView(statusText)

        // === 设置触摸监听 (自由拖动，无吸附) ===
        rootContainer?.setOnTouchListener { _, event -> handleTouch(event) }

        // === 窗口参数：固定宽度，高度自适应 ===
        val params = WindowManager.LayoutParams(
            cardWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth - pad - cardWidthPx  // 默认右上角
            y = statusOffsetPx
        }
        windowLayoutParams = params
        windowManager.addView(rootContainer, params)
        isWindowAdded = true
    }

    // ========================= 触摸交互（轻触移动 / 长按关闭）=========================

    private fun handleTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                windowLayoutParams?.let {
                    initialWindowX = it.x
                    initialWindowY = it.y
                }
                isDragging = false
                rootContainer?.removeCallbacks(longPressRunnable)
                rootContainer?.postDelayed(longPressRunnable, LONG_PRESS_CLOSE_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - initialTouchX
                val dy = event.rawY - initialTouchY

                if (!isDragging && (abs(dx) > dragThresholdPx || abs(dy) > dragThresholdPx)) {
                    isDragging = true
                    rootContainer?.removeCallbacks(longPressRunnable)
                }

                if (isDragging) {
                    scheduleWindowPosition(initialWindowX + dx.toInt(), initialWindowY + dy.toInt())
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                rootContainer?.removeCallbacks(longPressRunnable)
                isDragging = false
                return true
            }
        }
        return false
    }

    /** 同一帧内多次 MOVE 只保留最后一次坐标，避免高频 updateViewLayout 阻塞主线程 */
    private fun scheduleWindowPosition(x: Int, y: Int) {
        pendingX = x
        pendingY = y
        if (frameCallbackScheduled) return
        frameCallbackScheduled = true
        Choreographer.getInstance().postFrameCallback {
            frameCallbackScheduled = false
            if (isWindowAdded) updateWindowPosition(pendingX, pendingY)
        }
    }

    private fun closeFloatingWindow() {
        Log.i(TAG, "长按关闭悬浮窗")
        scope.launch { prefs.setFloatingWindowEnabled(false) }
        stopSelf()
    }

    /**
     * 更新窗口位置，保持整个悬浮窗始终可见，避免 FLAG_LAYOUT_NO_LIMITS 引起的系统栏重排。
     */
    private fun updateWindowPosition(x: Int, y: Int) {
        val container = rootContainer ?: return
        val params = windowLayoutParams ?: return
        val actualWidth = if (params.width > 0) params.width
                          else if (container.width > 0) container.width else (CARD_WIDTH_DP * density).toInt()
        val actualHeight = if (container.height > 0) container.height else (50 * density).toInt()

        val maxX = (screenWidth - actualWidth).coerceAtLeast(0)
        val maxY = (usableHeight - actualHeight).coerceAtLeast(0)
        val minY = statusBarHeightPx.coerceAtMost(maxY)
        params.x = x.coerceIn(0, maxX)
        params.y = y.coerceIn(minY, maxY)

        try {
            windowManager.updateViewLayout(container, params)
        } catch (e: Exception) {
            Log.w(TAG, "更新悬浮窗位置失败", e)
        }
    }

    // ========================= 电量监控 =========================

    private fun startMonitoring() {

        // 主数据源：从 BatteryMonitorService 共享快照获取
        scope.launch {
            BatteryMonitorService.batterySnapshot.collect { snapshot ->
                if (snapshot.level in 0..100) {
                    lastSnapshotTime = System.currentTimeMillis()
                    val name = snapshot.deviceName.ifBlank { currentDeviceName }
                    if (snapshot.deviceId > 0) {
                        if (currentDeviceId <= 0) {
                            // 首次获取到有效设备 ID 时加载该设备阈值
                            notificationManager.refreshSettings(snapshot.deviceId)
                        }
                        currentDeviceId = snapshot.deviceId
                    }
                    // 名称或使用状态变化（电量相同）也必须刷新，否则悬浮窗残留旧名称/状态
                    if (snapshot.level != lastBatteryLevel ||
                        snapshot.isCharging != lastIsCharging ||
                        name != currentDeviceName ||
                        snapshot.usageState != lastUsageState
                    ) {
                        currentDeviceName = name
                        withContext(Dispatchers.Main) {
                            updateFloatingView(currentDeviceName, snapshot.level, snapshot.isCharging)
                        }
                        lastBatteryLevel = snapshot.level
                        lastIsCharging = snapshot.isCharging
                        lastUsageState = snapshot.usageState
                    }
                }
            }
        }

        // 【省电优化 #7】仅在快照超过 10 分钟无更新时才走 DB 兜底
        // BLE 连接正常时快照每秒更新，快照超时 = BLE 已断开
        scope.launch {
            while (isActive) {
                try {
                    if (System.currentTimeMillis() - lastSnapshotTime > 600_000) {
                        // 快照 10 分钟未更新 → BLE 已断开，DB 兜底
                        val deviceId = prefs.selectedDeviceId.firstOrNull() ?: -1L
                        val device = if (deviceId > 0) repo.getDeviceById(deviceId) else repo.getConnectedDevice()
                        if (device != null) {
                            // 确保该设备的阈值已加载到通知管理器（修复阈值Bug）
                            notificationManager.refreshSettings(device.id)
                            currentDeviceId = device.id

                            val latestRecord = repo.getLatestRecord(device.id)
                            val level = latestRecord?.batteryLevel ?: -1
                            val isCharging = latestRecord?.isCharging ?: false
                            val displayName = device.displayName // 使用备注名
                            if (level != lastBatteryLevel || isCharging != lastIsCharging ||
                                currentDeviceName != displayName
                            ) {
                                withContext(Dispatchers.Main) {
                                    updateFloatingView(displayName, level, isCharging)
                                }
                                lastBatteryLevel = level
                                lastIsCharging = isCharging
                                currentDeviceName = displayName
                            }
                        } else {
                            withContext(Dispatchers.Main) { updateFloatingView("未连接", -1, false) }
                        }
                    }
                } catch (_: Exception) {}
                delay(600_000)  // 10 分钟轮询间隔，进一步降低 CPU 唤醒频率
            }
        }
    }

    private suspend fun updateFloatingView(deviceName: String, level: Int, isCharging: Boolean) {
        deviceText?.text = DeviceDisplayNames.compact(deviceName)

        batteryText?.text = if (level >= 0) "$level%" else "--"
        batteryText?.setTextColor(
            when {
                level < 0 -> Color.argb(255, 158, 158, 158)
                isCharging -> Color.argb(255, 76, 175, 80)
                level <= 10 -> Color.argb(255, 244, 67, 54)
                level <= 40 -> Color.argb(255, 255, 152, 0)
                else -> Color.argb(255, 76, 175, 80)
            }
        )

        val usage = BatteryMonitorService.batterySnapshot.value.usageState
        val thresholdStatus = notificationManager.getThresholdStatusText(level, isCharging, currentDeviceId)
        statusText?.text = thresholdStatus ?: when (usage) {
            StylusUsageState.CHARGING -> "⚡ 充电中"
            StylusUsageState.IDLE -> "待机中"
            StylusUsageState.DISCONNECTED -> "未连接"
            else -> when {
                level < 0 -> "未连接"
                isCharging -> "⚡ 充电中"
                level <= 10 -> "极低电量"
                level <= 40 -> "电量不足"
                else -> "电量充足"
            }
        }

        statusText?.setTextColor(
            if (thresholdStatus != null)
                Color.argb(255, 255, 167, 38)
            else
                Color.argb(180, 255, 255, 255)
        )
    }

    // ========================= 通知 =========================

    private fun createNotification(): Notification {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "悬浮窗监控",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "悬浮窗电量显示后台服务"
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val largeIcon = DeviceIconProvider.getDefaultIconBitmap(this)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("电量悬浮窗")
            .setContentText("正在监控设备电量")
            .setSmallIcon(com.batteryanalyzer.R.drawable.ic_stat_battery)
            .setLargeIcon(largeIcon)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        rootContainer?.removeCallbacks(longPressRunnable)
        scope.cancel()
        RemarkSyncManager.unregister(this, remarkReceiver)
        remarkReceiver = null
        isWindowAdded = false
        try {
            rootContainer?.let { windowManager.removeView(it) }
        } catch (_: Exception) {}
        rootContainer = null
        batteryText = null
        deviceText = null
        statusText = null
        windowLayoutParams = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
