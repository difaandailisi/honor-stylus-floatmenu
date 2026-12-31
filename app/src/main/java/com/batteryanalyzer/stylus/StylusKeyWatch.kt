package com.batteryanalyzer.stylus

import android.content.Context
import android.util.Log
import com.batteryanalyzer.keymap.EvdevStream
import com.batteryanalyzer.keymap.KeyCodeResolver
import com.batteryanalyzer.keymap.KeyMappingManager
import com.batteryanalyzer.util.ForegroundPackageResolver
import com.batteryanalyzer.util.StylusAppExclusion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.lang.reflect.Method

/**
 * 真笔键值监听：按用户选定的手势（双击 / 单击）切换悬浮菜单。
 *
 * 设计要点：
 * - 无障碍层收不到 OEM 键（755 在 InputDispatcher 被系统消费），故走 evdev `getevent -t` 原始流；
 * - 笔身按键在 evdev 层只有唯一键码 evdev 240（Android 755）；单击/双击/长按全部由纯 JVM
 *   状态机 [StylusGestureDetector] 在 240 的 DOWN/UP 时间序列上聚合，不再依赖 331；
 * - 与 `honor_keymapd` 的 EVIOCGRAB 互斥：启动前先释放守护进程并等待 grab 真正松开；
 * - 底层启动统一复用 [EvdevStream]：自动剔除打不开的 event 节点并携带原始 stderr 报错；
 * - 触发前用 [RealPenResolver] 单一事实源门控「只有真笔连接时才允许」；
 * - UI 的 `Switch` 是受控组件，因此 [_active] 必须在 `start()` 调用线程同步置位。
 */
object StylusKeyWatch {

    private const val TAG = "StylusKeyWatch"
    private const val TICK_INTERVAL_MS = 100L

    private val _active = MutableStateFlow(false)
    val active = _active.asStateFlow()

    /** 最近一次启动/运行失败原因，供 UI 固定展示 */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError = _lastError.asStateFlow()

    /** 最近捕获的笔身原始事件，供 UI 实时核对真机到底发了什么（最多 6 条） */
    private val _recentEvents = MutableStateFlow<List<String>>(emptyList())
    val recentEvents = _recentEvents.asStateFlow()
    private const val MAX_RECENT_EVENTS = 6

    private val detector = StylusGestureDetector()

    /** 前台应用屏蔽名单，由设置页写入并实时同步，避免手势热路径读 DataStore */
    @Volatile
    private var blockedPackages: Set<String> = emptySet()

    fun setBlockedPackages(packages: Set<String>) {
        blockedPackages = StylusAppExclusion.sanitize(packages)
    }

    /** 启动线程写入、UI 线程 stop() 读取，必须 volatile 保证中断时可见 */
    @Volatile
    private var process: Process? = null
    private var thread: Thread? = null
    private var tickThread: Thread? = null

    fun setGesture(gesture: StylusTriggerGesture) = detector.setGesture(gesture)

    fun start(context: Context, gesture: StylusTriggerGesture, onStatus: (String) -> Unit) {
        if (_active.value) {
            detector.setGesture(gesture)
            post(onStatus, "已切换触发手势：${gesture.title}")
            return
        }
        val appCtx = context.applicationContext
        _lastError.value = null
        _recentEvents.value = emptyList()
        detector.setGesture(gesture)
        // ★ 受控 Switch 必须在点击所在的调用线程同步置位
        _active.value = true
        post(onStatus, "正在启动底层监听（${gesture.title}）…")

        val t = Thread {
            var failReason: String? = null
            try {
                val newProcess = shizukuNewProcess()
                if (newProcess == null) {
                    failReason = "Shizuku 未授权或不可用，无法启动底层 getevent 监听"
                } else {
                    // ★ 与自学习同源的 evdev 互斥处理：先释放 grab，并等进程真正退出
                    val released = KeyMappingManager.releaseEvdevDaemonIfRunning()
                    if (released) Log.i(TAG, "已释放 honor_keymapd 的 EVIOCGRAB")

                    val started = EvdevStream.start(newProcess)
                    process = started.process
                    post(onStatus, "已监听真笔${gesture.title}切换悬浮菜单（${started.deviceCount} 个节点）")

                    val parser = KeyCodeResolver.GeteventLineParser()
                    try {
                        while (_active.value) {
                            val line = started.stdout.readLine() ?: break
                            val raw = parser.parse(line) ?: continue
                            val code = raw.evdevCode ?: continue
                            // 笔身唯一键源为 evdev 240（Android 755）；DOWN/UP 都要参与手势聚合
                            if (code != StylusGestureDetector.EVDEV_STYLUS_DOUBLE_CLICK) continue
                            recordEvent(code, raw.isDown)
                            val hit = detector.onKey(code, raw.isDown, System.currentTimeMillis())
                                ?: continue
                            handleGesture(hit, appCtx, onStatus)
                        }
                    } finally {
                        try { started.stdout.close() } catch (_: Exception) {}
                    }
                    // stdout 读到 EOF 才代表进程确已退出 → 给出可诊断原因（含原始 stderr）
                    if (_active.value) failReason = started.exitReason()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "真笔键值监听异常: ${t.message}", t)
                failReason = t.message ?: "真笔键值监听异常"
            } finally {
                if (failReason != null) {
                    // ★ 失败时明确回弹开关并把原因固定在卡片上
                    stop()
                    _lastError.value = failReason
                    post(onStatus, failReason)
                }
            }
        }
        t.isDaemon = true
        t.name = "stylus-key-watch"
        thread = t

        // 长按阈值与单击确认窗口不能依赖 getevent 行到达节奏，独立低频 tick（100ms）
        val ticker = Thread {
            while (_active.value) {
                try {
                    Thread.sleep(TICK_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
                val hit = detector.onTick(System.currentTimeMillis()) ?: continue
                handleGesture(hit, appCtx, onStatus)
            }
        }
        ticker.isDaemon = true
        ticker.name = "stylus-gesture-tick"
        tickThread = ticker

        t.start()
        ticker.start()
    }

    private fun recordEvent(code: Int, isDown: Boolean) {
        val stamp = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)
            .format(java.util.Date())
        val text = "$stamp  evdev $code ${if (isDown) "DOWN" else "UP"}"
        _recentEvents.value = (_recentEvents.value + text).takeLast(MAX_RECENT_EVENTS)
    }

    private fun handleGesture(
        gesture: StylusTriggerGesture,
        appCtx: Context,
        onStatus: (String) -> Unit
    ) {
        val env = StylusEnvDetector.detect(appCtx, StylusSimulator.connForged.value)
        if (!env.hasRealPen) {
            Log.d(TAG, "收到 ${gesture.title} 但未连接真笔，已忽略")
            return
        }
        // 用户屏蔽名单优先：命中时只记录并放行，不调用 toggleMenu，
        // 也不停止监听（切到其他应用后仍须正常生效）。
        if (blockedPackages.isNotEmpty()) {
            val fg = try {
                ForegroundPackageResolver.resolve()
            } catch (t: Throwable) {
                Log.w(TAG, "前台应用解析失败: ${t.message}")
                null
            }
            if (StylusAppExclusion.isBlocked(fg, blockedPackages)) {
                Log.d(TAG, "收到 ${gesture.title} 但前台 $fg 在屏蔽列表，已忽略")
                post(onStatus, "已屏蔽：$fg 在前台，未切换悬浮菜单（${gesture.title}）")
                return
            }
        }
        val msg = StylusSimulator.toggleMenu(appCtx)
        post(onStatus, "$msg（${gesture.title}）")
    }

    fun stop() {
        _active.value = false
        _lastError.value = null
        detector.reset()
        EvdevStream.destroyQuietly(process)
        process = null
        thread?.interrupt()
        thread = null
        tickThread?.interrupt()
        tickThread = null
    }

    /** Shizuku 13.x 反射 newProcess（与 KeyMappingManager 保持一致） */
    private fun shizukuNewProcess(): Method? = try {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        method
    } catch (t: Throwable) {
        Log.w(TAG, "Shizuku newProcess 反射失败: ${t.message}")
        null
    }

    private fun post(onStatus: (String) -> Unit, msg: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post { onStatus(msg) }
    }
}
