# 本 App 如何查找、捕获与拦截映射手写笔/键盘键值（带源码详解）

> 数据来源：HONOR CGA-W00 / MagicOS 真机实测 + 本仓库源码逐行核对。
> 本文回答三个问题：**① 荣耀的「特殊格式」到底是什么；② App 怎样发现设备并找到键值；③ 找到之后怎样拦截、转换、映射并注入替换。**
> 与 [`honor-keycodes-complete.md`](./honor-keycodes-complete.md)（键值全表与实测证据）、[`rules/keymap-namespaces.md`](./rules/keymap-namespaces.md)（命名空间规则）配套阅读。

---

## 0. 先看结论：荣耀特殊格式有三层，不是一个

同一个物理按键在 Android 输入栈里有**三个互不相通的编号**，绝不能拿裸整数直接比较。这是本 App 所有键值逻辑的第一公理。

```text
HID Usage（EV_MSC MSC_SCAN，如 000c0079）
    │  内核 HID 驱动翻译
    ▼
Linux evdev code（EV_KEY 的 code 列，如 230 / 240 / 608）
    │  /system/usr/keylayout/Vendor_09c6_Product_*.kl 键布局翻译
    ▼
Android KeyEvent.keyCode（如 745 / 755 / 760，由设备 framework.jar 定义）
```

| 层 | 格式 | 真机样例（语音键） | 谁能看到 |
|---|---|---|---|
| ① HID Usage | `EV_MSC MSC_SCAN` 的 value 列，8 位十六进制 | `000c0079` | `getevent -t`、内核 |
| ② Linux evdev | `EV_KEY` 的 code 列，十六进制；等于 `KeyEvent.getScanCode()` | `230`（`00e6`） | `getevent -t`、`honor_keymapd`、内核 |
| ③ Android KeyEvent | 设备 `/system/framework/framework.jar` 的 OEM 常量 | `745`（`KEYCODE_VOICE_INPUT`） | 无障碍 `onKeyEvent`、`input keyevent`、普通 App |

**AOSP 与荣耀 OEM 的分界线**：`0–288` 是 AOSP 标准常量；`289–765` 是厂商扩展区，荣耀在 `framework.jar` 里定义了 133 个 OEM 常量，其中 745–765 是磁吸键盘/手写笔功能键，**AOSP 官方全部不存在**。因此编译期 SDK 的 `KeyEvent` 类里查不到它们，必须运行时从设备 framework 反射或用 `KeyEvent.keyCodeFromString()` 解析。

代码中的类型层隔离（`app/src/main/java/com/batteryanalyzer/keymap/KeyCodeResolver.kt`）：

```kotlin
enum class KeySpace {
    /** android.view.KeyEvent.keyCode（含厂商 OEM 扩展，如 HONOR_SEARCH=760） */
    ANDROID,
    /** Linux evdev KEY_* 码（对应 KeyEvent.scanCode） */
    EVDEV,
    /** HID Usage ID（来自 EV_MSC MSC_SCAN，如 000c02c7） */
    HID_USAGE,
}

data class KeyRef(val space: KeySpace, val code: Int) {
    init { require(code > 0) { "键值必须为正整数，实际为 $code ($space)" } }
    companion object {
        fun android(code: Int) = KeyRef(KeySpace.ANDROID, code)
        fun evdev(code: Int) = KeyRef(KeySpace.EVDEV, code)
        fun hidUsage(code: Int) = KeyRef(KeySpace.HID_USAGE, code)
    }
}
```

---

## 1. 荣耀的三种「特殊格式」逐层拆解

### 1.1 `getevent -t` 十六进制行格式

真机原始输出（语音键）：

```text
[ 12485.123] /dev/input/event13: 0004 0004 000c02c7   ← EV_MSC(0004) MSC_SCAN(0004) HID Usage
[ 12485.123] /dev/input/event13: 0001 00e6 00000001   ← EV_KEY(0001) code=230 value=1(DOWN)
[ 12485.130] /dev/input/event13: 0001 00e6 00000000   ← EV_KEY(0001) code=230 value=0(UP)
```

解析规则（`KeyCodeResolver.kt`）：时间戳可选，四列分别是 `设备路径 : type code value`，**全部是十六进制**；`type=0004, code=0004` 是 HID Usage，必须按设备路径记住，供紧随其后的 `EV_KEY` 行配对；`type=0001` 才是按键，`value=1` 表示 DOWN、`0` 表示 UP、`2` 表示 REPEAT。

```kotlin
private const val EV_KEY = 0x0001
private const val EV_MSC = 0x0004
private const val MSC_SCAN = 0x0004

private val EVENT_LINE = Regex(
    """^(?:\[\s*\d+\.\d+\]\s+)?(/dev/input/event\d+)\s*:\s*([0-9a-fA-F]+)\s+([0-9a-fA-F]+)\s+([0-9a-fA-F]+)\s*$"""
)

/** 有状态的 getevent 行解析器：按设备路径记住最近的 EV_MSC MSC_SCAN。 */
class GeteventLineParser {
    private val lastScanByDevice = mutableMapOf<String, Int>()

    fun parse(line: String): RawKeyEvent? {
        val match = EVENT_LINE.find(line.trim()) ?: return null
        val device = match.groupValues[1]
        val type = match.groupValues[2].toIntOrNull(16) ?: return null
        val code = match.groupValues[3].toIntOrNull(16) ?: return null
        val value = match.groupValues[4].toIntOrNull(16) ?: return null

        if (type == EV_MSC && code == MSC_SCAN) {
            lastScanByDevice[device] = value
            return null
        }
        if (type != EV_KEY) return null

        return RawKeyEvent(
            device = device,
            evdevCode = code,
            hidUsage = lastScanByDevice[device],
            isDown = value == 1, // 1=DOWN, 0=UP, 2=REPEAT
            rawLine = line,
        )
    }
    fun reset() = lastScanByDevice.clear()
}
```

### 1.2 系统 `.kl` 键布局格式

荣耀把 evdev 码翻成 Android 键名的规则写在 `/system/usr/keylayout/Vendor_09c6_Product_*.kl`，格式是 `key <evdevCode> <AndroidKeyName> [flags...]`：

```text
key 230  VOICE_INPUT
key 240  STYLUS_DOUBLE_CLICK     # Vendor_09c6_Product_0506.kl
key 608  HONOR_SEARCH
key 609  NOTEPAD
```

App 通过 `KeyCodeResolver.parseKeyLayout` 解析，并用设备 framework 的 `KeyEvent.keyCodeFromString()` 把 OEM 键名翻成整数：

```kotlin
private val KL_KEY_LINE = Regex("""^\s*key\s+(\d+)\s+([A-Za-z0-9_]+)""", RegexOption.MULTILINE)

fun parseKeyLayout(
    content: String,
    resolveAndroidName: (String) -> Int?,
): Map<Int, Int> {
    val result = LinkedHashMap<Int, Int>()
    for (match in KL_KEY_LINE.findAll(content)) {
        val evdevCode = match.groupValues[1].toIntOrNull() ?: continue
        val rawName = match.groupValues[2].uppercase()
        val androidCode = resolveAndroidName("KEYCODE_$rawName")
            ?: resolveAndroidName(rawName)
            ?: continue
        if (evdevCode > 0 && androidCode > 0) result[evdevCode] = androidCode
    }
    return result
}
```

调用方 `KeyMappingManager.parseKlContent` 的关键点是**补上 OEM 键名解析**，否则 `HONOR_SEARCH / NOTEPAD / VOICE_INPUT` 会被整批跳过：

```kotlin
private fun parseKlContent(content: String) {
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

private fun resolveAndroidKeyCodeName(name: String): Int? {
    allNamesToCode[name]?.let { return it }                 // 1. 内置 + 运行时字典
    val fromSystem = KeyEvent.keyCodeFromString(name)       // 2. 设备 framework 原生解析（覆盖 OEM）
    if (fromSystem > 0) return fromSystem
    try {                                                  // 3. 反射设备 KeyEvent 常量
        return KeyEvent::class.java.getDeclaredField(name).getInt(null)
    } catch (_: Exception) {}
    return null
}
```

`.kl` 文件的加载路径与双通道：

```kotlin
private val klSearchPaths = listOf(
    "/system/usr/keylayout/", "/vendor/usr/keylayout/",
    "/odm/usr/keylayout/", "/product/usr/keylayout/",
)

fun loadKeyLayoutMappings() {
    if (keyLayoutLoaded && linuxToAndroidMap.isNotEmpty()) return
    Thread {
        try {
            if (hasShizukuPermission()) loadKlViaShizuku()  // sh -c "cat ${path}*.kl"
            loadKlDirect()                                  // 直接 File.readText() 兜底
            keyLayoutLoaded = true
        } catch (e: Exception) { keyLayoutLoaded = true }
    }.start()
}
```

### 1.3 荣耀 OEM `KeyEvent` 常量（运行时反射）

编译期 SDK 不认识 745–765，所以 `KeyMappingManager.init` 调用 `loadRuntimeAndroidKeyCodes()` 扫描设备上的 `android.view.KeyEvent` 全部静态 `KEYCODE_*` 字段：

```kotlin
private fun loadRuntimeAndroidKeyCodes() {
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
}
```

内置字典同时固化了常用 OEM 键，供 UI 点选（`KeyMappingManager.getHonorSpecialKeyCodes()`）：

```kotlin
"KEYCODE_VOICE_INPUT" to 745, "KEYCODE_MIC_MUTE" to 758,
"KEYCODE_CAMERA_FRONT" to 759, "KEYCODE_HONOR_SEARCH" to 760,
"KEYCODE_NOTEPAD" to 761, "KEYCODE_APP1" to 762, "KEYCODE_APP2" to 763,
```

### 1.4 真机键码对照（速查）

| 功能 | HID Usage | Linux evdev | Android KeyEvent | 无障碍能否收到 |
|---|---|---|---|---|
| 磁吸键盘语音输入键 | `000c0079` | `230` | `745` `KEYCODE_VOICE_INPUT` | ✅ 能（745 软键盘链路的触发源） |
| 手写笔双击笔身 | — | `240` | `755` `KEYCODE_STYLUS_DOUBLE_CLICK` | ❌ 被 `InputDispatcher` 消费，只能走 evdev |
| 「?」/ 荣耀搜索 | `000c02c7` | `608` | `760` `KEYCODE_HONOR_SEARCH` | ❌ 被 `InputDispatcher` 消费 |
| 左 Win / Command | `000700e3` | `125` | `117` `KEYCODE_META_LEFT` | ✅ 能 |
| 打开笔记 | `000c02c8` | `609` | `761` `KEYCODE_NOTEPAD` | ❌ 只能 evdev |

> 排除项：本机 12,936 行 `getevent -l` 日志中从未出现 `BTN_STYLUS=331`；笔身唯一物理键源是 evdev 240（Android 755），且 755 是瞬时键、无长按信号。

---

## 2. 第一层：App 怎样「查找」设备

### 2.1 通过 `InputManager` 枚举已连接实体输入设备

`InputDeviceScanner.scanInputDevices()` 不扫描蓝牙配对，而是直接读 Android `InputManager.getInputDeviceIds()`——系统 InputReader/EventHub 已经维护了 USB、蓝牙 HID、2.4G、磁吸 Pogo Pin 的全部已连接设备。四层过滤：

```kotlin
val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
val deviceIds = inputManager.inputDeviceIds ?: return emptyList()
for (id in deviceIds) {
    val device = InputDevice.getDevice(id) ?: continue
    if (device.isVirtual) continue                                  // L1 跳过虚拟设备
    val hasRealInput = (device.sources and REAL_INPUT_SOURCES) != 0
    if (!hasRealInput) continue                                     // L2 跳过纯触摸设备
    if (device.isExternal) { addDevice(...); continue }             // L3 外接实体直接保留
    val isInternal = INTERNAL_DEVICE_PATTERNS.any { device.name.contains(it, true) }
    if (isInternal) continue                                        // L4a 主板内置黑名单
    val hasExternalKeyword = EXTERNAL_KEYWORDS.any { device.name.contains(it, true) }
    if (hasExternalKeyword) addDevice(...)                          // L4b 兼容 isExternal=false 的磁吸键盘
}
```

L4a 黑名单包含 `gpio-keys`、`pmic_`、`Button Jack`、`qpnp_pon`、`hall` 等；L4b 正向关键词包含 `keyboard`、`smart touch`、`magnetic`、`dock`、`logitech` 等，专门兼容部分荣耀磁吸键盘 `isExternal=false` 的 ROM 行为。产物 `InputDeviceSnapshot` 包含 `name / virtualMac / sources / vendorId / productId / deviceId`，用于 Room 的 `device_info` 表与规则归属。

### 2.2 BLE 扫描（手写笔电量通道）

手写笔的**电量**走 BLE：`BleManager` 扫描并合并 `getBondedDevices()`，通过 Battery Service (`0x180F`) 读数；这与键值通道彼此独立——磁吸键盘/手写笔按键不走 BLE，而走 `InputManager` 与 evdev。

### 2.3 通过 `getevent -t` 查看内核全部 `/dev/input/event*`

自学习与真笔监听需要绕过 Android 输入栈直接读内核事件，统一入口是 `EvdevStream.start()`：

```kotlin
/** 本机 getevent 只接受单个 [device]，故不带设备参数监控全部节点 */
internal fun command(): Array<String> = arrayOf("getevent", "-t")

fun start(method: Method): Started {
    val p = method.invoke(null, command(), null, null) as? Process
        ?: throw IllegalStateException("Shizuku newProcess 返回空进程")
    // 独立守护线程并发消费 stderr，避免管道填满把进程堵死
    ...
    if (!waitStartupGrace()) { p.destroy(); throw IllegalStateException("启动被取消") }
    // ★ 绝不调用 p.isAlive / p.exitValue / p.waitFor
    val count = listDevices(method).size
    return Started(p, BufferedReader(InputStreamReader(p.inputStream)), stderr, count)
}
```

**这里的硬不变量**（`ARCH-23`）：Shizuku 的 `newProcess()` 返回远程 `Process` 包装，调用 `isAlive()/exitValue()/waitFor()` 会把服务端的 `IllegalThreadStateException: process hasn't exited` 透出，导致 `PROCESSHASNTEXITED`。进程存活与否的**唯一事实源是 `stdout.readLine()` 是否读到 EOF**。瞬时命令统一走 `ShizukuProcessRunner.run()`，同样遵守这条契约。

**本机 `getevent` 参数表坑**：传两个及以上 `/dev/input/event*` 会直接打印 `Usage: getevent ...` 并退出；不带设备参数才会监控全部节点，并在每行前输出 `/dev/input/eventX:` 前缀。

### 2.4 `EVIOCGRAB` 互斥：先释放 `honor_keymapd`

荣耀系统守护进程 `honor_keymapd` 会持有 `EVIOCGRAB(1)`，此时内核不会向 `getevent` 分发事件，自学习会「检测不到任何按键」。`KeyMappingManager.startGeteventMonitor()` 启动前先优雅释放：

```kotlin
fun releaseEvdevDaemonIfRunning(): Boolean {
    if (!hasShizukuPermission()) return false
    val method = Shizuku::class.java.getDeclaredMethod("newProcess",
        Array<String>::class.java, Array<String>::class.java, String::class.java)
    val pid = ShizukuProcessRunner.run(method, arrayOf("pidof", "honor_keymapd"))
        .stdout.trim().split(Regex("\\s+")).firstOrNull() ?: return false
    val killOk = ShizukuProcessRunner.run(method, arrayOf("kill", "-TERM", pid)).completed
    if (killOk) {
        repeat(10) {   // 只发 SIGTERM 不代表 grab 已释放，轮询至进程真正消失
            if (ShizukuProcessRunner.run(method, arrayOf("pidof", "honor_keymapd"))
                    .stdout.trim().isBlank()) return true
            Thread.sleep(100)
        }
    }
    return killOk
}
```

---

## 3. 第二层：App 怎样「查找/学习」键值

### 3.1 路径 A：无障碍 `onKeyEvent`（普通键 + 745）

`app/src/main/res/xml/accessibility_service_config.xml` 声明了按键过滤能力：

```xml
<accessibility-service
    android:accessibilityFlags="flagDefault|flagRequestFilterKeyEvents|flagRetrieveInteractiveWindows"
    android:canRequestFilterKeyEvents="true"
    android:canRetrieveWindowContent="true"
    android:canPerformGestures="true" />
```

`KeyMappingService.onKeyEvent(event)` 拿到的是 **Android KeyEvent 空间**的 `keyCode` 与 `scanCode`。为什么 745 走这条路径、760 不行？真机统计 `745` 到达无障碍 100 次、`760` 为 0 次——MagicOS `InputDispatcher` 在入队前把 760 消费掉并路由到荣耀搜索，755 同样到不了无障碍。**因此 745 能映射成软键盘开关，760 不能。**

### 3.2 路径 B：`getevent` 底层自学习（被系统消费的 OEM 键）

`KeyMappingManager.startLearnMode()` 会同时启动 `getevent` 底层监听（捕获首个可转换按键后立即停止）：

```kotlin
fun startLearnMode(target: LearnTarget = LearnTarget.SOURCE, mappingId: Long = 0L) {
    _learnTarget.value = target
    _learnModeActive.value = true
    ...
    startGeteventMonitor(
        stopAfterFirstCapture = true,
        ignoreDebounce = true,
        onError = { msg -> Log.w(TAG, "学习模式底层监听未启动（无障碍学习仍可用）: $msg") },
    )
}
```

监听线程的核心循环——**关键是把 evdev 码显式经 `.kl` 转成 Android 码，绝不让 Linux 码混入数据库**：

```kotlin
ensureKeyLayoutLoaded()
val lineParser = KeyCodeResolver.GeteventLineParser()
while (_geteventActive.value && geteventMonitorThread === Thread.currentThread()) {
    val line = reader.readLine() ?: break
    val raw = parseGeteventRaw(line, lineParser) ?: continue
    if (!raw.isDown) continue
    val evdevCode = raw.evdevCode ?: continue

    val androidRef = KeyCodeResolver.toAndroidRef(raw, linuxToAndroidMap)
    Log.i(TAG, "getevent 捕获: evdev=$evdevCode, hidUsage=${raw.hidUsage?.toString(16)}, android=${androidRef?.code}")
    if (androidRef != null) {
        onKeyDetected(androidRef, raw)      // 只写入 Android KeyEvent 空间
        onCaptured?.invoke(androidRef.code)
    } else {
        Log.w(TAG, "getevent evdev=$evdevCode 无 .kl → Android 映射，该键可能无法在无障碍层替换")
    }
    if (enterCode > 0 || stopAfterFirstCapture) { stopGeteventMonitor(); break }
}
```

`toAndroidRef` 的保守策略：只有 `.kl` 明确给出映射时才返回 `KeyRef.android`，否则返回 `null`：

```kotlin
fun toAndroidRef(raw: RawKeyEvent, linuxToAndroid: Map<Int, Int>): KeyRef? {
    val evdev = raw.evdevCode ?: return null
    return linuxToAndroid[evdev]?.let { KeyRef.android(it) }
}
```

`onKeyDetected()` 同时建立 `Linux(scanCode) ↔ Android(keyCode)` 双向映射，供运行时跨命名空间匹配与 evdev 规则导出：

```kotlin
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
    if (_learnTarget.value == LearnTarget.TARGET && ref.space != KeySpace.ANDROID) return
    _lastDetectedKey.value = androidCode
    saveLastDetected(androidCode)
    if (scanCode > 0 && androidCode > 0 && scanCode != androidCode) {
        linuxToAndroidMap[scanCode] = androidCode
        androidToLinuxMap[androidCode] = scanCode
    }
    if (!isKnownKeyCode(androidCode)) {
        registerCustomKeyCode(androidCode, "KEYCODE_UNKNOWN_$androidCode", "自动学习录入")
    }
}
```

### 3.3 命名空间安全的匹配（杜绝 760 与 760 的数值巧合误命中）

历史上 `sourceKeyCode` 用裸 Int 存储，导致 Android 760 与 Linux evdev 760 数值巧合误命中。`KeyCodeResolver.coerceStoredSource` + `matchesSource` 把匹配规则收敛为显式空间判断：

```kotlin
fun coerceStoredSource(
    storedCode: Int, knownAndroidCodes: Set<Int>, linuxToAndroid: Map<Int, Int>,
): KeyRef? {
    if (storedCode <= 0) return null
    if (storedCode in knownAndroidCodes) return KeyRef.android(storedCode)
    if (storedCode in linuxToAndroid) return KeyRef.evdev(storedCode)
    return KeyRef.android(storedCode)   // 用户手输的新 OEM 键仍按 Android 空间对待
}

fun matchesSource(
    source: KeyRef, androidKeyCode: Int, evdevScanCode: Int, linuxToAndroid: Map<Int, Int>,
): Boolean = when (source.space) {
    KeySpace.ANDROID -> source.code == androidKeyCode
    KeySpace.EVDEV -> {
        val mapped = linuxToAndroid[source.code]
        if (mapped != null) mapped == androidKeyCode
        else evdevScanCode == source.code
    }
    KeySpace.HID_USAGE -> false         // 无障碍层拿不到 HID usage，无法直接匹配
}
```

供无障碍服务调用的封装（`KeyMappingManager.matchesSourceKey`）：

```kotlin
fun matchesSourceKey(sourceKeyCode: Int, keyCode: Int, scanCode: Int): Boolean {
    val ref = KeyCodeResolver.coerceStoredSource(
        sourceKeyCode, knownAndroidKeyCodes(), linuxToAndroidMap
    ) ?: return false
    return KeyCodeResolver.matchesSource(ref, keyCode, scanCode, linuxToAndroidMap)
}
```

---

## 4. 第三层：存储、拦截与注入替换

### 4.1 规则存储：Room `device_key_mappings`

`app/src/main/java/com/batteryanalyzer/model/DeviceKeyMapping.kt`：

```kotlin
@Entity(tableName = "device_key_mappings", ...)
data class DeviceKeyMapping(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: Long,                       // FK → DeviceInfo.id
    val sourceKeyCode: Int = -1,              // Android KeyEvent 空间
    val targetKeyCode: Int = -1,              // SHOW_SOFT_KEYBOARD 动作可为 -1
    val isEnabled: Boolean = false,
    val injectionMethod: String = "",
    val actionType: String = ACTION_KEY,      // KEY 或 SHOW_SOFT_KEYBOARD
    ...
) {
    companion object {
        const val ACTION_KEY = "KEY"
        const val ACTION_SHOW_SOFT_KEYBOARD = "SHOW_SOFT_KEYBOARD"
        fun isRuleReady(m: DeviceKeyMapping): Boolean =
            m.sourceKeyCode > 0 && (m.actionType == ACTION_SHOW_SOFT_KEYBOARD || m.targetKeyCode > 0)
    }
}
```

DAO 的**全设备 Flow** 是运行时拦截的唯一事实源（`AppDatabase.kt`）：

```kotlin
@Query("SELECT * FROM device_key_mappings ORDER BY id ASC")
fun getAllMappingsFlow(): Flow<List<DeviceKeyMapping>>
```

### 4.2 初始化与门控：`KeyMappingManager.init`

由 `MainActivity.onCreate` 与 `KeyMappingService.onServiceConnected` 共同调用，进程级幂等（`@Volatile initialized` + `synchronized`）：

```kotlin
fun init(context: Context) {
    if (initialized) return
    synchronized(this) {
        if (initialized) return
        ...
        loadRuntimeAndroidKeyCodes()      // 反射设备 framework 的 OEM 常量
        loadKeyLayoutMappings()           // 解析 .kl 建立 evdev → Android
        initShizuku()
        refreshCustomKeyCodes()
        // 全设备规则由 Room Flow 自动推送，不随 UI 当前选中设备变化
        repository?.keyMappingDao?.getAllMappingsFlow()?.let { flow ->
            dbScope.launch { flow.collect { rows ->
                _allEnabledMappings.value = rows.filter { it.isEnabled }
                allMappingsLoaded = true
            } }
        }
        // 控制中心总开关直接订阅 DataStore（单一事实源）
        dbScope.launch {
            val prefsMgr = PreferencesManager(appCtx)
            prefsMgr.keyMappingEnabled.distinctUntilChanged().collect { masterEnabled = it }
            migrate745SoftKeyboardRule(appCtx)
        }
        initialized = true
    }
}
```

`KeyMappingGate` 统一门控出口——总开关关闭时任何规则都不触发（含 745 软键盘）：

```kotlin
fun getEnabledMappings(): List<DeviceKeyMapping> {
    val source = if (allMappingsLoaded) _allEnabledMappings.value
                 else _mappingsList.value.filter { it.isEnabled }
    return KeyMappingGate.allowed(
        masterEnabled,
        source.filter { DeviceKeyMapping.isRuleReady(it) },
    )
}
```

### 4.3 运行时拦截分发：`KeyMappingService.onKeyEvent`

这是「查找 → 拦截 → 映射」的最终执行点（只处理 `ACTION_DOWN`）：

```kotlin
override fun onKeyEvent(event: KeyEvent): Boolean {
    val keyCode = event.keyCode
    val scanCode = event.scanCode
    if (event.action != KeyEvent.ACTION_DOWN) return false

    // 模式 1：自学习，吞掉事件并调用 onKeyDetected(keyCode, scanCode)
    if (KeyMappingManager.learnModeActive.value) {
        KeyMappingManager.onKeyDetected(keyCode, scanCode)
        return true
    }

    // 模式 2：映射，全设备已启用规则 + 总开关门控
    val enabledMappings = KeyMappingManager.getEnabledMappings()
    if (enabledMappings.isEmpty()) return false

    for (mapping in enabledMappings) {
        if (KeyMappingManager.matchesSourceKey(mapping.sourceKeyCode, keyCode, scanCode)) {
            if (mapping.actionType == DeviceKeyMapping.ACTION_SHOW_SOFT_KEYBOARD) {
                if (!SoftKeyboardHelper.hasPhysicalKeyboard(applicationContext)) return false
                val result = SoftKeyboardHelper.toggleFromAccessibility(this)
                ImeDiagnostic.scheduleAfterToggle()   // 只读 IME 诊断
                return true                            // 拦截原键
            }
            if (KeyMappingManager.shouldDebounce(mapping.sourceKeyCode)) return true
            KeyMappingManager.injectTargetKey(mapping.targetKeyCode)
            return true                                // 拦截原键值行为
        }
    }
    return false                                       // 放行其他键值
}
```

要点：
- **防抖按源键维度隔离**（`KeyDebounce`，300ms），不用全局时间戳，避免连续按不同键互相吞掉；软键盘动作走 `SoftKeyboardToggle` 的收敛窗口，跳过通用防抖，否则「按一次开、再按一次关」的第二次会被吞。
- **745 软键盘动作**：`SoftKeyboardHelper` 不硬调系统 `toggleSoftInput()`，而是对聚焦窗口里可见、可用、未被遮挡、可点击的输入节点派发真实触摸/点击，让前台 App 自己发起 `SHOW_SOFT_INPUT`；状态由系统 `mInputShown` / IMM 可见高度 / 无障碍窗口树交叉校验，探测全部失败时 NO_OP。详见主 README「745 语音键弹出软键盘」与 [`field-bugs-and-fixes.md`](./field-bugs-and-fixes.md) B16–B22。

### 4.4 三层注入管道（把目标键「替换」进去）

`KeyMappingManager.injectTargetKey()` 按优先级选择注入方式，失败逐级回退，所有注入串行化到 `key-injection` 单线程池：

```kotlin
private fun refreshInjectionMethod() {
    _availableInjectionMethod.value = when {
        hasShizukuPermission() -> InjectionMethod.SHIZUKU
        _adbAuthorized.value -> InjectionMethod.SHELL
        accessibilityService != null -> InjectionMethod.ACCESSIBILITY
        else -> InjectionMethod.NONE
    }
}

fun injectTargetKey(targetCode: Int = _targetKeyCode.value) {
    if (targetCode <= 0) return
    when (_availableInjectionMethod.value) {
        InjectionMethod.SHIZUKU -> injectViaShizuku(targetCode, ...)
        InjectionMethod.ACCESSIBILITY -> injectViaAccessibility(targetCode, ...)
        InjectionMethod.SHELL -> injectViaShell(targetCode, ...)
        InjectionMethod.NONE -> injectViaShell(targetCode, ...)
    }
}
```

- **Shizuku**：`ShizukuProcessRunner.run(method, arrayOf("input", "keyevent", target.toString()))`，兼容所有键值；失败回退无障碍。
- **无障碍 GlobalAction**：`matchGlobalAction()` 仅支持返回(4)、主页(3)、最近任务(187)、通知栏(83)、快捷设置(80)；其余回退 Shell。
- **Shell**：`ProcessBuilder("input", "keyevent", target.toString())` 兜底。

另有 `exportEvdevRules()`：只导出源为 `EVDEV` 且目标能反查到 `EVDEV` 的规则，供 `honor_keymapd` 使用，**严禁把 Android KeyEvent 码当 evdev 码导出**。

---

## 5. 特例：手写笔 755 为什么不走上面的映射链路

用户问「手写笔的键值」，最直接的答案是：**真笔笔身键走的是一条独立通道，不走无障碍映射表**。

原因：`755`（evdev `240`）和 `760`（evdev `608`）一样被 MagicOS 在 `InputDispatcher` 消费，`AccessibilityService.onKeyEvent` 收不到。因此 App 用 `StylusKeyWatch` 直接读 evdev 原始流：

```kotlin
val started = EvdevStream.start(newProcess)
val parser = KeyCodeResolver.GeteventLineParser()
while (_active.value) {
    val line = started.stdout.readLine() ?: break
    val raw = parser.parse(line) ?: continue
    val code = raw.evdevCode ?: continue
    // 笔身唯一键源为 evdev 240（Android 755）；DOWN/UP 都要参与手势聚合
    if (code != StylusGestureDetector.EVDEV_STYLUS_DOUBLE_CLICK) continue
    recordEvent(code, raw.isDown)
    val hit = detector.onKey(code, raw.isDown, System.currentTimeMillis()) ?: continue
    handleGesture(hit, appCtx, onStatus)
}
```

`handleGesture()` 依次过三道门控，再调用 `StylusSimulator.toggleMenu(appCtx)`：

1. **`RealPenResolver.hasRealPen`**：App BLE 已连，或系统 `connection_state >= 1` 且当前 conn 不是我们伪造的（A/C 模式伪造期间不得作为真笔证据）；
2. **`StylusAppExclusion.isBlocked`**：前台包名在用户屏蔽名单中时只记录并放行，不停止监听（切到其他应用仍须生效）；
3. **`StylusGestureDetector`**：纯 JVM 状态机，在 evdev 240 的 DOWN/UP 时间序列上聚合「双击 / 单击」——短按抬起后 500ms 内出现第二次 DOWN 判双击并撤销待确认单击，单击确认窗口 550ms，异常长按上限 700ms，按手势 800ms 防抖。**755 是瞬时键，不存在长按信号，因此没有长按手势**。

---

## 6. 全链路一图看懂

```text
物理按键（手写笔 755 / 键盘 745、760…）
  │
  ├── HID Usage (MSC_SCAN) ──→ Linux evdev code        [getevent -t / EvdevStream]
  │                                   │
  │                          .kl 键布局翻译            [KeyCodeResolver.parseKeyLayout]
  │                                   ▼
  │                       Android KeyEvent.keyCode     [framework.jar OEM 常量 745–765]
  │                                   │
  │        ┌──────────────────────────┴──────────────────────────┐
  │        │                                                     │
  │  无障碍 onKeyEvent                                     evdev 原始流
  │  (普通键、745)                                     (755、760 等被系统消费的键)
  │        │                                                     │
  │  学习: onKeyDetected(keyCode, scanCode)      学习: GeteventLineParser
  │        │                                          → toAndroidRef(.kl)
  │        │                                          → onKeyDetected(KeyRef.android)
  │        └──────────────┬──────────────────────────────────────┘
  │                       ▼
  │             Room device_key_mappings（全设备 getAllMappingsFlow）
  │                       │
  │              KeyMappingGate（控制中心总开关唯一门控）
  │                       │
  │        ┌──────────────┴───────────────┐
  │        │                              │
  │  映射运行时                       真笔悬浮菜单（独立通道）
  │  matchesSourceKey → 软键盘动作     StylusKeyWatch(evdev 240)
  │  或 injectTargetKey 三层注入        → StylusGestureDetector
  │  (Shizuku → GlobalAction → Shell)  → RealPenResolver + 屏蔽名单
  │                                     → StylusSimulator.toggleMenu
```

---

## 7. 关键源码索引与自证方法

| 环节 | 文件 |
|---|---|
| 三空间类型隔离、`.kl` 解析、`getevent` 行解析、匹配规则 | `keymap/KeyCodeResolver.kt` |
| `getevent -t` 启动器、EOF 存活契约 | `keymap/EvdevStream.kt` |
| Shizuku 瞬时命令执行器 | `keymap/ShizukuProcessRunner.kt` |
| `InputManager` 设备发现与四层过滤 | `keymap/InputDeviceScanner.kt` |
| `.kl` 加载、OEM 常量反射、自学习、规则存储、注入管道 | `keymap/KeyMappingManager.kt` |
| 无障碍按键过滤、运行时拦截分发 | `keymap/KeyMappingService.kt`、`res/xml/accessibility_service_config.xml` |
| 总开关门控、745 规则迁移、安全数值解析 | `util/KeyMappingGate.kt`、`util/SoftKeyboardRuleMigration.kt`、`util/KeyCodeInputParser.kt` |
| 按源键维度防抖 | `keymap/KeyDebounce.kt` |
| 规则实体与 DAO Flow | `model/DeviceKeyMapping.kt`、`data/AppDatabase.kt` |
| 真笔独立通道与手势状态机 | `stylus/StylusKeyWatch.kt`、`stylus/StylusGesture.kt`、`stylus/RealPenResolver.kt` |

纯 JVM 单测可直接离线复核核心解析与匹配逻辑：`KeyCodeResolverTest`、`EvdevStreamTest`、`KeyDebounceTest`、`KeyMappingGateTest`、`KeyCodeInputParserTest`、`SoftKeyboardRuleMigrationTest`、`RealPenResolverTest`、`StylusGestureDetectorTest`，完整命令见 `AGENTS.md` 不变量 13。

真机只读复核命令（需 Shizuku 或 ADB）：

```bash
getevent -il                                          # 查看所有输入设备与键码能力
getevent -t                                           # 实时查看 HID Usage / evdev 三元组
cat /system/usr/keylayout/Vendor_09c6_Product_0511.kl # 查看键盘 .kl 映射
cat /system/usr/keylayout/Vendor_09c6_Product_0506.kl # 查看手写笔 .kl 映射
dumpsys input | grep -i keylayout                      # 核对系统实际加载的键布局
```
