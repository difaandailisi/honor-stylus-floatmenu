package com.batteryanalyzer.keymap

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import com.batteryanalyzer.data.BatteryRepository
import com.batteryanalyzer.data.PreferencesManager
import com.batteryanalyzer.model.CustomKeyCode
import com.batteryanalyzer.model.DeviceKeyMapping
import com.batteryanalyzer.util.KeyCodeInputParser
import com.batteryanalyzer.util.KeyMappingGate
import com.batteryanalyzer.util.SoftKeyboardRuleMigration
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 键值映射管理器 v6.4
 *
 * 核心改进：
 * 1. 每设备独立映射（通过 deviceId 区分）
 * 2. 双学习模式（原始键值 / 目标键值分别学习）
 * 3. 动态键值字典扩展（自定义键值入库 global）
 * 4. 启用锁定（启用后防误触修改）
 * 5. 三层注入管道：Shizuku → AccessibilityService GlobalAction → Shell
 * 6. v6.4: Linux→Android 键值反向解析 (.kl 文件) + scanCode 兜底匹配
 */
object KeyMappingManager {

    private const val TAG = "KeyMappingManager"
    private const val PREFS_NAME = "key_mapping_prefs"
    private const val KEY_LAST_DETECTED = "last_detected_code"
    private const val DEBOUNCE_MS = KeyDebounce.DEFAULT_WINDOW_MS
    private val keyDebounce = KeyDebounce(DEBOUNCE_MS)

    // ============ 注入方法枚举 ============

    enum class InjectionMethod(val label: String, val description: String) {
        SHIZUKU("Shizuku", "通过 Shizuku 服务执行 input keyevent，兼容所有键值"),
        ACCESSIBILITY("无障碍服务", "通过无障碍服务全局操作，仅支持返回/主页/最近任务等"),
        SHELL("Shell", "通过 shell 命令注入，需要 ADB/root 权限"),
        NONE("不可用", "当前无可用注入方式，请安装 Shizuku 或连接 ADB")
    }

    /** 学习目标类型 */
    enum class LearnTarget { SOURCE, TARGET }

    // ============ 三层键值字典 (内置) ============

    private val androidKeyCodes = mapOf(
        "KEYCODE_BACK" to 4, "KEYCODE_HOME" to 3, "KEYCODE_MENU" to 82,
        "KEYCODE_CALL" to 5, "KEYCODE_ENDCALL" to 6,
        "KEYCODE_VOLUME_UP" to 24, "KEYCODE_VOLUME_DOWN" to 25, "KEYCODE_VOLUME_MUTE" to 164,
        "KEYCODE_POWER" to 26, "KEYCODE_CAMERA" to 27, "KEYCODE_FOCUS" to 80,
        "KEYCODE_SEARCH" to 84, "KEYCODE_APP_SWITCH" to 187, "KEYCODE_NOTIFICATION" to 83,
        "KEYCODE_MEDIA_PLAY_PAUSE" to 85, "KEYCODE_MEDIA_STOP" to 86,
        "KEYCODE_MEDIA_NEXT" to 87, "KEYCODE_MEDIA_PREVIOUS" to 88,
        "KEYCODE_MEDIA_REWIND" to 89, "KEYCODE_MEDIA_FAST_FORWARD" to 90,
        "KEYCODE_MUTE" to 91, "KEYCODE_WINDOW" to 171,
        "KEYCODE_SLEEP" to 223, "KEYCODE_WAKEUP" to 224, "KEYCODE_FLASHLIGHT" to 265,
        "KEYCODE_SYSRQ" to 120,
        "KEYCODE_STYLUS_BUTTON_PRIMARY" to 308, "KEYCODE_STYLUS_BUTTON_SECONDARY" to 309,
        "KEYCODE_STYLUS_BUTTON_TERTIARY" to 310, "KEYCODE_STYLUS_BUTTON_TAIL" to 311,
        "KEYCODE_DPAD_UP" to 19, "KEYCODE_DPAD_DOWN" to 20,
        "KEYCODE_DPAD_LEFT" to 21, "KEYCODE_DPAD_RIGHT" to 22, "KEYCODE_DPAD_CENTER" to 23,
        "KEYCODE_ESCAPE" to 111, "KEYCODE_ENTER" to 66, "KEYCODE_DEL" to 67,
        "KEYCODE_TAB" to 61, "KEYCODE_SPACE" to 62,
        "KEYCODE_PAGE_UP" to 92, "KEYCODE_PAGE_DOWN" to 93,
        "KEYCODE_SCREENSHOT" to 318, "KEYCODE_BRIGHTNESS_UP" to 221, "KEYCODE_BRIGHTNESS_DOWN" to 220,
        // 扩展：英文特殊标点符号和数字
        "KEYCODE_0" to 7, "KEYCODE_1" to 8, "KEYCODE_2" to 9, "KEYCODE_3" to 10, "KEYCODE_4" to 11,
        "KEYCODE_5" to 12, "KEYCODE_6" to 13, "KEYCODE_7" to 14, "KEYCODE_8" to 15, "KEYCODE_9" to 16,
        "KEYCODE_A" to 29, "KEYCODE_B" to 30, "KEYCODE_C" to 31, "KEYCODE_D" to 32,
        "KEYCODE_E" to 33, "KEYCODE_F" to 34, "KEYCODE_G" to 35, "KEYCODE_H" to 36,
        "KEYCODE_I" to 37, "KEYCODE_J" to 38, "KEYCODE_K" to 39, "KEYCODE_L" to 40,
        "KEYCODE_M" to 41, "KEYCODE_N" to 42, "KEYCODE_O" to 43, "KEYCODE_P" to 44,
        "KEYCODE_Q" to 45, "KEYCODE_R" to 46, "KEYCODE_S" to 47, "KEYCODE_T" to 48,
        "KEYCODE_U" to 49, "KEYCODE_V" to 50, "KEYCODE_W" to 51, "KEYCODE_X" to 52,
        "KEYCODE_Y" to 53, "KEYCODE_Z" to 54,
        "KEYCODE_COMMA" to 55, "KEYCODE_PERIOD" to 56, "KEYCODE_SLASH" to 76,
        "KEYCODE_SEMICOLON" to 74, "KEYCODE_APOSTROPHE" to 75,
        "KEYCODE_LEFT_BRACKET" to 71, "KEYCODE_RIGHT_BRACKET" to 72,
        "KEYCODE_MINUS" to 69, "KEYCODE_EQUALS" to 70, "KEYCODE_GRAVE" to 68,
        "KEYCODE_AT" to 77, "KEYCODE_POUND" to 18, "KEYCODE_STAR" to 17,
        "KEYCODE_PLUS" to 81, "KEYCODE_NUM" to 78, "KEYCODE_NUMPAD_0" to 144,
        "KEYCODE_NUMPAD_1" to 145, "KEYCODE_NUMPAD_2" to 146, "KEYCODE_NUMPAD_3" to 147,
        "KEYCODE_NUMPAD_4" to 148, "KEYCODE_NUMPAD_5" to 149, "KEYCODE_NUMPAD_6" to 150,
        "KEYCODE_NUMPAD_7" to 151, "KEYCODE_NUMPAD_8" to 152, "KEYCODE_NUMPAD_9" to 153,
        "KEYCODE_NUMPAD_DOT" to 158, "KEYCODE_NUMPAD_ADD" to 157, "KEYCODE_NUMPAD_SUBTRACT" to 156,
        "KEYCODE_NUMPAD_MULTIPLY" to 155, "KEYCODE_NUMPAD_DIVIDE" to 154,
        "KEYCODE_NUMPAD_ENTER" to 160, "KEYCODE_NUMPAD_EQUALS" to 161,
        "KEYCODE_INSERT" to 124, "KEYCODE_FORWARD_DEL" to 112,
        "KEYCODE_NUM_LOCK" to 143, "KEYCODE_SCROLL_LOCK" to 116,
        "KEYCODE_CAPS_LOCK" to 115, "KEYCODE_BREAK" to 121,
        "KEYCODE_MOVE_HOME" to 122, "KEYCODE_MOVE_END" to 123,
        "KEYCODE_CTRL_LEFT" to 113, "KEYCODE_CTRL_RIGHT" to 114,
        "KEYCODE_SHIFT_LEFT" to 59, "KEYCODE_SHIFT_RIGHT" to 60,
        "KEYCODE_ALT_LEFT" to 57, "KEYCODE_ALT_RIGHT" to 58,
        "KEYCODE_META_LEFT" to 117, "KEYCODE_META_RIGHT" to 118,
        "KEYCODE_F1" to 131, "KEYCODE_F2" to 132, "KEYCODE_F3" to 133, "KEYCODE_F4" to 134,
        "KEYCODE_F5" to 135, "KEYCODE_F6" to 136, "KEYCODE_F7" to 137, "KEYCODE_F8" to 138,
        "KEYCODE_F9" to 139, "KEYCODE_F10" to 140, "KEYCODE_F11" to 141, "KEYCODE_F12" to 142,
        // 荣耀 MagicOS 扩展 Android KeyEvent 常量（由设备 framework.jar 定义，超出 AOSP 0..288）
        "KEYCODE_VOICE_INPUT" to 745, "KEYCODE_MIC_MUTE" to 758,
        "KEYCODE_CAMERA_FRONT" to 759, "KEYCODE_HONOR_SEARCH" to 760,
        "KEYCODE_NOTEPAD" to 761, "KEYCODE_APP1" to 762, "KEYCODE_APP2" to 763,
    )

    private val aliases = mapOf(
        "BACK" to 4, "HOME" to 3, "MENU" to 82, "SEARCH" to 84,
        "VOLUME_UP" to 24, "VOLUME_DOWN" to 25, "POWER" to 26, "CAMERA" to 27,
        "SLEEP" to 223, "WAKEUP" to 224, "FLASHLIGHT" to 265,
        "PLAY_PAUSE" to 85, "MEDIA_NEXT" to 87, "MEDIA_PREVIOUS" to 88,
        "MUTE" to 91, "APP_SWITCH" to 187, "NOTIFICATION" to 83,
        "STYLUS" to 308, "STYLUS2" to 309,
    )

    /** 仅包含 Android KeyEvent 命名空间（含运行时反射出的 OEM 扩展），不含 Linux evdev 码 */
    private val allNamesToCode = mutableMapOf<String, Int>().apply {
        androidKeyCodes.forEach { (k, v) -> put(k.uppercase(), v); put(k, v) }
        aliases.forEach { (k, v) -> put(k.uppercase(), v); put(k, v) }
        put("VOLUME+", 24); put("VOLUME-", 25)
        put("STYLUS_BUTTON", 308); put("STYLUS_BUTTON_PRIMARY", 308)
    }

    private val allCodesToName = mutableMapOf<Int, String>().apply {
        androidKeyCodes.forEach { (k, v) -> put(v, k) }
    }

    /** 运行时从设备 framework 的 KeyEvent 类补齐所有 OEM 扩展键码（避免被误注册为 UNKNOWN） */
    private fun loadRuntimeAndroidKeyCodes() {
        try {
            KeyEvent::class.java.fields.forEach { field ->
                if (field.name.startsWith("KEYCODE_") &&
                    field.type == Int::class.javaPrimitiveType &&
                    Modifier.isStatic(field.modifiers)
                ) {
                    val code = field.getInt(null)
                    if (code > 0) {
                        allNamesToCode[field.name] = code
                        allCodesToName.putIfAbsent(code, field.name)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "扫描设备 KeyEvent 扩展常量失败: ${e.message}")
        }
    }

    // ============ v6.4: Linux→Android 键值反向映射缓存 ============
    // 跨线程读写（dbScope 初始化、无障碍 onKeyEvent、getevent 线程），必须用 ConcurrentHashMap
    /** Linux 键值 → Android 键值 映射 (通过学习模式或 .kl 文件建立) */
    private val linuxToAndroidMap = ConcurrentHashMap<Int, Int>()
    /** Android 键值 → Linux 键值 反向映射 */
    private val androidToLinuxMap = ConcurrentHashMap<Int, Int>()
    /** .kl 文件是否已加载（后台线程写、getevent 线程轮询读，必须 volatile） */
    @Volatile
    private var keyLayoutLoaded = false

    // ============ 运行时自定义键值缓存（跨线程读写，必须并发安全） ============
    /** 从数据库加载的自定义键值，合并到名称→代码字典 */
    private val customNamesToCode = ConcurrentHashMap<String, Int>()
    /** 从数据库加载的自定义键值，合并到代码→名称字典 */
    private val customCodesToName = ConcurrentHashMap<Int, String>()

    // ============ 每设备状态 v6.0: 支持多映射列表 ============

    /** 当前正在配置的设备 ID */
    private val _currentDeviceId = MutableStateFlow(-1L)
    val currentDeviceId: StateFlow<Long> = _currentDeviceId.asStateFlow()

    /** v6.0: 当前设备的所有键值映射列表 (源键→目标键) */
    private val _mappingsList = MutableStateFlow<List<DeviceKeyMapping>>(emptyList())
    val mappingsList: StateFlow<List<DeviceKeyMapping>> = _mappingsList.asStateFlow()

    /** 全设备已启用映射：无障碍运行时拦截的唯一事实源，由 DB Flow 自动推送，与 UI 当前选中设备无关 */
    private val _allEnabledMappings = MutableStateFlow<List<DeviceKeyMapping>>(emptyList())
    val allEnabledMappings: StateFlow<List<DeviceKeyMapping>> = _allEnabledMappings.asStateFlow()

    /** DB Flow 是否已首次发射；未发射前才允许回退到当前设备内存列表 */
    @Volatile
    private var allMappingsLoaded = false

    /** 控制中心「键值映射」总开关：运行时唯一门控，与单台设备的规则 isEnabled 正交 */
    @Volatile
    private var masterEnabled = false

    /** 当前 UI 中正在编辑/学习的映射 ID (0 表示无) */
    private val _currentEditingMappingId = MutableStateFlow(0L)
    val currentEditingMappingId: StateFlow<Long> = _currentEditingMappingId.asStateFlow()

    // === 兼容旧 API (供无障碍服务读取, 指向第一个已启用的映射) ===
    /** 第一个已配好源键值的映射的 sourceKeyCode，供服务快速判断 */
    private val _sourceKeyCode = MutableStateFlow(-1)
    val sourceKeyCode: StateFlow<Int> = _sourceKeyCode.asStateFlow()

    /** 第一个已配好目标键值的映射的 targetKeyCode */
    private val _targetKeyCode = MutableStateFlow(-1)
    val targetKeyCode: StateFlow<Int> = _targetKeyCode.asStateFlow()

    /** 设备级启用状态 — v6.2: 改为反映"任意一条映射已启用" */
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** 学习模式是否激活 */
    private val _learnModeActive = MutableStateFlow(false)
    val learnModeActive: StateFlow<Boolean> = _learnModeActive.asStateFlow()

    /** 当前学习目标 */
    private val _learnTarget = MutableStateFlow(LearnTarget.SOURCE)
    val learnTarget: StateFlow<LearnTarget> = _learnTarget.asStateFlow()

    /** 学习模式下最近检测到的键值 */
    private val _lastDetectedKey = MutableStateFlow(-1)
    val lastDetectedKey: StateFlow<Int> = _lastDetectedKey.asStateFlow()

    /** 可用的注入方法 */
    private val _availableInjectionMethod = MutableStateFlow(InjectionMethod.NONE)
    val availableInjectionMethod: StateFlow<InjectionMethod> = _availableInjectionMethod.asStateFlow()

    /** Shizuku 是否可用 */
    private val _shizukuAvailable = MutableStateFlow(false)
    val shizukuAvailable: StateFlow<Boolean> = _shizukuAvailable.asStateFlow()

    /** v6.3: Shizuku 权限是否已授予 (可被 UI 观察) */
    private val _shizukuPermissionGranted = MutableStateFlow(false)
    val shizukuPermissionGranted: StateFlow<Boolean> = _shizukuPermissionGranted.asStateFlow()

    /** ADB 是否已授权 */
    private val _adbAuthorized = MutableStateFlow(false)
    val adbAuthorized: StateFlow<Boolean> = _adbAuthorized.asStateFlow()

    /** 当前设备映射是否已从 DB 加载 */
    private val _mappingLoaded = MutableStateFlow(false)
    val mappingLoaded: StateFlow<Boolean> = _mappingLoaded.asStateFlow()

    /** v6.3: 无障碍服务运行状态 (可被 UI 观察) */
    private val _accessibilityServiceRunning = MutableStateFlow(false)
    val accessibilityServiceRunning: StateFlow<Boolean> = _accessibilityServiceRunning.asStateFlow()

    /** v6.7: getevent 底层监听是否激活 (用于捕获被系统拦截的键值, 如 760) */
    private val _geteventActive = MutableStateFlow(false)
    val geteventActive: StateFlow<Boolean> = _geteventActive.asStateFlow()

    @Volatile
    var accessibilityService: AccessibilityService? = null

    private var appContext: Context? = null
    private var repository: BatteryRepository? = null
    private var shizukuInitialized = false
    @Volatile
    private var geteventMonitorThread: Thread? = null
    /** v6.11: 持有 Shizuku getevent 进程引用，使 stop 可以强制 destroy */
    @Volatile
    private var geteventProcess: Process? = null

    // v6.10: getevent 操作防抖时间戳，防止快速 start/stop 导致闪烁
    @Volatile
    private var lastGeteventToggleTime = 0L

    /**
     * 单一有句柄的 DB 写入协程作用域（单线程 FIFO）：
     * 取代散落各处的 CoroutineScope(IO).launch，保证快速切换设备/保存映射时写库有序，
     * UI 列表不会因并发写库乱序而回滚。
     */
    private val dbScope = CoroutineScope(
        SupervisorJob() + Executors.newSingleThreadExecutor { r ->
            Thread(r, "keymap-db-write").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    )

    /** 键值注入串行执行器：单线程复用，避免每次按键新建线程造成延迟堆积 */
    private val injectionExecutor: ExecutorService =
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "key-injection").apply { isDaemon = true }
        }

    // ============ Shizuku 监听器 ============

    private val shizukuBinderReceivedListener = object : Shizuku.OnBinderReceivedListener {
        override fun onBinderReceived() {
            Log.i(TAG, "Shizuku Binder 已接收")
            checkShizukuPermission()
        }
    }

    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener {
        Log.w(TAG, "Shizuku Binder 已断开")
        _shizukuAvailable.value = false
        refreshInjectionMethod()
        stopGeteventMonitor() // v6.11: Shizuku 死亡时自动停止底层监听
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        Log.i(TAG, "Shizuku 权限结果: requestCode=$requestCode, granted=$grantResult")
        checkShizukuPermission()
    }

    // ============ 初始化 ============

    /** 进程级幂等门控：服务、Activity、设置页均可安全调用，避免重复订阅 Room Flow */
    @Volatile
    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            appContext = context.applicationContext
        if (repository == null) {
            repository = BatteryRepository(context.applicationContext)
        }
        // 恢复上一次检测到的键值（兼容旧版）
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _lastDetectedKey.value = prefs.getInt(KEY_LAST_DETECTED, -1)

        // v6.3: 初始化无障碍服务运行状态
        _accessibilityServiceRunning.value =
            isAccessibilityServiceEnabled(context) || KeyMappingService.isRunning

        // v6.5: 初始化键值映射日志文件
        KeyMappingLogger.init(context.applicationContext)

        // 扫描设备 framework 的 KeyEvent OEM 常量（如 HONOR_SEARCH=760）
        loadRuntimeAndroidKeyCodes()

        // v6.4: 预加载 .kl 文件以建立 Linux→Android 键值映射
        loadKeyLayoutMappings()

        initShizuku()
        refreshCustomKeyCodes()

        val appCtx = context.applicationContext
        // 全设备映射订阅：任何增删改/启停自动推送到运行时拦截链，
        // 不再依赖「当前打开的设备页」，根治多设备只有最后一台生效的问题。
        repository?.keyMappingDao?.getAllMappingsFlow()?.let { flow ->
            dbScope.launch {
                flow.collect { rows ->
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        _allEnabledMappings.value = rows.filter { it.isEnabled }
                        allMappingsLoaded = true
                    }
                }
            }
        }
        // 3.0C: 控制中心总开关直接订阅 DataStore（单一事实源），
        // 无障碍服务早于 Activity 启动时运行时门控同样生效。
        dbScope.launch {
            val prefsMgr = PreferencesManager(appCtx)
            masterEnabled = prefsMgr.keyMappingEnabled.first()
            launch {
                prefsMgr.keyMappingEnabled.distinctUntilChanged().collect { enabled ->
                    masterEnabled = enabled
                    Log.i(TAG, "键值映射总开关: $enabled")
                }
            }
            // 总开关关闭时迁移只写标记，绝不替用户默认启用 745
            migrate745SoftKeyboardRule(appCtx)
        }
        initialized = true
        }
    }

    /** 控制中心总开关变更入口：只更新运行时门控，不改写用户已保存的逐条规则 */
    fun setMasterEnabled(enabled: Boolean) {
        masterEnabled = enabled
        Log.i(TAG, "键值映射总开关(运行时门控): $enabled")
    }

    /**
     * 一次性迁移：仅当总开关开启、从未迁移过且全设备不存在任何 745 规则时，
     * 在实体键盘设备上插入一条默认启用的 745 → 软键盘规则。
     * 已存在 745 规则（含用户手动禁用）或总开关关闭时只写迁移标记，绝不覆盖用户配置。
     */
    private fun migrate745SoftKeyboardRule(context: Context) {
        val repo = repository ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(SoftKeyboardRuleMigration.KEY_MIGRATED, false)) return
        dbScope.launch {
            val all = repo.keyMappingDao.getAll()
            val migratedBefore = prefs.getBoolean(SoftKeyboardRuleMigration.KEY_MIGRATED, false)
            if (!masterEnabled || !SoftKeyboardRuleMigration.shouldMigrate(migratedBefore, all.map { it.sourceKeyCode })) {
                prefs.edit().putBoolean(SoftKeyboardRuleMigration.KEY_MIGRATED, true).apply()
                Log.i(TAG, "跳过 745 规则迁移: 总开关=$masterEnabled, 已有745规则=${all.any { it.sourceKeyCode == 745 }}")
                return@launch
            }
            val devices = repo.getAllDevicesList().filter { it.isInputDevice }
            val host = SoftKeyboardRuleMigration.pickHostDevice(
                devices.map { SoftKeyboardRuleMigration.HostDevice(it.id, it.name) }
            )
            if (host != null) {
                repo.keyMappingDao.insert(
                    DeviceKeyMapping(
                        deviceId = host,
                        sourceKeyCode = SoftKeyboardRuleMigration.SOURCE_KEY_VOICE_INPUT,
                        sourceLabel = "语音输入法唤醒",
                        targetKeyCode = -1,
                        actionType = DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD,
                        isEnabled = true,
                        injectionMethod = _availableInjectionMethod.value.name,
                    )
                )
                Log.i(TAG, "745 软键盘规则迁移完成: deviceId=$host")
            }
            prefs.edit().putBoolean(SoftKeyboardRuleMigration.KEY_MIGRATED, true).apply()
        }
    }

    // ============ v5.1: 控制中心快捷操作 ============

    /**
     * 设置当前键值映射的目标设备 ID（轻量级，不触发完整映射加载）
     */
    fun setCurrentDeviceId(deviceId: Long) {
        _currentDeviceId.value = deviceId
    }

    /**
     * 启用/禁用当前设备的所有键值映射并持久化到数据库
     * v6.0: 批量更新当前设备所有映射的启用状态
     */
    fun applyEnabled(enabled: Boolean) {
        val deviceId = _currentDeviceId.value
        _enabled.value = enabled
        // v6.3: 立即更新内存列表，确保 getEnabledMappings() 返回正确结果
        _mappingsList.value = _mappingsList.value.map { it.copy(isEnabled = enabled) }
        val activeCount = if (enabled) _mappingsList.value.size else 0
        val devName = KeyMappingLogger.deviceNameOverride ?: "设备#$deviceId"

        // v6.5: 日志文件 — 记录映射开关
        KeyMappingLogger.logMappingToggle(
            enabled = enabled, mappingCount = _mappingsList.value.size,
            deviceId = deviceId, deviceName = devName,
        )

        if (deviceId > 0) {
            val repo = repository ?: return
            dbScope.launch {
                try {
                    repo.keyMappingDao.updateEnabledByDeviceId(deviceId, enabled)
                    Log.d(TAG, "设备 $deviceId 所有映射已${if (enabled) "启用" else "停用"}")
                } catch (e: Exception) {
                    Log.w(TAG, "批量更新启用状态失败: ${e.message}")
                }
            }
        }
    }

    /**
     * v6.0: 切换单个映射的启用状态
     */
    fun toggleMappingEnabled(mappingId: Long, enabled: Boolean) {
        val repo = repository ?: return
        dbScope.launch {
            try {
                repo.keyMappingDao.updateEnabledById(mappingId, enabled)
                // 刷新本地列表
                val updated = _mappingsList.value.map {
                    if (it.id == mappingId) it.copy(isEnabled = enabled, updatedAt = System.currentTimeMillis()) else it
                }
                _mappingsList.value = updated
            } catch (e: Exception) {
                Log.w(TAG, "切换映射启用失败: ${e.message}")
            }
        }
    }

    /** 从数据库刷新自定义键值字典 */
    fun refreshCustomKeyCodes() {
        val repo = repository ?: return
        dbScope.launch {
            try {
                val customCodes = repo.customKeyCodeDao.getAll()
                customNamesToCode.clear()
                customCodesToName.clear()
                customCodes.forEach { cc ->
                    customCodesToName[cc.code] = cc.name.ifBlank { "custom_${cc.code}" }
                    if (cc.name.isNotBlank()) {
                        customNamesToCode[cc.name.uppercase()] = cc.code
                        customNamesToCode["KEYCODE_${cc.name.uppercase()}"] = cc.code
                    }
                }
                Log.d(TAG, "已加载 ${customCodes.size} 个自定义键值")
            } catch (e: Exception) {
                Log.w(TAG, "加载自定义键值失败: ${e.message}")
            }
        }
    }

    /**
     * 注册一个新自定义键值到数据库（全局共享）
     * @return true 表示成功录入（新键值），false 表示已存在
     */
    fun registerCustomKeyCode(code: Int, name: String, description: String = "", callback: (Boolean) -> Unit = {}) {
        val repo = repository ?: return
        dbScope.launch {
            try {
                val result = repo.customKeyCodeDao.insertIfNotExists(
                    CustomKeyCode(
                        code = code,
                        name = name.uppercase(),
                        category = "CUSTOM",
                        description = description
                    )
                )
                val isNew = result > 0
                if (isNew) {
                    // 更新内存缓存
                    customCodesToName[code] = name.uppercase()
                    customNamesToCode[name.uppercase()] = code
                    customNamesToCode["KEYCODE_${name.uppercase()}"] = code
                    Log.i(TAG, "新自定义键值已录入: $name ($code)")
                }
                kotlinx.coroutines.withContext(Dispatchers.Main) { callback(isNew) }
            } catch (e: Exception) {
                Log.w(TAG, "录入自定义键值失败: ${e.message}")
                kotlinx.coroutines.withContext(Dispatchers.Main) { callback(false) }
            }
        }
    }

    /** 获取所有自定义键值（用于 UI 展示） */
    fun getAllCustomKeyCodes(callback: (List<CustomKeyCode>) -> Unit) {
        val repo = repository ?: return
        dbScope.launch {
            try {
                val codes = repo.customKeyCodeDao.getAll()
                kotlinx.coroutines.withContext(Dispatchers.Main) { callback(codes) }
            } catch (_: Exception) {
                kotlinx.coroutines.withContext(Dispatchers.Main) { callback(emptyList()) }
            }
        }
    }

    // ============ 设备切换与映射加载 ============

    /**
     * 切换到指定设备并加载其键值映射列表
     */
    fun switchToDevice(deviceId: Long) {
        if (_currentDeviceId.value == deviceId && _mappingLoaded.value) return
        _currentDeviceId.value = deviceId
        _mappingLoaded.value = false
        _currentEditingMappingId.value = 0L
        loadDeviceMapping(deviceId)
    }

    /**
     * v6.0: 从数据库加载指定设备的所有键值映射
     */
    fun loadDeviceMapping(deviceId: Long) {
        val repo = repository ?: return
        dbScope.launch {
            try {
                val mappings = repo.keyMappingDao.getByDeviceId(deviceId)
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    _mappingsList.value = mappings
                    // 兼容旧 API: 取第一个有效映射
                    val first = mappings.firstOrNull()
                    _sourceKeyCode.value = first?.sourceKeyCode ?: -1
                    _targetKeyCode.value = first?.targetKeyCode ?: -1
                    // v6.2: _enabled 反映任意映射已启用 (不只看第一条)
                    _enabled.value = mappings.any { it.isEnabled }
                    _mappingLoaded.value = true
                    Log.d(TAG, "设备 $deviceId 已加载 ${mappings.size} 条映射, 已启用=${_enabled.value}")
                }
            } catch (e: Exception) {
                Log.w(TAG, "加载设备映射失败: ${e.message}")
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    _mappingLoaded.value = true
                }
            }
        }
    }

    /**
     * v6.0: 保存单个映射到数据库
     */
    fun saveMapping(mapping: DeviceKeyMapping) {
        val repo = repository ?: return
        dbScope.launch {
            try {
                val existing = if (mapping.id > 0) repo.keyMappingDao.getById(mapping.id) else null
                val saved = mapping.copy(
                    sourceLabel = lookupCodeName(mapping.sourceKeyCode) ?: "",
                    targetLabel = lookupCodeName(mapping.targetKeyCode) ?: "",
                    injectionMethod = _availableInjectionMethod.value.name,
                    updatedAt = System.currentTimeMillis()
                )
                if (existing != null) {
                    repo.keyMappingDao.update(saved)
                } else {
                    val newId = repo.keyMappingDao.insert(saved.copy(createdAt = System.currentTimeMillis()))
                    // 刷新列表
                    loadDeviceMapping(_currentDeviceId.value)
                }
                // 刷新兼容 API
                refreshCompatFields()
                Log.d(TAG, "映射 ${saved.id} 已保存")
            } catch (e: Exception) {
                Log.w(TAG, "保存映射失败: ${e.message}")
            }
        }
    }

    /**
     * v6.0: 添加一条新的空映射规则
     */
    fun addMapping() {
        val deviceId = _currentDeviceId.value
        if (deviceId <= 0) return
        val repo = repository ?: return
        dbScope.launch {
            try {
                val mapping = DeviceKeyMapping(
                    deviceId = deviceId,
                    sourceKeyCode = -1,
                    targetKeyCode = -1,
                    isEnabled = false,
                    injectionMethod = _availableInjectionMethod.value.name
                )
                val newId = repo.keyMappingDao.insert(mapping)
                Log.d(TAG, "新增映射: id=$newId, deviceId=$deviceId")
                // 刷新列表
                loadDeviceMapping(deviceId)
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    _currentEditingMappingId.value = newId
                }
            } catch (e: Exception) {
                Log.w(TAG, "新增映射失败: ${e.message}")
            }
        }
    }

    /**
     * v6.0: 删除指定映射
     */
    fun deleteMapping(mappingId: Long) {
        val repo = repository ?: return
        dbScope.launch {
            try {
                repo.keyMappingDao.deleteById(mappingId)
                Log.d(TAG, "已删除映射: $mappingId")
                loadDeviceMapping(_currentDeviceId.value)
            } catch (e: Exception) {
                Log.w(TAG, "删除映射失败: ${e.message}")
            }
        }
    }

    /**
     * v6.0: 更新指定映射的源键值
     */
    fun updateMappingSource(mappingId: Long, code: Int) {
        val repo = repository ?: return
        val label = lookupCodeName(code) ?: ""
        // v6.2: 自动注册不在字典中的键值
        if (code > 0 && !isKnownKeyCode(code)) {
            registerCustomKeyCode(code, "KEYCODE_VALUE_$code", "键值映射录入")
        }
        dbScope.launch {
            try {
                repo.keyMappingDao.updateSourceById(mappingId, code, label)
                val updated = _mappingsList.value.map {
                    if (it.id == mappingId) it.copy(sourceKeyCode = code, sourceLabel = label, updatedAt = System.currentTimeMillis()) else it
                }
                _mappingsList.value = updated
                refreshCompatFields()
            } catch (e: Exception) {
                Log.w(TAG, "更新映射源键值失败: ${e.message}")
            }
        }
    }

    /**
     * v6.0: 更新指定映射的目标键值
     */
    fun updateMappingTarget(mappingId: Long, code: Int) {
        val repo = repository ?: return
        val label = lookupCodeName(code) ?: ""
        // v6.2: 自动注册不在字典中的键值
        if (code > 0 && !isKnownKeyCode(code)) {
            registerCustomKeyCode(code, "KEYCODE_VALUE_$code", "键值映射录入")
        }
        dbScope.launch {
            try {
                repo.keyMappingDao.updateTargetById(mappingId, code, label)
                val updated = _mappingsList.value.map {
                    if (it.id == mappingId) it.copy(targetKeyCode = code, targetLabel = label, updatedAt = System.currentTimeMillis()) else it
                }
                _mappingsList.value = updated
                refreshCompatFields()
            } catch (e: Exception) {
                Log.w(TAG, "更新映射目标键值失败: ${e.message}")
            }
        }
    }

    /**
     * 获取全设备所有已启用的映射 (供无障碍服务使用)。
     * 与当前 UI 选中的单台设备无关；仅当 DB Flow 尚未首次发射时回退到当前设备内存列表。
     * 控制中心总开关关闭时由 [KeyMappingGate] 统一返回空列表，杜绝「关了总开关仍弹软键盘」。
     */
    fun getEnabledMappings(): List<DeviceKeyMapping> {
        val source = if (allMappingsLoaded) _allEnabledMappings.value
                     else _mappingsList.value.filter { it.isEnabled }
        return KeyMappingGate.allowed(
            masterEnabled,
            source.filter { DeviceKeyMapping.isRuleReady(it) },
        )
    }

    /** 更新映射动作类型（注入目标键值 / 唤出软键盘） */
    fun updateMappingAction(mappingId: Long, actionType: String) {
        val repo = repository ?: return
        dbScope.launch {
            try {
                repo.keyMappingDao.updateActionById(
                    mappingId, actionType, System.currentTimeMillis()
                )
                _mappingsList.value = _mappingsList.value.map {
                    if (it.id == mappingId) it.copy(actionType = actionType, updatedAt = System.currentTimeMillis())
                    else it
                }
            } catch (e: Exception) {
                Log.w(TAG, "更新映射动作失败: ${e.message}")
            }
        }
    }

    /**
     * 一键配置「745 语音输入键 → 弹出软键盘」。
     * 复用同一张 device_key_mappings 表，避免用户找不到动作选择器；
     * 同时停用该设备其他 745 规则，防止目标键值规则抢先命中。
     */
    suspend fun configureVoiceKeyToSoftKeyboard(deviceId: Long): String {
        if (deviceId <= 0) return "请先选择一个实体输入设备"
        val repo = repository ?: return "仓库未初始化"
        val rows = repo.keyMappingDao.getByDeviceId(deviceId)
        val existing = rows.firstOrNull { it.sourceKeyCode == 745 && it.actionType == DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD }
        val target = existing ?: rows.firstOrNull { it.sourceKeyCode == 745 }
        val now = System.currentTimeMillis()
        if (target != null) {
            repo.keyMappingDao.updateActionById(target.id, DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD, now)
            repo.keyMappingDao.updateTargetById(target.id, -1, "", now)
            for (row in rows.filter { it.sourceKeyCode == 745 && it.id != target.id && it.isEnabled }) {
                repo.keyMappingDao.updateEnabledById(row.id, false, now)
            }
            if (!target.isEnabled) repo.keyMappingDao.updateEnabledById(target.id, true, now)
        } else {
            repo.keyMappingDao.insert(
                DeviceKeyMapping(
                    deviceId = deviceId,
                    sourceKeyCode = 745,
                    sourceLabel = "语音输入法唤醒",
                    actionType = DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD,
                    isEnabled = true,
                    injectionMethod = _availableInjectionMethod.value.name,
                )
            )
        }
        loadDeviceMapping(deviceId)
        return "已启用：745 语音键 → 弹出软键盘（仅实体/蓝牙键盘连接时生效）"
    }

    /**
     * v6.0: 刷新兼容旧 API 的 sourceKeyCode / targetKeyCode
     */
    private fun refreshCompatFields() {
        val first = _mappingsList.value.firstOrNull()
        _sourceKeyCode.value = first?.sourceKeyCode ?: -1
        _targetKeyCode.value = first?.targetKeyCode ?: -1
        // v6.2: _enabled 反映任意映射已启用状态
        _enabled.value = _mappingsList.value.any { it.isEnabled }
    }

    /**
     * 保存当前设备的映射到数据库 (兼容旧 API，保存所有映射)
     */
    fun saveCurrentMapping() {
        val deviceId = _currentDeviceId.value
        if (deviceId <= 0) return
        val repo = repository ?: return
        dbScope.launch {
            try {
                // v6.0: 保存列表中所有的映射
                _mappingsList.value.forEach { mapping ->
                    val saved = mapping.copy(
                        sourceLabel = lookupCodeName(mapping.sourceKeyCode) ?: "",
                        targetLabel = lookupCodeName(mapping.targetKeyCode) ?: "",
                        injectionMethod = _availableInjectionMethod.value.name,
                        updatedAt = System.currentTimeMillis()
                    )
                    if (mapping.id > 0) {
                        repo.keyMappingDao.update(saved)
                    } else {
                        repo.keyMappingDao.insert(saved)
                    }
                }
                Log.d(TAG, "设备 $deviceId 所有映射已保存")
            } catch (e: Exception) {
                Log.w(TAG, "保存设备映射失败: ${e.message}")
            }
        }
    }

    // ============ Shizuku 初始化 ============

    private fun initShizuku() {
        if (shizukuInitialized) return
        shizukuInitialized = true
        try {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceivedListener)
            Shizuku.addBinderDeadListener(shizukuBinderDeadListener)
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
            if (Shizuku.pingBinder()) {
                _shizukuAvailable.value = true
                checkShizukuPermission()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Shizuku 初始化失败: ${e.message}")
            _shizukuAvailable.value = false
        }
        refreshInjectionMethod()
    }

    fun onDestroy() {
        try {
            Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener)
            Shizuku.removeBinderDeadListener(shizukuBinderDeadListener)
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        } catch (_: Exception) {}
    }

    // ============ Shizuku 权限 ============

    private fun checkShizukuPermission() {
        try {
            val granted = if (Shizuku.pingBinder()) {
                Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
            } else false
            _shizukuAvailable.value = Shizuku.pingBinder()
            _shizukuPermissionGranted.value = granted
            Log.i(TAG, "Shizuku 状态: available=${_shizukuAvailable.value}, granted=$granted")
        } catch (e: Exception) {
            _shizukuAvailable.value = false
            _shizukuPermissionGranted.value = false
        }
        refreshInjectionMethod()
    }

    fun requestShizukuPermission(activity: android.app.Activity) {
        try {
            if (!Shizuku.pingBinder()) {
                Log.w(TAG, "Shizuku 服务未运行")
                return
            }
            Shizuku.requestPermission(1001)
        } catch (e: Exception) {
            Log.w(TAG, "请求 Shizuku 权限失败: ${e.message}")
        }
    }

    fun hasShizukuPermission(): Boolean {
        return try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { false }
    }

    /** 将代码块投递到主线程执行 */
    private val mainHandler = Handler(Looper.getMainLooper())
    private fun postToMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Exception) {
            try {
                context.packageManager.getPackageInfo("rikka.shizuku", 0)
                true
            } catch (_: Exception) { false }
        }
    }

    fun openShizukuDownload(context: Context) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                "https://shizuku.rikka.app/download/"
            )).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK })
        } catch (_: Exception) {}
    }

    // ============ ADB 检测 ============

    fun checkAdbAuthorized() {
        Thread {
            try {
                val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", "echo ADB_OK"))
                val result = BufferedReader(InputStreamReader(process.inputStream)).use { it.readLine() }
                try { process.destroy() } catch (_: Exception) {}
                _adbAuthorized.value = result?.contains("ADB_OK") == true
            } catch (_: Exception) {
                _adbAuthorized.value = false
            }
            refreshInjectionMethod()
        }.start()
    }

    // ============ 注入方法判断 ============

    private fun refreshInjectionMethod() {
        _availableInjectionMethod.value = when {
            hasShizukuPermission() -> InjectionMethod.SHIZUKU
            _adbAuthorized.value -> InjectionMethod.SHELL
            accessibilityService != null -> InjectionMethod.ACCESSIBILITY
            else -> InjectionMethod.NONE
        }
    }

    fun refreshInjectionMethodPublic() = refreshInjectionMethod()

    // ============ v6.3: 权限状态刷新 ============

    /** 无障碍服务连接/断开时由 KeyMappingService 回调 */
    fun onAccessibilityServiceStateChanged(connected: Boolean) {
        _accessibilityServiceRunning.value = connected
        refreshInjectionMethod()
    }

    /**
     * v6.3: 从后台返回/权限授予后刷新所有权限与服务状态
     * @param context 用于查询系统无障碍服务启用状态
     */
    fun refreshPermissionsStatus(context: Context) {
        try {
            // 1. 检查无障碍服务是否已在系统中启用
            _accessibilityServiceRunning.value =
                isAccessibilityServiceEnabled(context) || KeyMappingService.isRunning
            Log.d(TAG, "刷新无障碍服务状态: ${_accessibilityServiceRunning.value}")
        } catch (e: Exception) {
            Log.w(TAG, "刷新无障碍状态失败: ${e.message}")
        }

        try {
            // 2. 重新检查 Shizuku 绑定与权限
            if (Shizuku.pingBinder()) {
                _shizukuAvailable.value = true
                checkShizukuPermission()
            } else {
                _shizukuAvailable.value = false
            }
        } catch (_: Exception) { }

        // 3. 刷新注入方式
        refreshInjectionMethod()
    }

    // ============ 双学习模式 ============

    /**
     * 启动学习模式
     * @param target 学习目标（原始键值 SOURCE / 目标键值 TARGET）
     * @param mappingId v6.0: 当前正在编辑/学习的映射 ID
     */
    fun startLearnMode(target: LearnTarget = LearnTarget.SOURCE, mappingId: Long = 0L) {
        _learnTarget.value = target
        _learnModeActive.value = true
        _lastDetectedKey.value = -1
        if (mappingId > 0) _currentEditingMappingId.value = mappingId
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putInt(KEY_LAST_DETECTED, -1)?.apply()

        // 荣耀 OEM 键（745–763 等）在系统层被消费，无障碍 onKeyEvent 收不到；
        // 学习时自动改用 getevent 底层监听，经 .kl 转换成 Android 键码后回填。
        // 若 Shizuku 未授权，仍保留无障碍学习路径用于普通键。
        if (geteventMonitorThread != null || _geteventActive.value) {
            stopGeteventMonitor()
        }
        startGeteventMonitor(
            stopAfterFirstCapture = true,
            ignoreDebounce = true,
            onError = { msg -> Log.w(TAG, "学习模式底层监听未启动（无障碍学习仍可用）: $msg") },
        )
        Log.d(TAG, "学习模式启动: target=${target.name}, mappingId=$mappingId, rawMonitor=${_geteventActive.value}")
    }

    fun stopLearnMode() {
        val wasActive = _learnModeActive.value
        _learnModeActive.value = false
        stopGeteventMonitor() // v6.7: 停止底层监听
        if (wasActive) {
            val devId = _currentDeviceId.value
            val devName = KeyMappingLogger.deviceNameOverride ?: "设备#$devId"
            KeyMappingLogger.logLearnTimeout(
                reason = "用户取消学习",
                deviceId = devId, deviceName = devName,
            )
        }
        Log.d(TAG, "学习模式停止")
    }

    /**
     * 无障碍层检测到 Android KeyEvent（历史入口，保留兼容）。
     * 这里的 keyCode / scanCode 都是真实事件字段，不做跨空间猜测。
     */
    fun onKeyDetected(keyCode: Int, scanCode: Int = 0) {
        onKeyDetected(KeyRef.android(keyCode), null, scanCode)
    }

    /**
     * 命名空间安全的检测入口。
     *
     * - 仅 [KeySpace.ANDROID] 能填入学习结果（数据库与注入管道均以 Android KeyEvent 为约定空间）
     * - [KeySpace.EVDEV] / [KeySpace.HID_USAGE] 必须先经 .kl 显式转换，否则拒绝写入，
     *   防止把 Linux 键值当成 Android 键值学习并触发错误的映射匹配
     */
    fun onKeyDetected(ref: KeyRef, raw: RawKeyEvent? = null, scanCode: Int = 0) {
        val androidCode = when (ref.space) {
            KeySpace.ANDROID -> ref.code
            KeySpace.EVDEV -> linuxToAndroidMap[ref.code]
            KeySpace.HID_USAGE -> null
        }
        if (androidCode == null || androidCode <= 0) {
            Log.w(TAG, "拒绝写入非 Android 键值: ref=$ref, hidUsage=${raw?.hidUsage?.toString(16)}")
            return
        }
        if (_learnTarget.value == LearnTarget.TARGET && ref.space != KeySpace.ANDROID) {
            Log.w(TAG, "目标键学习只接受 Android KeyEvent，拒绝 $ref")
            return
        }

        _lastDetectedKey.value = androidCode
        saveLastDetected(androidCode)

        // 建立 Linux(scanCode) ↔ Android(keyCode) 双向映射（仅来自真实无障碍事件）
        if (scanCode > 0 && androidCode > 0 && scanCode != androidCode) {
            linuxToAndroidMap[scanCode] = androidCode
            androidToLinuxMap[androidCode] = scanCode
            Log.d(TAG, "建立键值映射: Linux($scanCode) → Android($androidCode)")
        }

        // 学习模式下自动注册未知键值到字典（荣耀 OEM 键码现已被识别，不会被误注册为 UNKNOWN）
        if (!isKnownKeyCode(androidCode)) {
            val autoName = "KEYCODE_UNKNOWN_$androidCode"
            registerCustomKeyCode(androidCode, autoName, "自动学习录入") { isNew ->
                Log.i(TAG, if (isNew) "自动注册新键值: $androidCode → $autoName"
                else "键值 $androidCode 已存在于字典，跳过注册")
            }
        }
        Log.d(TAG, "检测到键值: android=$androidCode, sourceSpace=${ref.space}, hidUsage=${raw?.hidUsage?.toString(16)}")
    }

    /** 当前设备所有已知 Android KeyEvent 码（含 OEM 扩展与自定义字典） */
    fun knownAndroidKeyCodes(): Set<Int> = allCodesToName.keys + customCodesToName.keys

    /**
     * 命名空间安全的源键匹配，供 KeyMappingService.onKeyEvent 调用。
     * 替代旧版 `keyCode == code || scanCode == code` 的裸整数比较，
     * 消除 Android 760 与 Linux 760 等数值巧合导致的误命中。
     */
    fun matchesSourceKey(sourceKeyCode: Int, keyCode: Int, scanCode: Int): Boolean {
        val ref = KeyCodeResolver.coerceStoredSource(
            sourceKeyCode, knownAndroidKeyCodes(), linuxToAndroidMap
        ) ?: return false
        return KeyCodeResolver.matchesSource(ref, keyCode, scanCode, linuxToAndroidMap)
    }

    // ============ v6.7: getevent 底层监听 (绕过系统拦截, 捕获 760 等厂商键值) ============

    /**
     * 若 evdev 守护进程 honor_keymapd 正在运行，发送 SIGTERM 释放 EVIOCGRAB(1)。
     * 守护进程退出时会执行 UI_DEV_DESTROY + EVIOCGRAB(0)，随后 getevent 可重新读取原始事件。
     * @return 是否确实终止了守护进程
     */
    fun releaseEvdevDaemonIfRunning(): Boolean {
        if (!hasShizukuPermission()) return false
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val pidResult = ShizukuProcessRunner.run(method, arrayOf("pidof", "honor_keymapd"))
            val pid = pidResult.stdout.trim().split(Regex("\\s+")).firstOrNull()
            if (pid.isNullOrBlank()) return false
            val killResult = ShizukuProcessRunner.run(method, arrayOf("kill", "-TERM", pid))
            val killOk = killResult.completed && killResult.combined.isBlank()
            // ★ 只发 SIGTERM 不代表 EVIOCGRAB 已释放：轮询至进程真正消失（最多 1 秒）
            if (killOk) {
                repeat(10) {
                    val check = ShizukuProcessRunner.run(method, arrayOf("pidof", "honor_keymapd"))
                    if (check.stdout.trim().isBlank()) return true
                    Thread.sleep(100)
                }
            }
            killOk
        } catch (t: Throwable) {
            Log.w(TAG, "释放 honor_keymapd 失败: ${t.message}")
            false
        }
    }

    /**
     * 导出可用于 honor_keymapd 的 evdev 规则（"源 evdev 码 目标 evdev 码"）。
     * ★ 命名空间硬隔离：只导出源为 EVDEV 且目标能反查到 EVDEV 的映射，
     *   绝不把 Android KeyEvent 码误当 evdev 码。
     */
    fun exportEvdevRules(): List<String> {
        val lines = mutableListOf<String>()
        for (m in getEnabledMappings()) {
            val ref = KeyCodeResolver.coerceStoredSource(
                m.sourceKeyCode, knownAndroidKeyCodes(), linuxToAndroidMap
            ) ?: continue
            if (ref.space != KeySpace.EVDEV) continue
            val target = androidToLinuxMap[m.targetKeyCode] ?: continue
            lines.add("${ref.code} $target")
        }
        return lines
    }

    /**
     * 通过 Shizuku 执行 getevent 直接读取 /dev/input/eventX 的原始 HID 数据。
     *
     * 为什么需要这个:
     *   Honor/MagicOS 等系统会在 InputDispatcher 层拦截厂商自定义键值 (如 760),
     *   路由到 Global Search / IME / System UI 后消费掉, 永远到达不了 AccessibilityService.onKeyEvent()。
     *   getevent 直接读取内核 evdev 层的原始事件, 完全绕过 Android 输入系统, 不受任何拦截。
     *
     * 工作原理:
     *   1. 使用 Shizuku 执行 `getevent -t` (十六进制 type/code/value 模式)
     *   2. 监控所有 /dev/input/event* 设备
     *   3. 解析 EV_KEY 的 evdev 码与 EV_MSC MSC_SCAN 的 HID usage
     *   4. 经 .kl 显式转换为 Android KeyEvent 码后，才会报告给 onKeyDetected
     *
     * @param enterCode 用户指定的特定键值 (如 760), 仅监控该键值; ≤0 则监控所有键值
     * @param onCaptured 捕获到键值后的回调
     * @param onError 启动失败时的错误回调 (在主线程调用)
     * @param onStarted 成功启动后的回调 (在主线程调用)
     */
    fun startGeteventMonitor(
        enterCode: Int = 0,
        onCaptured: ((Int) -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
        onStarted: (() -> Unit)? = null,
        /** 学习模式：捕获到首个可转换按键后立即停止监听，避免误捕获后续按键 */
        stopAfterFirstCapture: Boolean = false,
        /** 学习模式刚停止过监听时允许立即重启，不受 UI 防抖限制 */
        ignoreDebounce: Boolean = false
    ) {
        // v6.10: 防抖 — 距上次操作不足 400ms 时跳过，防止快速 start/stop 导致闪烁
        val now = System.currentTimeMillis()
        if (!ignoreDebounce && now - lastGeteventToggleTime < 400) {
            Log.d(TAG, "getevent 防抖: 距上次操作不足400ms, 跳过")
            onError?.invoke("请稍后再试")
            return
        }
        lastGeteventToggleTime = now

        if (!hasShizukuPermission()) {
            Log.w(TAG, "getevent 监听启动失败: Shizuku 权限未授予")
            onError?.invoke("Shizuku 权限未授予，无法启动底层监听")
            return
        }

        // ★ evdev 互斥：honor_keymapd 持有 EVIOCGRAB(1) 时内核不会向 getevent 分发事件，
        //   自学习会「检测不到任何按键」。启动底层监听前先优雅释放守护进程。
        if (releaseEvdevDaemonIfRunning()) {
            Log.i(TAG, "已释放 honor_keymapd 的 EVIOCGRAB，自学习 getevent 可正常接收事件")
        }

        stopGeteventMonitor() // 确保之前的监听已停止

        // v6.10: 不在此处设置 _geteventActive=true!
        // 改为线程内确认进程启动成功后才标记，避免 "闪一下就灭"
        // 且旧线程清理不再能覆盖新线程的状态
        val myThread = Thread {
            var started = false // 标记是否已成功启动（设置了 _geteventActive=true）
            var ownedProcess: Process? = null
            try {
                val method = Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
                method.isAccessible = true
                // ★ 统一经 EvdevStream 启动：本机 getevent 只接受单个 [device]，
                //   无设备参数才会监控全部节点并输出设备前缀（详见 EvdevStream）
                val startedStream = EvdevStream.start(method)
                val process = startedStream.process
                ownedProcess = process
                geteventProcess = process // v6.11: 保存引用以便 stop 可强制 destroy

                // v6.10: 二次确认 — 此线程仍是当前活跃的监听线程
                if (geteventMonitorThread !== Thread.currentThread()) {
                    Log.d(TAG, "getevent: 线程已被废弃 (stop 在 init 期间调用)，放弃激活")
                    try { process.destroy() } catch (_: Exception) {}
                    postToMain { onError?.invoke("监听已被取消") }
                    return@Thread
                }

                Log.i(TAG, "getevent 开始监听 ${startedStream.deviceCount} 个输入设备 (enterCode=$enterCode)")
                KeyMappingLogger.logGeteventStatus(
                    active = true, detail = "监听 ${startedStream.deviceCount} 个设备",
                    enterCode = enterCode,
                    deviceId = _currentDeviceId.value,
                    deviceName = KeyMappingLogger.deviceNameOverride ?: "设备#${_currentDeviceId.value}",
                )

                _geteventActive.value = true
                started = true
                postToMain { onStarted?.invoke() }

                // 确保 .kl 映射已就绪后再解析 evdev 事件，避免启动瞬间漏转 OEM 键码
                ensureKeyLayoutLoaded()
                val reader = startedStream.stdout
                val lineParser = KeyCodeResolver.GeteventLineParser()

                try {
                    while (_geteventActive.value && geteventMonitorThread === Thread.currentThread()) {
                        val line = reader.readLine() ?: break
                        val raw = parseGeteventRaw(line, lineParser) ?: continue
                        if (!raw.isDown) continue
                        val evdevCode = raw.evdevCode ?: continue

                        // 关键修复: getevent 读到的是 Linux evdev 码，必须经 .kl 显式转换
                        // 成 Android KeyEvent 码后才能进入学习系统，严禁把 Linux 码当 Android 码存库
                        val androidRef = KeyCodeResolver.toAndroidRef(raw, linuxToAndroidMap)
                        Log.i(TAG, "getevent 捕获: evdev=$evdevCode, hidUsage=${raw.hidUsage?.toString(16)}, android=${androidRef?.code} (raw=$line)")

                        // 如果是特定键值模式且不匹配, 跳过
                        if (enterCode > 0 && evdevCode != enterCode && androidRef?.code != enterCode) {
                            continue
                        }

                        KeyMappingLogger.logGeteventCapture(
                            keyCode = androidRef?.code ?: evdevCode, rawLine = line,
                            enterCodeMode = enterCode > 0,
                            deviceId = _currentDeviceId.value,
                            deviceName = KeyMappingLogger.deviceNameOverride ?: "设备#${_currentDeviceId.value}",
                        )

                        if (androidRef != null) {
                            onKeyDetected(androidRef, raw)
                            onCaptured?.invoke(androidRef.code)
                        } else {
                            Log.w(TAG, "getevent evdev=$evdevCode 无 .kl → Android 映射，该键可能无法在无障碍层替换")
                        }

                        // 指定键值模式或学习模式：捕获到后可立即停止，防止后续按键串入
                        if (enterCode > 0 || stopAfterFirstCapture) {
                            stopGeteventMonitor()
                            break
                        }
                    }
                } finally {
                    // ★ 线程所有权校验：只有当前仍是活跃监听线程时才清理共享状态，
                    //   否则旧线程退出会把新线程刚置的激活态拉回 false（「启动后自动关闭」根因）
                    if (geteventMonitorThread === Thread.currentThread()) {
                        _geteventActive.value = false
                    }
                    if (geteventProcess === ownedProcess) {
                        geteventProcess = null
                    }
                    EvdevStream.destroyQuietly(ownedProcess)
                    reader.close()
                }

                Log.i(TAG, "getevent 监听已结束")
                // 非主动停止时（stdout 读到 EOF），把底层原始 stderr 透传到 UI
                if (geteventMonitorThread === Thread.currentThread()) {
                    val err = startedStream.latestStderr()
                    if (err.isNotBlank()) postToMain { onError?.invoke("底层 getevent 退出：$err") }
                }
                // _geteventActive 已在 finally 中置为 false，不在此处再次设置
            } catch (e: Exception) {
                Log.w(TAG, "getevent 监听异常: ${e.message}")
                if (started && geteventMonitorThread === Thread.currentThread()) {
                    _geteventActive.value = false
                }
                if (ownedProcess != null && geteventProcess === ownedProcess) {
                    geteventProcess = null
                }
                EvdevStream.destroyQuietly(ownedProcess)
                postToMain { onError?.invoke("监听异常: ${e.message?.take(40) ?: "未知错误"}") } // v6.11: 通知 UI
                KeyMappingLogger.logGeteventStatus(
                    active = false, detail = "异常: ${e.message}",
                    enterCode = enterCode,
                    deviceId = _currentDeviceId.value,
                    deviceName = KeyMappingLogger.deviceNameOverride ?: "设备#${_currentDeviceId.value}",
                )
            }
        }
        // v6.10: 在线程 start() 之前赋值，确保线程内所有权检查能正确通过
        myThread.isDaemon = true
        myThread.name = "getevent-monitor"
        geteventMonitorThread = myThread
        myThread.start()
    }

    fun stopGeteventMonitor() {
        _geteventActive.value = false
        // v6.11: 强制 destroy Shizuku 进程，解决 readLine() 忽略 interrupt 导致线程永不退出问题
        val proc = geteventProcess
        try { proc?.destroy() } catch (_: Exception) {}
        geteventProcess = null
        geteventMonitorThread?.interrupt()
        geteventMonitorThread = null
    }

    /**
     * 通过 Shizuku 获取 /dev/input/event* 设备列表
     */
    private fun getInputEventDevices(): List<String> {
        val devices = mutableListOf<String>()
        try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val result = ShizukuProcessRunner.run(
                method, arrayOf("sh", "-c", "ls /dev/input/event* 2>/dev/null")
            )
            if (!result.completed) {
                Log.w(TAG, "getevent: Shizuku 无法创建设备枚举进程 (Binder 可能已断开)")
                return devices
            }

            result.stdout.lines()
                .map { it.trim() }
                .filter { it.matches(Regex("/dev/input/event\\d+")) }
                .forEach { devices.add(it) }

            Log.d(TAG, "getevent 发现设备: $devices")
        } catch (e: Exception) {
            Log.w(TAG, "获取输入设备列表失败: ${e.message}", e)
        }
        return devices
    }

    /**
     * 解析 getevent -l / -lt 的一行输出，提取 Linux evdev 码与 HID usage。
     *
     * 关键修复：这里返回的是 [RawKeyEvent]（evdev 命名空间），不再把 Linux 键名/十六进制
     * 误当作 Android KeyEvent 码。转换由 [KeyCodeResolver.toAndroidRef] 显式完成。
     */
    private fun parseGeteventRaw(line: String, parser: KeyCodeResolver.GeteventLineParser): RawKeyEvent? {
        return try {
            parser.parse(line)
        } catch (e: Exception) {
            Log.w(TAG, "解析 getevent 行失败: ${e.message}")
            null
        }
    }

    // ============ 每设备持久化操作 v6.0 ============

    /**
     * 设置当前编辑中映射的源键值
     */
    fun setSourceKeyCode(code: Int) {
        val mappingId = _currentEditingMappingId.value
        if (mappingId > 0) {
            updateMappingSource(mappingId, code)
        }
    }

    /**
     * 设置当前编辑中映射的目标键值
     */
    fun setTargetKeyCode(code: Int) {
        val mappingId = _currentEditingMappingId.value
        if (mappingId > 0) {
            updateMappingTarget(mappingId, code)
        }
    }

    /**
     * 设置设备级启用锁定状态
     * 启用后映射激活且 UI 不可编辑
     */
    fun setEnabled(enabled: Boolean) {
        _enabled.value = enabled
        saveCurrentMapping()
    }

    fun saveLastDetected(code: Int) {
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putInt(KEY_LAST_DETECTED, code)?.apply()
    }

    fun getLastDetected(): Int =
        appContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.getInt(KEY_LAST_DETECTED, -1) ?: -1

    // ============ 键值解析（合并自定义字典） ============

    /**
     * 解析用户输入的键值（支持十进制、十六进制、英文名、反射 KeyEvent）
     * 合并内置字典和自定义字典
     */
    fun parseKeyCode(input: String): Pair<Int, String> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return Pair(-1, "")

        // 数值解析统一委托纯 JVM 解析器；超长数字/十六进制溢出时安全拒绝，避免手动输入崩溃
        val numeric = KeyCodeInputParser.parseNumeric(trimmed)
            ?: return Pair(-1, "")
        val isHex = trimmed.startsWith("0x", ignoreCase = true)
        val name = lookupCodeName(numeric)
        val label = when {
            name != null -> "$name ($numeric)"
            isHex -> "十六进制键值 ($numeric)"
            else -> "自定义键值 ($numeric)"
        }
        return Pair(numeric, label)

        // 英文名查找（先查内置字典，再查自定义字典）
        val upper = trimmed.uppercase().replace(" ", "_")
        val candidates = listOf(upper, "KEYCODE_$upper", "KEY_$upper", "BTN_$upper")
        for (c in candidates) {
            // 先查内置
            allNamesToCode[c]?.let { code ->
                return Pair(code, "$c ($code)")
            }
            // 再查自定义
            customNamesToCode[c]?.let { code ->
                return Pair(code, "[自定义] $c ($code)")
            }
        }

        // 反射 KeyEvent 类
        try {
            val field = KeyEvent::class.java.getDeclaredField(upper)
            val code = field.getInt(null)
            return Pair(code, "$upper ($code)")
        } catch (_: Exception) {}

        return Pair(-1, "无法识别: $trimmed")
    }

    /**
     * 查找键值名称（合并内置+自定义字典）
     */
    fun lookupCodeName(code: Int): String? {
        // 先查内置
        allCodesToName[code]?.let { return it }
        // 再查自定义
        customCodesToName[code]?.let { return it }
        return null
    }

    /**
     * 判断键值是否在已知字典中（内置或自定义）
     */
    fun isKnownKeyCode(code: Int): Boolean {
        return allCodesToName.containsKey(code) || customCodesToName.containsKey(code)
    }

    // ============ 键值注入管道 ============

    /** v6.5: 注入指定目标键值 (含日志记录) */
    fun injectTargetKey(targetCode: Int = _targetKeyCode.value) {
        if (targetCode <= 0) return

        val method = _availableInjectionMethod.value
        val devId = _currentDeviceId.value
        val devName = KeyMappingLogger.deviceNameOverride ?: "设备#$devId"
        Log.d(TAG, "注入目标键值: $targetCode, 方法: ${method.label}")

        when (method) {
            InjectionMethod.SHIZUKU -> injectViaShizuku(targetCode, devId, devName)
            InjectionMethod.ACCESSIBILITY -> injectViaAccessibility(targetCode, devId, devName)
            InjectionMethod.SHELL -> injectViaShell(targetCode, devId, devName)
            InjectionMethod.NONE -> {
                KeyMappingLogger.logInjection(
                    targetKeyCode = targetCode, method = "不可用",
                    success = false, detail = "无可用注入方式",
                    deviceId = devId, deviceName = devName,
                )
                injectViaShell(targetCode, devId, devName)
            }
        }
    }

    private fun injectViaShizuku(target: Int, devId: Long, devName: String) {
        injectionExecutor.execute {
            try {
                val method = Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
                method.isAccessible = true
                val result = ShizukuProcessRunner.run(method, arrayOf("input", "keyevent", target.toString()))
                val success = result.completed && result.combined.isBlank()
                if (success) {
                    Log.d(TAG, "Shizuku 反射注入成功: $target")
                    KeyMappingLogger.logInjection(
                        targetKeyCode = target, method = "Shizuku",
                        success = true, detail = "反射注入完成",
                        deviceId = devId, deviceName = devName,
                    )
                } else {
                    val detail = result.combined.trim().take(80)
                    Log.w(TAG, "Shizuku 注入失败($detail): $target, 回退到无障碍")
                    KeyMappingLogger.logInjection(
                        targetKeyCode = target, method = "Shizuku",
                        success = false, detail = "输出异常=$detail, 回退到无障碍",
                        deviceId = devId, deviceName = devName,
                    )
                    injectViaAccessibility(target, devId, devName)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Shizuku 反射注入异常: ${e.message}, 回退到无障碍")
                KeyMappingLogger.logInjection(
                    targetKeyCode = target, method = "Shizuku",
                    success = false, detail = "反射异常: ${e.message}, 回退到无障碍",
                    deviceId = devId, deviceName = devName,
                )
                injectViaAccessibility(target, devId, devName)
            }
        }
    }

    private fun injectViaAccessibility(target: Int, devId: Long, devName: String) {
        val service = accessibilityService
        if (service == null) {
            KeyMappingLogger.logInjection(
                targetKeyCode = target, method = "无障碍服务",
                success = false, detail = "无障碍服务未连接, 回退到Shell",
                deviceId = devId, deviceName = devName,
            )
            injectViaShell(target, devId, devName)
            return
        }
        val globalAction = matchGlobalAction(target)
        if (globalAction >= 0) {
            val success = service.performGlobalAction(globalAction)
            Log.d(TAG, "无障碍 GlobalAction 注入($target → action=$globalAction): $success")
            KeyMappingLogger.logInjection(
                targetKeyCode = target, method = "无障碍服务(GlobalAction)",
                success = success, detail = "GlobalAction=$globalAction, 结果=$success",
                deviceId = devId, deviceName = devName,
            )
            if (success) return
        } else {
            KeyMappingLogger.logInjection(
                targetKeyCode = target, method = "无障碍服务",
                success = false, detail = "键值$target 不支持GlobalAction, 回退到Shell",
                deviceId = devId, deviceName = devName,
            )
        }
        injectViaShell(target, devId, devName)
    }

    private fun injectViaShell(target: Int, devId: Long, devName: String) {
        injectionExecutor.execute {
            try {
                val pb = ProcessBuilder("input", "keyevent", target.toString())
                    .redirectErrorStream(true)
                val process = pb.start()
                // 统一以 stdout/stderr EOF 判定结束（与 Shizuku 远程进程保持同一契约）
                val output = try {
                    BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }.trim()
                } catch (_: Exception) { "" }
                try { process.destroy() } catch (_: Exception) {}
                val error = output.ifBlank { "" }
                val failed = error.contains("Error", ignoreCase = true) ||
                    error.contains("denied", ignoreCase = true) ||
                    error.contains("not found", ignoreCase = true)
                if (!failed) {
                    Log.d(TAG, "Shell 注入成功: $target")
                    KeyMappingLogger.logInjection(
                        targetKeyCode = target, method = "Shell(input keyevent)",
                        success = true, detail = "Shell注入完成",
                        deviceId = devId, deviceName = devName,
                    )
                } else {
                    Log.w(TAG, "Shell 注入失败: $error")
                    KeyMappingLogger.logInjection(
                        targetKeyCode = target, method = "Shell(input keyevent)",
                        success = false, detail = "错误=${error.take(80)}",
                        deviceId = devId, deviceName = devName,
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Shell 注入异常: ${e.message}")
                KeyMappingLogger.logInjection(
                    targetKeyCode = target, method = "Shell(input keyevent)",
                    success = false, detail = "异常: ${e.message}",
                    deviceId = devId, deviceName = devName,
                )
            }
        }
    }

    fun matchGlobalAction(code: Int): Int {
        return when (code) {
            4 -> AccessibilityService.GLOBAL_ACTION_BACK
            3 -> AccessibilityService.GLOBAL_ACTION_HOME
            187 -> AccessibilityService.GLOBAL_ACTION_RECENTS
            83 -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            80 -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            else -> -1
        }
    }

    fun supportsGlobalAction(code: Int): Boolean = matchGlobalAction(code) >= 0

    // ============ 防抖 ============

    /** 按源键维度防抖：不同映射键互不干扰，同一键在窗口内只触发一次。 */
    fun shouldDebounce(sourceKey: Int): Boolean = keyDebounce.shouldDebounce(sourceKey)

    fun resetDebounce() = keyDebounce.reset()

    // ============ 辅助工具 ============

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val service = "${context.packageName}/${KeyMappingService::class.java.name}"
        val enabledServices = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.contains(service) || enabledServices.contains(KeyMappingService::class.java.name)
    }

    fun openAccessibilitySettings(context: Context) {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        })
    }

    fun openDeveloperSettings(context: Context) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        })
    }

    // ============ v6.4: Linux→Android 键值反向解析 (.kl 文件) ============

    /** .kl 文件常用搜索路径 */
    private val klSearchPaths = listOf(
        "/system/usr/keylayout/",
        "/vendor/usr/keylayout/",
        "/odm/usr/keylayout/",
        "/product/usr/keylayout/",
    )

    /**
     * 加载系统 .kl 文件，构建 Linux→Android 键值映射
     * 通过 Shizuku Shell 或直接文件读取
     */
    /** 同步等待 .kl 映射加载完成（最多 3 秒），供 getevent 监听和手动解析使用 */
    private fun ensureKeyLayoutLoaded() {
        if (!keyLayoutLoaded) {
            loadKeyLayoutMappings()
            var waited = 0
            while (!keyLayoutLoaded && waited < 3000) {
                Thread.sleep(100)
                waited += 100
            }
        }
    }

    fun loadKeyLayoutMappings() {
        if (keyLayoutLoaded && linuxToAndroidMap.isNotEmpty()) return
        Thread {
            try {
                // 优先通过 Shizuku Shell 读取（可访问受保护的 /system 分区）
                if (hasShizukuPermission()) {
                    loadKlViaShizuku()
                }
                // 同时也尝试直接读取（可能部分路径可访问）
                loadKlDirect()
                keyLayoutLoaded = true
                Log.i(TAG, ".kl 文件解析完成: Linux→Android 映射 ${linuxToAndroidMap.size} 条")
            } catch (e: Exception) {
                Log.w(TAG, "加载 .kl 文件失败: ${e.message}")
                keyLayoutLoaded = true
            }
        }.start()
    }

    /**
     * 通过 Shizuku Shell 读取 .kl 文件
     */
    private fun loadKlViaShizuku() {
        for (path in klSearchPaths) {
            try {
                val method = Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
                method.isAccessible = true
                val result = ShizukuProcessRunner.run(
                    method, arrayOf("sh", "-c", "cat ${path}*.kl 2>/dev/null")
                )
                if (result.stdout.isNotBlank()) {
                    parseKlContent(result.stdout)
                }
            } catch (_: Exception) { /* 该路径不可读，继续下一个 */ }
        }
    }

    /**
     * 直接尝试读取 .kl 文件（适用于可公开访问的路径）
     */
    private fun loadKlDirect() {
        for (path in klSearchPaths) {
            try {
                val dir = java.io.File(path)
                if (!dir.exists() || !dir.isDirectory) continue
                dir.listFiles()?.filter { it.extension == "kl" }?.forEach { file ->
                    try {
                        parseKlContent(file.readText())
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) { /* 权限不足，继续 */ }
        }
    }

    /**
     * 解析 .kl 文件内容，提取 Linux→Android 键值映射
     * .kl 格式: key <linuxCode> <androidName> [flags...]
     * 例: key 760   F1
     */
    private fun parseKlContent(content: String) {
        // 关键修复: 使用设备 framework 的 KeyCodeFromString 解析 OEM 键名
        // （HONOR_SEARCH / NOTEPAD / APP1 / APP2 / VOICE_INPUT 等），
        // 旧实现只反射编译期 SDK 的 KeyEvent 常量，恰好把这批键全部跳过
        val parsed = KeyCodeResolver.parseKeyLayout(content) { name ->
            resolveAndroidKeyCodeName(name)
        }
        parsed.forEach { (linuxCode, androidCode) ->
            if (androidCode != linuxCode) {
                linuxToAndroidMap[linuxCode] = androidCode
                androidToLinuxMap[androidCode] = linuxCode
            }
        }
    }

    /**
     * 将 Android 键值名称解析为数值（仅 Android KeyEvent 命名空间）
     * 例: "KEYCODE_F1" → 131、"KEYCODE_HONOR_SEARCH" → 760
     */
    private fun resolveAndroidKeyCodeName(name: String): Int? {
        // 1. 内置 + 运行时扫描出的 Android 字典（已与 Linux 字典隔离）
        allNamesToCode[name]?.let { return it }
        // 2. 设备 framework 的原生解析（覆盖 OEM 扩展键名）
        val fromSystem = KeyEvent.keyCodeFromString(name)
        if (fromSystem > 0) return fromSystem
        // 3. 反射设备 KeyEvent 类的静态常量
        try {
            val field = KeyEvent::class.java.getDeclaredField(name)
            return field.getInt(null)
        } catch (_: Exception) {}
        return null
    }

    /**
     * v6.4: 将疑似 Linux 键值解析为对应的 Android 键值
     *
     * 工作流程:
     * 1. 先查运行时学习模式建立的 Linux→Android 映射
     * 2. 再查 .kl 文件解析的映射
     * 3. 都没找到则返回 null (该值可能是合法的 Android 键值或无法解析)
     *
     * @param suspectedLinuxCode 用户输入的键值（可能为 Linux 键值）
     * @return 对应的 Android KeyCode，解析失败返回 null
     */
    fun resolveLinuxKeyCode(suspectedLinuxCode: Int): ResolvedKeyCode? {
        // 已知的 Android 键值（含 OEM 745–763）无需做 Linux 转换
        if (isKnownKeyCode(suspectedLinuxCode)) return null

        // 1. 运行时学习模式建立的映射
        linuxToAndroidMap[suspectedLinuxCode]?.let { androidCode ->
            val name = lookupCodeName(androidCode) ?: "KEYCODE_UNKNOWN_$androidCode"
            return ResolvedKeyCode(androidCode, name, "学习模式", true)
        }

        // 2. 确保 .kl 文件已加载
        ensureKeyLayoutLoaded()

        // 3. .kl 文件映射
        linuxToAndroidMap[suspectedLinuxCode]?.let { androidCode ->
            val name = lookupCodeName(androidCode) ?: "KEYCODE_UNKNOWN_$androidCode"
            return ResolvedKeyCode(androidCode, name, ".kl 文件", true)
        }

        return null
    }

    /**
     * v6.4: 解析结果数据类
     */
    data class ResolvedKeyCode(
        val androidCode: Int,
        val androidName: String,
        val source: String,
        val isLinuxCode: Boolean
    )

    // ============ 常用键值列表 ============

    data class KeyCodeOption(val code: Int, val label: String, val description: String)

    fun getCommonKeyCodes(): List<KeyCodeOption> {
        val builtin = listOf(
            KeyCodeOption(4, "返回", "KEYCODE_BACK"),
            KeyCodeOption(3, "主页", "KEYCODE_HOME"),
            KeyCodeOption(187, "最近任务", "KEYCODE_APP_SWITCH"),
            KeyCodeOption(24, "音量+", "KEYCODE_VOLUME_UP"),
            KeyCodeOption(25, "音量-", "KEYCODE_VOLUME_DOWN"),
            KeyCodeOption(27, "相机", "KEYCODE_CAMERA"),
            KeyCodeOption(84, "搜索", "KEYCODE_SEARCH"),
            KeyCodeOption(83, "通知栏", "KEYCODE_NOTIFICATION"),
            KeyCodeOption(85, "播放/暂停", "KEYCODE_MEDIA_PLAY_PAUSE"),
            KeyCodeOption(87, "下一曲", "KEYCODE_MEDIA_NEXT"),
            KeyCodeOption(88, "上一曲", "KEYCODE_MEDIA_PREVIOUS"),
            KeyCodeOption(91, "静音", "KEYCODE_MUTE"),
            KeyCodeOption(120, "截屏", "KEYCODE_SYSRQ"),
            KeyCodeOption(223, "锁屏", "KEYCODE_SLEEP"),
            KeyCodeOption(265, "手电筒", "KEYCODE_FLASHLIGHT"),
            KeyCodeOption(171, "分屏", "KEYCODE_WINDOW"),
            KeyCodeOption(82, "菜单", "KEYCODE_MENU"),
            KeyCodeOption(221, "亮度+", "KEYCODE_BRIGHTNESS_UP"),
            KeyCodeOption(220, "亮度-", "KEYCODE_BRIGHTNESS_DOWN"),
        )

        // v6.2: 合并自定义键值字典，用户录入的键值自动出现在常用列表中
        val builtinCodes = builtin.map { it.code }.toSet()
        val customEntries = customCodesToName.map { (code, name) ->
            KeyCodeOption(code, name, "自定义键值")
        }.filter { it.code !in builtinCodes }

        return builtin + customEntries
    }

    /**
     * 荣耀磁吸键盘 / 触控板 OEM 特殊按键列表（Android KeyEvent 命名空间）。
     * 键值取自本机 framework.jar 的 KeyEvent 常量与
     * /system/usr/keylayout/Vendor_09c6_Product_0511.kl 实测映射，
     * 供用户直接点选，避免手输或依赖无障碍学习（这批键无法被无障碍捕获）。
     */
    fun getHonorSpecialKeyCodes(): List<KeyCodeOption> = listOf(
        KeyCodeOption(745, "语音输入法唤醒", "KEYCODE_VOICE_INPUT · evdev 230 · HID 000c0079"),
        KeyCodeOption(758, "麦克风开启/关闭", "KEYCODE_MIC_MUTE · evdev 176"),
        KeyCodeOption(759, "前置摄像头开启/关闭", "KEYCODE_CAMERA_FRONT · evdev 579 · HID 000c019f"),
        KeyCodeOption(760, "问号 / 荣耀搜索", "KEYCODE_HONOR_SEARCH · evdev 608 · HID 000c02c7"),
        KeyCodeOption(761, "打开笔记", "KEYCODE_NOTEPAD · evdev 609 · HID 000c02c8"),
        KeyCodeOption(762, "打开应用1（可自选）", "KEYCODE_APP1 · evdev 610 · HID 000c02c9"),
        KeyCodeOption(763, "打开应用2（可自选）", "KEYCODE_APP2 · evdev 611 · HID 000c02ca"),
        KeyCodeOption(746, "输入法动作", "KEYCODE_INPUTMETHOD_ACTION"),
        KeyCodeOption(756, "录屏", "KEYCODE_SCREEN_RECORD · evdev 576"),
        KeyCodeOption(757, "禁用/开启触摸板", "KEYCODE_TOUCHPAD · evdev 577"),
        KeyCodeOption(764, "触摸板状态", "KEYCODE_TOUCHPAD_REMIND"),
        KeyCodeOption(765, "锁屏", "KEYCODE_SCREEN_OFF · evdev 422"),
        KeyCodeOption(623, "触控板亮度+", "KEYCODE_TOUCHPAD_BRIGHTNESS_UP · evdev 232"),
        KeyCodeOption(624, "触控板亮度-", "KEYCODE_TOUCHPAD_BRIGHTNESS_DOWN · evdev 231"),
        KeyCodeOption(625, "触控板音量+", "KEYCODE_TOUCHPAD_VOLUME_UP · evdev 234"),
        KeyCodeOption(626, "触控板音量-", "KEYCODE_TOUCHPAD_VOLUME_DOWN · evdev 233"),
        KeyCodeOption(117, "左 Win / Command", "KEYCODE_META_LEFT · evdev 125"),
        KeyCodeOption(755, "手写笔双击", "KEYCODE_STYLUS_DOUBLE_CLICK · evdev 240"),
        KeyCodeOption(707, "屏幕翻转", "KEYCODE_SCREEN_FLIP · evdev 250"),
        KeyCodeOption(716, "单次触控", "KEYCODE_SINGLE_TOUCH · evdev 251"),
    )

    /**
     * 运行时完整 Android KeyEvent 常量表（含设备 framework 反射出的全部 OEM 扩展）。
     * 供 UI 搜索与点选；中文友好标签优先，其余回退到常量名。
     * 注意：仅 Android KeyEvent 命名空间，不含 Linux evdev / HID 码。
     */
    fun getAllRuntimeKeyCodeOptions(): List<KeyCodeOption> {
        val friendly = (getCommonKeyCodes() + getHonorSpecialKeyCodes()).associateBy { it.code }
        return allCodesToName.toSortedMap().map { (code, name) ->
            val f = friendly[code]
            KeyCodeOption(
                code = code,
                label = f?.label ?: name.removePrefix("KEYCODE_").replace('_', ' '),
                description = f?.description ?: name
            )
        }
    }
}
