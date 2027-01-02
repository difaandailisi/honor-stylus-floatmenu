# 实战 Bug 与修复档案（HONOR CGA-W00 / MagicOS）

> 适用范围：HandwritingPenBattery v3.0（`versionCode=10`）及后续版本。
> 记录来源：真机使用过程中的故障复现、ADB 只读转储、`getevent -t` 实测日志、架构守卫与纯 JVM 单测。
> 标注约定：**【实测】** 真机日志/转储可直接证明；**【推断】** 由多层证据交叉得出；**【未证实】** 仍待真机进一步验证。
> 文档索引见 [`README.md`](./README.md)；配套键值与输入栈文档见 [`honor-keycodes-complete.md`](./honor-keycodes-complete.md)、[`honor-magnetic-keyboard-adb-inventory.md`](./honor-magnetic-keyboard-adb-inventory.md)、[`honor-magnetic-keyboard-right-click.md`](./honor-magnetic-keyboard-right-click.md)。

---

## 1. 总览：从「现象」倒推「根因」

按 Shift Left 原则，每条修复都不止改当前代码，而是把同一类错误的拦截点前移到**架构/类型约束 → 单测与静态守卫 → AGENTS.md 不变量**三层。

| 编号 | 用户可见现象 | 根因层 | 修复入口 | 防回退守卫 |
|---|---|---|---|---|
| B01 | 真笔键值开关提示启动失败 `PROCESSHASNTEXITED` | Shizuku 远程 Process 状态 API | `keymap/ShizukuProcessRunner.kt`、`EvdevStream.kt` | ARCH-18 / ARCH-23 |
| B02 | `getevent` 报 `Usage: ...` 立刻退出 | 本机 `getevent` 只接受单个 `[device]` 参数 | `EvdevStream.start()` 固定 `arrayOf("getevent", "-t")` | ARCH-18 |
| B03 | 连续按键被吞 / 打 J 出现 `JJJJJJJJJ` / 全局卡顿 | 全局防抖 + 热路径同步 IO + 线程所有权混乱 | `KeyDebounce.kt`、`KeyMappingLogger.kt`、`KeyMappingManager.kt` | ARCH-19 / ARCH-20 / ARCH-22 |
| B04 | 745 有时能弹软键盘、有时关不掉 | `AccessibilityService` 无 WindowToken，`toggleSoftInput` 既 no-op 又反向切换 | `SoftKeyboardToggle.kt`、`SoftKeyboardHelper.toggleFromAccessibility` | ARCH-32 |
| B05 | 745 完全无响应 | 无障碍服务被系统/其他工具从 `enabled_accessibility_services` 中移除 | 文档排查清单 + UI 授权状态提示 | §3 固定排查顺序 |
| B06 | 760 按一次唤不出软键盘 | `KEYCODE_HONOR_SEARCH` 在 InputDispatcher 层被 MagicOS 消费，无障碍收到 0 次 | 明确不可用边界，改用 745 或 evdev 层替换 | `docs/rules/keymap-namespaces.md` |
| B07 | 自学习检测不到荣耀键盘特殊键 | `honor_keymapd` 持有 `EVIOCGRAB(1)`，内核不再给 `getevent` 分发事件 | 学习/监听前 `releaseEvdevDaemonIfRunning()` 并轮询确认释放 | ARCH-18 |
| B08 | 真笔手势开关点一下就自动弹回关闭 | Compose 受控 `Switch` 的 `_active` 在后台线程才置位 | `StylusKeyWatch.start()` 调用线程同步置位 | ARCH-15 |
| B09 | 长按 755 根本触发不了 | 笔身唯一键码 evdev 240 / Android 755 是瞬时键，无持续按住信号 | 删除 LONG，仅保留 DOUBLE / SINGLE | ARCH-25 |
| B10 | 误把 331 当笔身单击/长按键源 | 12,936 行日志中 `BTN_STYLUS=331` 出现 0 次 | 统一 `EVDEV_STYLUS_DOUBLE_CLICK=240` + `RealPenResolver` 门控 | ARCH-25 |
| B11 | 悬浮窗在应用内显示不完整、无法移动 | `WRAP_CONTENT` 宽度被软键盘压缩；关闭误挂在子 View | 固定 `CARD_WIDTH_DP=116f` + `ellipsize`，统一 `handleTouch` | ARCH-09 / ARCH-28 |
| B12 | 悬浮窗显示「手写笔 3」而不是「Pencil 3」 | 品牌脱敏函数过度剥离了产品系列名 | `DeviceDisplayNames.compact` 仅剥离 HONOR/HUAWEI/Magic/M，保留 Pencil 与代数 | ARCH-28 |
| B13 | 桌面小组件不显示手写笔电量 | 无电量读数的 `INPUT_DEVICE` 占满卡片行数 | `WidgetDeviceSelector.pickMulti/resolveSingle` 过滤无电量设备 | ARCH-33 |
| B14 | 映射规则卡片出现黑色粗阴影框 | 部分荣耀平板把 `3.dp` elevation 渲染成粗灰框 | 卡片 `elevation = 0.dp`，编辑态改 1.dp 主题色细边框 | ARCH-27 |
| B15 | 手写笔状态只会显示「充电中 / 非充电」 | 二元判定丢失使用态 | `StylusUsageStateTracker` 四态（充电优先、菜单可见=使用中、45s 宽限） | ARCH-29 |
| B16 | 卸载 App 后已配置好的规则全部消失 | Android 10+ 卸载清空私有目录，未声明脆弱数据保留 | `android:hasFragileUserData="true"` + 单一全量备份（schema v9） | ARCH-06 / ARCH-07 |
| B17 | 扫描不到已连接系统蓝牙的手写笔 | 已配对设备停止广播，`startScan` 看不到 | `addBondedDevices()` 合并 `getBondedDevices()` 并标「已配对」 | ARCH-30 |
| B18 | 平板严重发热 | **非本 App**：V+ 串流与合成占主因 | 只读诊断留档，不修改无关系统配置 | §6 诊断数据 |

---

## 2. 底层输入与 Shizuku 链路

### B01 / B02：`PROCESSHASNTEXITED` 与 `getevent Usage`

**现象**：打开「真笔键值开关悬浮菜单」或自学习时提示 `PROCESSHASNTEXITED`；修复后又出现 `Usage: getevent ...` 且监听立即退出。【实测】

**根因（两层叠加）**：

1. Shizuku `newProcess()` 返回的是远程 `Process` 包装，调用 `isAlive()` / `exitValue()` / `waitFor()` 会把服务端尚未退出当作异常 `process hasn't exited` 抛给客户端——**即使 `getevent` 正在正常运行**。
2. 本机 `getevent` 只接受单个可选 `[device]` 参数；旧代码向 `newProcess` 传入多个 `/dev/input/eventX` 时直接打印 Usage 后退出。【实测】

**修复**：

```kotlin
// keymap/ShizukuProcessRunner.kt —— 瞬时命令唯一入口，以 stdout/stderr EOF 判定结束
fun run(method: Method, command: Array<String>): Result {
    val process = method.invoke(null, command, null, null) as? Process
    return try {
        val out = process.inputStream.bufferedReader().use { it.readText() }
        val err = process.errorStream.bufferedReader().use { it.readText() }
        Result(out, err, true)
    } finally { EvdevStream.destroyQuietly(process) }
}
```

`EvdevStream.start()` 固定使用 `arrayOf("getevent", "-t")`，不传设备列表，不查询任何进程状态 API，以 `stdout.readLine()` 读到 EOF 作为进程退出的唯一事实源，并并发消费 stderr、给 400ms 启动宽限；失败时把原始 stderr 透传到 UI。

**防回退**：`ARCH-18`、`ARCH-23` 禁止整个 `keymap` 包（含本地 `Runtime.exec` / `ProcessBuilder`）出现 `isAlive()` / `exitValue()` / `waitFor()`；`ShizukuProcessRunnerTest`、`EvdevStreamTest` 覆盖。

### B03：按键被吞、重复按键、卡死

**现象**：连续按不同映射键时后一个被吞；打 `J` 出现 `JJJJJJJJJ`；长时分析按钮无反应；全局卡顿。【实测】

**根因**：三条独立缺陷叠加——

- 全局 300ms 防抖时间戳不区分源键，把不同键的连续按下当重复键吞掉；
- 按键热路径存在同步磁盘 IO 与每键新建线程，阻塞输入回调；
- 旧 `getevent` 监听线程退出时无条件写回 `_geteventActive=false`，可能拉回新线程的激活态。

**修复**：`KeyDebounce.shouldDebounce(sourceKey)` 按源键维度隔离；`KeyMappingLogger.writeLog` 仅内存入队，单后台线程每 200ms 批量落盘、5MB 轮转、写失败回填队首；`KeyMappingManager` 复用单一 `injectionExecutor` 与 `dbScope`；监听线程退出时校验 `geteventMonitorThread === Thread.currentThread()` 才写回状态。**745 软键盘动作跳过 300ms 通用防抖**，否则第二次按键会被吞。

**防回退**：`ARCH-19`、`ARCH-20`、`ARCH-22` + `KeyDebounceTest`、`EvdevStreamTest`。

### B07：自学习检测不到按键

**现象**：点击「自学习」后按任何荣耀特殊键都没有反应。【实测】

**根因**：`honor_keymapd` 若持有 `EVIOCGRAB(1)`，内核不再向 `getevent` 分发事件，`readLine()` 立刻结束。【实测】

**修复**：启动前调用 `KeyMappingManager.releaseEvdevDaemonIfRunning()` 发 SIGTERM，并**轮询等待进程真正消失**确认 grab 已松开，再启动 `getevent -t`。

---

## 3. 745 → 软键盘：为什么「有时能、有时不能」

### B04：状态判定与调用方式的根本错误

**现象**：745 按一次有时弹软键盘、有时没反应；弹出后再按一次关不掉。【实测】

**根因**：`AccessibilityService` 不是 Activity，没有 `ServedView` / `WindowToken`；Android S+ 的 `InputMethodManager.toggleSoftInput()` 要求调用方为当前 IME 焦点，因此在无障碍上下文里**既可能是 no-op，也可能在 IME 已显示时反向关闭**。再加上软键盘窗口异步出现/消失，按键后 200~400ms 内回读 `windows` 仍可能看到旧状态，连按两次会连续发两次 SHOW。

**修复（v3.0 契约）**：

1. 事实源：`AccessibilityService.windows` 中的 `AccessibilityWindowInfo.TYPE_INPUT_METHOD` 窗口（配置 `flagRetrieveInteractiveWindows`），窗口列表不可用时回退 2s TTL 本地缓存；
2. `SoftKeyboardToggle.decide(imeWindowVisible, nowMs)` 纯 JVM 收敛，350ms settle 窗口内上一次意图尚未在窗口树生效时忽略重复按键；
3. **SHOW**：`setShowMode(SHOW_MODE_IGNORE_HARD_KEYBOARD)` + `refocusEditableNode(service)`（失焦→重聚焦当前可编辑节点，由目标 App 自己的 `ImeFocusController` 发起 IME 显示），150ms 后复查补设 showMode；**绝不调用 `toggleSoftInput()`**；
4. **HIDE**：`setShowMode(SHOW_MODE_HIDDEN)`，400ms 后恢复 `SHOW_MODE_AUTO`，避免挡住用户主动点输入框。

### B05：服务开关本身也是状态的一部分

真机采集时一度发现 `settings get secure enabled_accessibility_services` 只剩荣耀全局写与 V+ 的服务，**本 App 的 `KeyMappingService` 不在列表里**。此时 `onKeyEvent()` 根本不会被调用，任何代码层修复都无从触发。【实测】

**745 固定排查顺序**（缺一不可）：

```bash
# ① 本App无障碍服务是否启用
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility | grep -i -A3 batteryanalyzer

# ② 有实体键盘时允许软键盘
adb shell settings get secure show_ime_with_hard_keyboard

# ③ 前台窗口是否是可编辑节点（V+ 串流 SurfaceView 不属于本链路）
adb shell dumpsys input_method | grep -E 'mShowInputRequested|mInputShown|mShowForced'
```

### B06：760 为什么永远做不到

实测 `onKeyEvent` 统计：745 收到 100 次，**760 收到 0 次**。`KEYCODE_HONOR_SEARCH`（evdev 608 / HID `000c02c7`）在 MagicOS `InputDispatcher` 层被消费，无障碍既收不到也无法拦截。因此把 760 设为「源键 → 弹出软键盘」原理上就走不通；若坚持用 760 触发，只能在 evdev 层把 608 改写成可达无障碍的标准键（如 `84 KEYCODE_SEARCH`）。

> 与 V+ 串流本地输入法的区别：V+ 的 `SurfaceView` 无 Android `InputConnection`，走的是 `Game.toggleKeyboard()` → `StreamView.setTextInputEnabled(true)` → `RemoteImeController.kt`，与本项目的系统 IME 弹出是两条链路。

### B07：745 诊断改为系统事实源（先诊断、不改动作）

CGA-W00 真机 `dumpsys input_method --dump-priority CRITICAL` 的 `mImeTrackerService#History` 存在 `TYPE_SHOW - STATUS_SUCCESS / STATUS_CANCEL / STATUS_TIMEOUT / STATUS_FAIL` 与 `reason=...`、`mCurClient`、`mInputShown` 字段（历史 `STATUS_CANCEL` 涉及 `PHASE_SERVER_ABORT_SHOW_IME_POST_LAYOUT`、`PHASE_CLIENT_REPORT_REQUESTED_VISIBLE_TYPES` 等）。→ 745 触发后由 `ImeDiagnostic.scheduleAfterToggle()` 在后台 350ms 结算点通过进程内 `ServiceManager.getService("input_method")` + `IBinder.dumpAsync` 按需读一次快照（限时 2500ms、1MB，不常驻轮询、不需要 adb/Shizuku），纯 JVM `ImeTrackerSnapshot.parse` 解析最近 8 条 `TYPE_SHOW` 与客户端状态并写入映射日志；诊断只读，不改变弹窗动作。对应 `ARCH-38`、`ImeTrackerSnapshotTest`。【真机取证】

### B16：多窗口「点击毫无反应」——745 转正后的规则迁移断层与同窗输入兜底

CGA-W00（3.0A）真机复现：无障碍服务在线、745 事件确实到达 `KeyMappingService.onKeyEvent`（`keyCode=745, scanCode=230`），但没有任何 `映射命中` 日志；导出 Room 库确认 `device_key_mappings` 只有一条被禁用的 `755→760`，**没有任何 745 规则**。根因是实验包用硬触发不写规则，3.0A 转正为正式规则链路后缺少一次性迁移，升级用户按 745 被静默放行。

同时暴露第二层缺陷：多窗口下用户只点击窗口而非具体输入框时，聚焦窗口内可能没有 `FOCUS_INPUT` 可编辑节点，旧逻辑直接返回「无可用输入节点」。修复为在同一聚焦窗口内回退找首个可见/可用/有有效尺寸的可编辑节点（`SoftKeyboardHelper.findEditableTargetWithSource` / `findFirstEditable`），日志标注 `来源=焦点|同窗首个`，**仍禁止跨窗口回退旧窗口**。

3.0B 落地：`KeyMappingManager.init` 调用一次性 `SoftKeyboardRuleMigration`（SharedPreferences 标记持久化；仅当全设备不存在任何 745 规则时，在实体键盘设备插入默认启用规则；已存在 745 规则含用户禁用状态绝不覆盖），并新增 `ARCH-48`、`SoftKeyboardRuleMigrationTest`。【真机取证 + 升级迁移】

**B17 · 控制中心「键值映射」总开关关闭后 745 仍弹软键盘**：3.0B 迁移在总开关关闭时仍插入默认启用的 745 规则，且 `MainViewModel` 只通过 `KeyMappingManager.applyEnabled(enabled)` 批量改写**当前设备**的 DB 行；进程启动时当前设备可能尚未确定（`deviceId=-1`），而 `getEnabledMappings()` 完全不读 DataStore 总开关，导致用户关闭总开关后按 745 依旧命中规则并弹出软键盘。3.0C 修复：`KeyMappingManager` 直接订阅 `PreferencesManager.keyMappingEnabled` 并新增 `setMasterEnabled`，`getEnabledMappings()` 出口统一经纯 JVM `KeyMappingGate.allowed` 门控；总开关关闭时迁移只写标记、不替用户默认启用 745；DB Flow 首次发射后不再回退旧内存列表。对应 `ARCH-49`、`KeyMappingGateTest`、不变量 39。【真机回归】

**B18 · 3.0D 全量代码复查七项缺陷**：72 个 Kotlin 文件 / 24,794 行静态复查定位并修复：① `KeyMappingManager.parseKeyCode` 裸 `toInt()/toInt(16)` 在手动输入超长数字时抛 `NumberFormatException`，改由纯 JVM `KeyCodeInputParser.parseNumeric` 安全拒绝；② 四张跨线程键值缓存 `customNamesToCode`/`customCodesToName`/`linuxToAndroidMap`/`androidToLinuxMap` 为普通 `mutableMapOf`，改 `ConcurrentHashMap`；③ `keyLayoutLoaded` 跨线程轮询非 volatile，补 `@Volatile`；④ `BleManager.startClassicDiscovery` 重复扫描未注销旧 `classicDiscoveryReceiver`，抽 `unregisterClassicDiscoveryReceiver()` 先注销再注册；⑤ `SoftKeyboardHelper.refocusEditableNode` 未在 `finally` 回收窗口根节点，补回收；⑥ `FloatingBatteryService.startMonitoring` 重复 `onStartCommand` 叠加无限采集协程，加 `monitoringStarted` 幂等门控；⑦ `MainViewModel` 切换设备时阈值 Flow 订阅未取消，改为先 `cancel()` 旧 job 再 `combine` 重建。对应 `ARCH-50`、`KeyCodeInputParserTest`、不变量 40。【静态复查 + 编译单测】

**B19 · 全屏/虚拟 display 窗口按 745 无法唤醒软键盘**：OpenWorkbench 等多窗口工作台为每个应用窗口创建独立 `VirtualDisplay`（本例 display 219–226），`mTopFocusedDisplayId` 随窗口切换漂移，`dumpsys window windows` 观察到 `InputMethod` 窗口位于 display 224 而焦点在 display 222。`SoftKeyboardHelper.isInputMethodWindowVisible` 原本跨所有 display 统计 `TYPE_INPUT_METHOD`，其他 display 的 IME 残留窗口会让 `SoftKeyboardToggle` 误判为「已显示」而走关闭分支；`collectCandidates` 也无 display 维度，可能跨虚拟 display 点到其他小窗。3.0E 修复：`InputWindowPolicy` 增加 `WindowEntry.displayId` 与 `imeVisibleOnDisplay`，`SoftKeyboardHelper` 以聚焦窗口 display 为锚，候选窗口与 IME 可见性均限定同 display；新增 `窗口判定: focusDisplay=...` 只读窗口清单诊断日志。对应 `ARCH-51`、`InputWindowPolicyTest`、不变量 41。【真机取证 + 待复现验证】

**B20 · YOYO 浮窗大屏按 745 无法关闭/反复打断软键盘**：CGA-W00 真机时序显示 `com.hihonor.magicvoice` 浮窗大屏下用户点输入框后 `ImeTracker` 已 `onShown`，但无障碍 `service.windows` 不暴露 `TYPE_INPUT_METHOD`（仅见 `t=1, p=com.tencent.wetype` 常驻辅助窗，软键盘隐藏时同样存在）；而 `com.honor.magicclaw` 大屏下 `t=2, p=com.tencent.wetype` 正常出现。`SoftKeyboardHelper.isInputMethodWindowVisible` 因此在 YOYO 场景恒为 false，745 反复走 SHOW 分支 `ACTION_CLICK` 输入框，把系统刚显示的 IME 用 `onCancelled at PHASE_CLIENT_APPLY_ANIMATION` 打断。3.1F 修复：`ImeTrackerSnapshot.parseInputShown` 仅提取系统 `mInputShown`（未读到返回 null 不猜测），`ImeDiagnostic.dumpInputShownSync` 按需同步读取；`SoftKeyboardHelper.toggleFromAccessibility` 仅在窗口树判定为 false 时用系统事实源交叉校验，再交给 `SoftKeyboardToggle.decide`。对应 `ARCH-52`、`ImeTrackerSnapshotTest`、不变量 42。【真机取证 + 待复现验证】

**B21 · YOYO 全屏按 745 既叫不出也关不掉软键盘**：3.1F 真机复测发现 `13:07:39.551` 系统已 `onShown`，但 `13:07:40.556` 按 745 时日志为 `imeWindow=false, inputShown=null, effective=false`，随后 `ACTION_CLICK` 触发 `onRequestShow ... onCancelled at PHASE_CLIENT_APPLY_ANIMATION` 打断 IME。两层根因：① CGA-W00 多虚拟 display 下 `dumpsys input_method --dump-priority CRITICAL` 膨胀到 4976 行 / 280KB，`mInputShown` 位于第 4870 行（97%），700ms 同步读取截断返回 `null`，而旧写法 `systemShown ?: visible` 把「未知」静默猜成「隐藏」，745 永远走 SHOW；② YOYO 全屏同时存在 `dialog_textView`（`clickable=false` 提示文本）与 `fw_va_fullscreen_txt_input`（真正输入栏，`clickable=true`），BFS 首个可编辑节点会命中前者，`ACTION_CLICK` 发出 `fromUser=false` 的 SHOW 被系统取消。3.1G 修复：新增纯 JVM `ImeVisibilityDecision.resolve` 融合系统 `mInputShown` > 窗口树 `TYPE_INPUT_METHOD=true` > `ImeVisibilityProbe.visibleHeightProbe`（反射 `getInputMethodWindowVisibleHeight()`，毫秒级）> 窗口树 `false` > `UNKNOWN`，`UNKNOWN` 直接 NO_OP 禁止猜隐藏；`findFirstEditable` 优先 `isClickable=true`，点击优先 `dispatchGesture` 真实触摸（`fromUser=true`），失败再回退 `ACTION_CLICK`；`dumpInputShownSync` 预算提升到 1800ms 并补读长/耗时日志。对应 `ARCH-53`、`ImeVisibilityDecisionTest`、不变量 43。【真机取证 + 待复现验证】

**B22 · YOYO 全屏焦点节点被遮挡导致模拟点击打空，且进程内 dumpAsync 恒为权限拒绝**：3.1G 实时日志显示连续失败时手势落点为 `来源=焦点` 的 `(1908, 2010.5)`，`dispatchGesture success=true` 但系统完全不发 `SHOW_SOFT_INPUT`；同窗口 `来源=同窗首个` 的 `(2343, 1678)` 则立刻 `onRequestShow fromUser true → onShown`，随后 745 正常 `onHidden`。同时 `ImeDiagnostic` 的进程内 `dumpAsync` 每次只返回 133 字节 / 1ms（缺少 `DUMP` 权限的拒绝文本），`mInputShown` 从未真正读到，导致 `curClient= inputShown=false recentShow=[]` 假阴性。3.1H 修复：新增纯 JVM `EditableNodePolicy.pick`，先过滤 `usable` 且中心点落在窗口/屏幕/输入法遮挡区之外的可编辑节点，再按「可点击+聚焦 > 可点击 > 聚焦 > 其它」排序，并输出 `选点: 来源=... center=(...)` 诊断；`ImeDiagnostic.dumpInputShownSync` 在短于 `MIN_REAL_DUMP_BYTES` 时改走 Shizuku 瞬时 `dumpsys input_method | grep -m1 mInputShown`。对应 `ARCH-54`、`EditableNodePolicyTest`、不变量 44。【真机取证 + 待复现验证】

---

## 4. 真笔手势与悬浮菜单

### B08 / B09 / B10：开关回弹、长按伪功能与错误键源

**B08**：受控 Compose `Switch` 的 `_active` 在后台线程置位，点击瞬间 `checked` 仍是 `false`，UI 立刻弹回；同时 `enabled = isHonor && env.shizukuGranted` 让未授权时开关变灰且没有任何失败原因。→ `start()` 在调用线程同步置位；`enabled = isHonor`，启动失败经 `StylusKeyWatch.lastError` 固定展示原因。【实测】

**B09 / B10**：本机 12,936 行 `getevent -l` 日志中**从未出现 `BTN_STYLUS=331`**，笔身唯一物理键码是 `HONOR Magic-Pencil 3 Keyboard` 的 `KEY_UNKNOWN`（evdev 240），经 `Vendor_09c6_Product_0506.kl` 的 `key 240 STYLUS_DOUBLE_CLICK` 映射为 Android 755。755 是系统识别双击后发出的**瞬时键**，不存在持续按住的长按信号。→ 彻底删除 LONG 选项；历史持久化 `stylus_menu_gesture=2` 由 `StylusTriggerGesture.fromId()` 回退默认双击；双击/单击统一由 `stylus/StylusGesture.kt` 的 `StylusGestureDetector` 在时间窗口上聚合（双击间隔 500ms、单击确认 550ms、异常长按上限 700ms、按手势 800ms 防抖）。【实测】

**菜单状态机**：真笔判定以系统 `honor_bt_pencil_connection_state >= 1` 为主、BLE 为辅，排除 A/C 模式伪造的 `conn=2`；`StylusSimulator` 是 `key_pencil_attach_state` / `attach_type` / `conn` 的唯一所有权人；手动切换后 5s 内看门狗不覆盖用户结果；禁止周期性盲目 `flipAttach` 制造 200ms 空窗闪烁。

**前台应用屏蔽名单**：同一笔身手势在笔记类 App 顺手、在游戏或 V+ 串流中易误触。→ 在「真笔键值开关悬浮菜单」卡片内增加屏蔽应用 UI：一键「添加当前前台应用」+ 手动输入包名 + 应用名/包名列表与移除；名单唯一持久化源为 DataStore `KEY_STYLUS_MENU_BLOCKED_APPS`，由 `MainActivity` 进程级订阅同步到 `StylusKeyWatch.setBlockedPackages()`；`handleGesture` 调用 `toggleMenu` 前经纯 JVM `StylusAppExclusion.isBlocked` 判定，前台包名由 `ForegroundPackageResolver.resolve()` 双通道解析（无障碍在线时读 `rootInActiveWindow.packageName`，否则 Shizuku 瞬时命令读 `topResumedActivity`），解析失败按不屏蔽处理且不停监听。对应 `ARCH-40`、`StylusAppExclusionTest`。

---

## 5. UI、悬浮窗与桌面小组件

### B11 / B12：悬浮窗截断、交互与显示名

- **应用内截断**：`TYPE_APPLICATION_OVERLAY` 用 `WRAP_CONTENT` 宽度时，软键盘弹出导致测量被压窄，设备名硬裁切。→ 固定 `CARD_WIDTH_DP=116f` 并给 TextView 配 `ellipsize=END`，状态字号下限 11.sp。【实测】
- **交互契约**：正确模型是「**长按关闭（900ms 零位移）、轻触即移动（2dp 阈值）**」，统一在 `FloatingBatteryService.handleTouch` 处理；曾把关闭挂在子 View 的 `OnLongClickListener` 上被父容器吞掉。拖动坐标同帧合并、每帧最多一次 `updateViewLayout`，窗口完整保留在屏幕内。【实测】
- **老 BUG：桌面主页/全屏应用下出现看不见的边界、无法移动**：`onCreate()` 一次性缓存 `displayMetrics.widthPixels/heightPixels`，并用 `status_bar_height`/`navigation_bar_height` 静态资源推导 `minY/maxY/maxX`；平板横屏（3200×2136，ROTATION_270）与竖屏、Launcher 与全屏应用切换时，这套边界与真实屏幕不符，一拖就被 clamp 到假边界。叠加旧版 `initialWindowX + dx` 绝对基准，撞边后基准错位，反向拖动跳变或卡死。→ 改为每次现取 `WindowManager.currentWindowMetrics`，只保证窗口完整落在屏幕内（不再减静态系统栏估算值），并把拖动与 clamp 抽为纯 JVM `util/FloatingWindowGeometry.kt` 增量累加状态机，geometry 只保存已 clamp 的真实停点；新增 `ARCH-35` 守卫与 6 项回归单测防回退。【真机取证 + 实测】
- **横竖屏/切应用仍漂移**：真机在完全不触摸屏幕时采样悬浮窗 `mAttrs`，`y` 仍从 `983 → 845 → 908` 自行变化，证明系统 `fitTypes=navigationBars captionBar systemOverlays` 会随 insets 重排窗口；且 `Service` 不是 Activity，系统不会自动回调 `onConfigurationChanged`，旋转后旧停点可能飞出屏幕。→ 显式 `registerComponentCallbacks` 并在配置变化时按相对比例重定位（`FloatingWindowGeometry.rescaleOnBoundsChanged`），`ACTION_DOWN` 只从真实停点 clamp，API 36+ 反射 `setFitTypes(0)` 关闭系统 insets 自动重排；新增 `ARCH-36` 守卫与 3 项回归单测。【真机取证 + 实测】
- **品牌脱敏**：用户纠正「不要显示『手写笔 3』，要显示『Pencil 3』」。`DeviceDisplayNames.compact` 仅剥离 HONOR / HUAWEI / Magic / M 品牌词，**保留 Pencil 系列名与代数**；数据库与 BLE 原始名保持不变。【实测】

### B13 / B14 / B15：小组件、卡片阴影与使用状态

- **桌面卡片不显示手写笔电量**：无 `battery_records` 的 `INPUT_DEVICE`（键盘/鼠标）占满有限行数，把 BLE 手写笔挤出可见区域。→ `WidgetDeviceSelector.pickMulti/resolveSingle` 过滤无电量读数设备，优先显示有电量的 BLE 手写笔，设备名同源走 `DeviceDisplayNames.shortName`。【实测】
- **映射卡片黑框阴影**：部分荣耀平板把 `3.dp` elevation 渲染成粗灰框。→ 卡片 `elevation = 0.dp`，编辑态改用 1.dp 主题色细边框；卡片用 `key(mapping.id)` 稳定重组。【实测】
- **手写笔状态**：`StylusUsageStateTracker` 四态判定（充电优先；悬浮菜单可见=使用中；菜单消失超 45s 宽限=待机中；模拟运行不采信伪造菜单），不再退化为 `isCharging` 二元判定。【实测】

### 首次引导与设置页精简

首次打开显示 4 页引导，讲清「无障碍服务 + Shizuku 授权」双层保护与控制中心「键值映射」总开关，由 DataStore `onboardingCompleted` 一次性门控，设置页可手动重看；设置页移除功能介绍、更新日志与分享应用模块，保留桌面小组件说明、授权、备份、软键盘、保活、关于与「重新查看新手引导」。【实测】

---

## 6. 性能、卡顿与发热排查

**按键热路径**：`KeyMappingLogger` 200ms 批量异步落盘 + 5MB 轮转，写失败回填队首；Shizuku/Shell 注入复用单一 `injectionExecutor`，DB 写复用单一 `dbScope`；按键热路径零同步 IO、零每键新建线程。

**平板发热结论（只读诊断）**：【实测】

| 指标 | 观测值 | 判读 |
|---|---|---|
| `com.limelight.qiin`（V+ 串流）CPU | 47% | 主因：串流与硬解 |
| `surfaceflinger` CPU | 31% | 主因：合成负载 |
| `com.batteryanalyzer`（本 App）CPU | 0.6% | 可忽略 |
| Wake Locks | size = 0 | 无长期持锁 |
| 常驻 alarm / getevent | 无 | 无常驻唤醒源 |
| 最高传感器温度 | `cpu-1-2-1` 86°C | 与串流/合成负载一致 |

结论：发热并非本 App 导致，不应为此改动本 App 保活策略或去关闭系统服务。

---

## 7. 持久化、扫描与版本

- **卸载丢配置**：Android 10+ 卸载默认静默清空私有目录，`AndroidManifest.xml` 必须声明 `android:hasFragileUserData="true"`；全量备份覆盖键值映射、偏好设置、手写笔设备、电量记录，带 schema 版本号，导入时校验版本与完整性，损坏文件不得覆盖现有配置。对应 `docs/rules/config-persistence.md`。
- **扫不到已连接蓝牙手写笔**：已配对外设会停止广播，`BleManager.startScan` 必须调用 `addBondedDevices()` 合并 `getBondedDevices()`，以 `isBonded` 标记并优先排序，UI 显示「已配对」及直连入口。
- **版本号同步**：`applicationId` 永久固定，`versionCode` 单调递增且为升级唯一依据，`versionName` 由 `versionCode` 按 `3.<minor><A-Z>` 单一派生（A–Z 逐版推进、每 5 次发布进位；`10→3.0`、`11→3.0A`），设置页读 `BuildConfig.VERSION_NAME`，发布只运行 `python scripts/next-version.py`。
- **多设备映射只有最后一台生效**：`KeyMappingManager.getEnabledMappings()` 原先只读 `_mappingsList`（当前打开的单设备），`KeyMappingService.onKeyEvent` 又只消费这个列表；控制中心还用单设备下拉，用户看不到其他设备的映射。且 `MainViewModel.setKeyMappingDeviceId()` 漏调 `switchToDevice()`，切换后运行态与 UI 指向不同设备。→ DAO 增 `getAllMappingsFlow()`，`KeyMappingManager` 订阅得到 `_allEnabledMappings` 作为全设备拦截事实源；`setKeyMappingDeviceId` 同步 `switchToDevice`；控制中心改为 `DeviceMappingStats.countByDevice` 多设备概览（每台显示规则数/启用数/生效状态，点击切换当前配置页）。对应 `ARCH-37`、`DeviceMappingStatsTest`。【真机取证 + 实测】
- **全量复查四项隐性缺陷**：① `StylusSimScreen` 在 Compose 组合线程同步 `getInstalledPackages(0)+loadLabel`，已屏蔽列表每次重组调 `getApplicationInfo`，造成进入页面卡顿 → 改为 `Dispatchers.IO` 一次性加载并缓存应用名映射；② 手动输入包名可绕过应用选择器把本 App 自身录入屏蔽名单，历史数据同样未过滤 → 手动分支增加 `BlockedAppPicker.isSelectable`，`MainActivity` 同步前剔除自身包名；③ `StylusKeyWatch.process` 启动线程写、UI 线程 `stop()` 读却无 `@Volatile`，启动瞬间关开关可能漏杀 `getevent` 进程 → 补 `@Volatile`；④ `KeyMappingLogger.writeLog` 在 `flushPendingEntries()` 清空队列与 `flushScheduled.set(false)` 之间存在丢失唤醒窗口，最后一条日志可能滞留内存 → `set(false)` 后双重检查并补调度。对应 `ARCH-45`、`AGENTS.md` 不变量 35。【静态复查 + 守卫验证】
- **745 唤出软键盘转正（推翻 2026-12-31 隐藏入口的旧结论）**：此前只试过 `toggleSoftInput` 与 `ACTION_CLEAR_FOCUS/ACTION_FOCUS`，重聚焦虽成功但系统不发新 `TYPE_SHOW`，于是按用户决定隐藏入口、保留底层代码。真机进一步取证发现 745 的系统语义是 `VOICE_INPUT`（`/dev/input/event13` evdev 230 → `Vendor_09c6_Product_0511.kl` `key 230 VOICE_INPUT` → `InputDispatcher` 发给前台 Activity → 前台 App 自己调起 HonorIME 语音识别），关键不在「谁强行拉起 IME」，而在**让前台 App 自己发起 SHOW**。→ 对聚焦窗口可编辑节点先 `ACTION_CLICK`，被拒则 `dispatchGesture` 点其 bounds 中心（配 `canPerformGestures="true"`），由前台 App 发出 `ORIGIN_CLIENT / SHOW_SOFT_INPUT` → `onShown`；隐藏走 `SHOW_MODE_HIDDEN` 并恢复 `AUTO`。真机覆盖备忘录/设置/图库/文件管理/荣耀浏览器/Edge Canary/WorkBuddy/MagicClaw 共 15/15 成功场景；桌面无节点时直接返回、不改系统开关。入口已恢复至「键值映射」页；能力边界为桌面与全屏 SurfaceView 串流界面无输入节点仍不可行，自建 overlay 输入窗仍被禁止。对应 `ARCH-44`、`AGENTS.md` 不变量 34。【真机取证】
- **多窗口下软键盘在旧窗口唤醒**：并排打开 A/B 两应用时，窗口列表原始顺序把旧窗口排在前面；`11:16:39.905` 前台判为 `com.tencent.workbuddy.app` 却点到旧窗口，`11:16:40.557` 发出 SHOW 的却是 `com.honor.magicclaw`。→ 排序与跨包名限制抽成纯 JVM 策略 `InputWindowPolicy.rank` / `focusedScope`：`isFocused` 绝对优先，存在聚焦窗口时只保留聚焦窗口与同包名子窗口（兼容 V+ 透明输入子窗），绝不跨包名回退；无聚焦窗口才按活跃包名优先。对应 `ARCH-47`、`InputWindowPolicyTest`、`AGENTS.md` 不变量 37。【真机取证 + 单测覆盖】
- **745 映射命中但软键盘完全弹不出 / 诊断恒为 `recentShow=[]`**：真机 logcat 显示 745 每次都命中映射 ID 1、`showMode=2→2(set=true)`、`show_ime_with_hard_keyboard=1`，却停在 `聚焦节点不可编辑(android.view.SurfaceView)`；`dumpsys window windows` 证实 V+ 前台有全屏 2136×3200 SurfaceView 与 131×131 透明子窗口两个 Game 窗口，`uiautomator dump` 仅 11 个节点且唯一 focused 节点是 SurfaceView。根因有两层：① `SoftKeyboardHelper.refocusEditableNode` 只看 `rootInActiveWindow`，漏掉其余应用窗口中的可编辑节点；② `ImeDiagnostic` 读取超时 250ms 短于完整 CRITICAL dump（约 126KB / 2021 行，History 段在约 880 行），导致日志假阴性。→ 改为遍历 `service.windows` 全部 `TYPE_APPLICATION` 窗口并检查 `isEditable`，读取超时放宽到 2500ms / 1MB。对应 `ARCH-39`、`ARCH-38` 超时守卫。能力边界：若前台无障碍树完全没有可编辑节点（V+ 未开启「本地输入法」时的纯 SurfaceView），App 侧无法仅凭无障碍唤起软键盘，须先由 V+ 自身进入输入状态。【真机取证 + logcat 实测】

---

## 8. 工程与构建环境坑

| 坑 | 正确做法 |
|---|---|
| Git Bash 下 `./gradlew` 报 `xargs: environment is too large for exec` | Windows 唯一构建入口：`gradlew.bat -p <项目根>`，不要精简环境变量规避 |
| 全量 `:app:testDebugUnitTest` 因 4 个 Robolectric 测试挂起 | 日常只跑纯 JVM 单测（见 `AGENTS.md` 不变量 13）；中断后先清残留 `java` test worker 进程树再重跑 |
| `StateFlow.distinctUntilChanged()` 编译报错 | 移除已废弃调用 |
| `remember` 放错父 composable / `LazyColumn` 脚本括号错位 | 状态 remember 移入使用它的 composable；映射列表回退 `Column` + `key(mapping.id)` |

---

## 9. 防回退机制（Shift Left）

本研究把踩过的坑前置为三层可重复验证的护栏：

1. **架构/类型约束**：`KeyRef(space, code)` 隔离 `AndroidKeyCode` / `EvdevCode` / `HidUsage`；`StylusGestureDetector`、`SoftKeyboardToggle`、`WidgetDeviceSelector`、`StylusUsageStateTracker`、`InputWindowPolicy`、`SoftKeyboardRuleMigration`、`KeyMappingGate`、`KeyCodeInputParser` 均为纯 JVM 状态机，不依赖 Android 运行时；跨线程键值缓存统一 `ConcurrentHashMap`。
2. **静态守卫与单测**：`python scripts/check-architecture.py` 共 56 项 blocking 检查（含 `ARCH-34` 文档一致性守卫、`ARCH-35/36` 悬浮窗动态边界与配置变化守卫、`ARCH-37` 多设备映射全局生效、`ARCH-38` 745 只读诊断与快照超时、`ARCH-39` 745 SHOW 多窗口可编辑节点搜索、`ARCH-40` 真笔悬浮菜单应用屏蔽、`ARCH-41` 快速纯 JVM 单测命令覆盖全量非 Robolectric 测试类、`ARCH-42` 屏蔽应用列表选择、`ARCH-43` 映射仓库进程级初始化、`ARCH-44` 745 软键盘转正与前台发起 SHOW、`ARCH-45` 全量复查四项防回退、`ARCH-46` 版本命名规则、`ARCH-47` 多窗口聚焦策略、`ARCH-48` 745 规则升级迁移与同窗输入兜底、`ARCH-49` 控制中心总开关唯一运行时门控、`ARCH-50` 全量复查七项防回退、`ARCH-51` 虚拟 display 聚焦范围与同 display IME 判定、`ARCH-52` YOYO 浮窗大屏 IME 系统 mInputShown 交叉校验、`ARCH-53` YOYO 全屏 IMM 高度探测与未知态 NO_OP 收敛、`ARCH-54` 遮挡安全选点与 mInputShown Shizuku 事实源兜底），纯 JVM 单测 23 类 / 114 项全绿；`ARCH-00` 守卫自测防止规则退化成假阴性。
3. **项目宪法**：`AGENTS.md` 不变量 1–44 固化单一真相源、线程所有权、键码语义与**调研范围边界**（拉取/反编译第三方 APK 必须先获明确授权），`docs/rules/` 四份专题规则按需核对。

---

## 10. 开源与合规边界

本目录随项目以 **MIT License** 开源，仅包含：

- 真机只读 ADB 查询（`dumpsys input`、`getevent -il`、`settings list`、`cat /system/usr/...`）得到的能力位、配置与运行态参数；
- `getevent -t` 原始按键流实测得到的键码与时序结论；
- 对 AOSP 公开文档与荣耀官方支持文档的引用与对照。

**不包含**：第三方 APK 反编译产物、设备序列号 / IMEI / MAC / 蓝牙配对码 / 个人网络地址、作者本机绝对路径与原始大体积转储日志。745 排查命令见 §3，完整输入栈采集命令见 [`honor-magnetic-keyboard-adb-inventory.md`](./honor-magnetic-keyboard-adb-inventory.md) §8 与 [`honor-keycodes-complete.md`](./honor-keycodes-complete.md) §7，可在同类设备上独立复现。
