# HandwritingPenBattery 开发约定

> 本文件是项目的宪法。每一次改动前先读它，改完必须跑 `python scripts/check-architecture.py` 与 `:app:testDebugUnitTest`。
> **Windows 构建入口唯一**：一律通过 `gradlew.bat` 执行 Gradle，禁止在 Git Bash 用 `./gradlew`。
> 参考范式：`paperfly-stage-main/AGENTS.md` 与 `docs/rules/ui-interactions.md` —— 把踩过的坑固化成不变量，让机器替人拦截回退。

## 单一事实源与不可变设计不变量

1. **键码命名空间隔离**：`AndroidKeyCode`、`EvdevCode`、`HidUsage` 是三套独立坐标，禁止直接比较或混存。所有解析统一走 `keymap/KeyCodeResolver.kt` 的 `KeyRef` / `KeySpace` / `matchesSourceKey`；相同的数字在不同命名空间里含义不同，禁止出现 `keyCode == code || scanCode == code` 这类裸匹配。
2. **KeyEvent 常量以运行时反射为准**：静态字典只保留 AOSP 基线常量（`KEYCODE_STYLUS_BUTTON_PRIMARY=308` / `SECONDARY=309` / `TERTIARY=310` / `TAIL=311`、`KEYCODE_SCREENSHOT=318`）；所有 OEM 扩展（>288）由 `loadRuntimeAndroidKeyCodes()` 从本机 `framework.jar` 反射生成，禁止手写 OEM 数字到静态基线表。已知错值 334–337、120 不得复活。
3. **真笔判定单一真相源**：以系统 `Settings.Global.honor_bt_pencil_connection_state >= 1` 为主、App 自身 BLE GATT 连接为辅；必须区分「系统真值」与「我们为模拟临时写入的 conn」，清理时不得把系统真值 `conn=2` 抹成 0。UI 禁用门控、B 模式启动条件、真笔键值触发门控全部复用同一个 `RealPenState` 判定，禁止各屏各写一套。
4. **悬浮菜单状态机单一所有权**：`StylusSimulator` 是唯一写 `key_pencil_attach_state` / `attach_type` / `conn` 的模块。禁止周期性盲目 `flipAttach` 制造 200ms 反向空窗；菜单显示态改为事件驱动，只在观测到球消失时补一次最小跳变。任何动效禁止「先归零/瞬移，再启动另一段动画」。真笔键值监听开关（`StylusKeyWatch`）独立于 A/B/C 模式与页面生命周期，状态由全局 `StateFlow` 持有，禁止在 `DisposableEffect.onDispose` 自动停止；真笔键值手动切换后 5 秒内看门狗不得覆盖结果。
5. **特权写操作可还原**：所有对 `Settings.Global` 的修改必须记录原值并在退出时还原；`forcedConnOriginal == -1` 时禁止还原成 0。
6. **用户配置持久化边界**：所有用户配置（键值映射、偏好设置、手写笔设备、电量记录）必须纳入带 schema 版本号的单一全量备份/恢复通道；`AndroidManifest.xml` 必须声明 `android:hasFragileUserData="true"`。禁止新增只存在私有目录、无法导出的配置。
7. **UI 设计 token 单一入口**：`ui/theme/AppColors.kt` 是唯一视觉事实源。屏幕与组件中禁止裸 `Color(0x...)`、魔数 `dp`、散落 `RoundedCornerShape`；统一低饱和主色、中性背景、间距刻度 4/8/12/16/24dp、统一圆角与三级字号。参照纸飞机：克制配色、共享材质、细边框、不用统一白底图标。
8. **体积护栏**：禁止引入 `androidx.compose.material:material-icons-extended`（35.7 MB AAR / 87.5 MB jar，实际只用 60 余图标）。图标走 `material-icons-core` + 自定义 `VectorDrawable`；新增依赖前先评估 dex 增量。
9. **电量悬浮窗交互与显示名契约**：交互模型是「长按关闭（900ms 零位移）、轻触即移动（2dp 阈值）」，手势统一在 `FloatingBatteryService.handleTouch` 处理，禁止把关闭挂在子 View 的 `OnLongClickListener`（会被父容器消费吞掉）。拖动坐标同一帧合并、每帧最多一次 `updateViewLayout`，窗口完整保留在屏幕内。悬浮窗显示名必须经 `util/DeviceDisplayNames.compact` 剥离 HONOR/HUAWEI 品牌前缀，禁止对原始设备名直接 `take(10)` 截断；数据库与 BLE 原始名保持不变。
10. **映射动作与选择器契约**：映射有效性统一由 `DeviceKeyMapping.isRuleReady()` 判定（软键盘动作无 `targetKeyCode` 仍有效）；`getEnabledMappings()`、备份恢复、UI 启用校验必须复用它，禁止各自写 `sourceKeyCode > 0 && targetKeyCode > 0`。「弹出软键盘」动作 (`ACTION_SHOW_SOFT_KEYBOARD`) 仅在 `SoftKeyboardHelper.hasPhysicalKeyboard()` 为真时触发，由 `InputDeviceScanner` 复用外部实体过滤链判定。键值选择器默认填入 `LearnTarget.SOURCE`（原始键值），禁止默认 `TARGET`。schema 变更必须递增 `@Database version` 并注册正式 Migration。
11. **构建入口唯一（Windows）**：Gradle 一律通过 Windows 原生 `gradlew.bat` 启动，且**必须显式带 `-p <项目根>`**（避免调用方工作目录不是项目根时报 `Directory ... does not contain a Gradle build`）。禁止在 Git Bash 调用 `./gradlew`：其 POSIX 启动脚本用 `xargs -n1` 解析 JVM 参数，会话环境变量超过 Windows exec 上限时会报 `xargs: environment is too large for exec`，Gradle 根本不会启动。不要通过精简环境变量或加 `gradle.properties` 参数规避，须从入口消除。
12. **后台构建中断后必须清残留进程**：中断 `:app:testDebugUnitTest` 会留下僵尸 `java` test worker 持有任务锁（表现为后续构建日志永远停在 `> Task :app:testDebugUnitTest`、`binary/*.bin` 为 0 字节且 `--stop` daemon 无效）。恢复前先用进程树核对并终止残留的 `gradlew` 客户端 / daemon / test worker 链，再重跑。
13. **单测分层运行**：全量 `:app:testDebugUnitTest` 包含 4 个 Robolectric 集成测试（加载 163 MB `android-all-instrumented`，`BatteryAlertIntegrationTest` 模拟 Compose Activity），在本机可能长时间挂起。日常改动的快速验证只跑纯 JVM 单测（当前 17 个类 / 77 项）：`--tests com.batteryanalyzer.keymap.KeyCodeResolverTest --tests com.batteryanalyzer.keymap.EvdevStreamTest --tests com.batteryanalyzer.keymap.KeyDebounceTest --tests com.batteryanalyzer.keymap.ShizukuProcessRunnerTest --tests com.batteryanalyzer.keymap.SoftKeyboardToggleTest --tests com.batteryanalyzer.model.DeviceKeyMappingTest --tests com.batteryanalyzer.stylus.RealPenResolverTest --tests com.batteryanalyzer.stylus.StylusGestureDetectorTest --tests com.batteryanalyzer.stylus.StylusUsageStateTest --tests com.batteryanalyzer.util.BlockedAppPickerTest --tests com.batteryanalyzer.util.DeviceDisplayNamesTest --tests com.batteryanalyzer.util.DeviceMappingStatsTest --tests com.batteryanalyzer.util.FloatingWindowGeometryTest --tests com.batteryanalyzer.util.ImeTrackerSnapshotTest --tests com.batteryanalyzer.util.StylusAppExclusionTest --tests com.batteryanalyzer.util.VersionNamingTest --tests com.batteryanalyzer.widget.WidgetDeviceSelectorTest`。新增纯 JVM 单测类必须同步加入本命令，由 `ARCH-41` 守卫校验。
15. **受控开关状态所有权（真笔键值监听）**：`StylusKeyWatch.start()` 必须在调用线程同步置 `_active.value = true`（Compose `Switch` 是受控组件，后台线程才置位会导致点击瞬间立刻回弹），并在启动前调用 `KeyMappingManager.releaseEvdevDaemonIfRunning()` 释放 `honor_keymapd` 的 `EVIOCGRAB(1)`。异步失败时停止监听、回弹开关，并通过 `lastError` 固定展示具体原因，禁止静默关闭。
14. **无障碍唤软键盘契约（已由 27 取代，保留原理说明）**：`ACCESSIBILITY` 上下文不是 Activity，拿不到聚焦 View 的 WindowToken，且 Android S+ 的 `InputMethodManager.toggleSoftInput()` 要求调用方为当前 IME 焦点（`getServedViewLocked()` 非空），因此单独调用恒为 no-op 或反向关闭。实现契约以第 27 条为准：`SoftKeyboardHelper.toggleFromAccessibility(service)` + `SoftKeyboardToggle`，显示走 `SHOW_MODE_IGNORE_HARD_KEYBOARD` + `refocusEditableNode(service)`，隐藏走 `SHOW_MODE_HIDDEN` 并延迟恢复 AUTO，**显示分支禁止 `toggleSoftInput()`**。OEM 键 760（evdev 608）被 MagicOS 在 InputDispatcher 层消费，无障碍 `onKeyEvent` 永远收不到，不能作为运行时映射触发源；745 语音键是可用触发源，且必须确认本服务仍在 `enabled_accessibility_services` 中，UI 提供一键配置入口。旧的 `showFromAccessibility` 入口已移除，禁止在文档或代码中复活。

16. **底层 evdev 监听唯一入口**：自学习与真笔监听启动 `getevent -t` 必须复用 `keymap/EvdevStream.start()`。**真机实测（HONOR CGA-W00）本机 `getevent` 只接受单个 `[device]` 参数**，传入 2 个及以上 `/dev/input/event*` 会直接打印 `Usage: getevent ...` 并立即退出；正确写法是 `getevent -t` **不带设备参数**，由系统打开全部节点并在每行输出 `/dev/input/eventX:` 前缀。禁止在调用点拼接设备列表。**Shizuku `newProcess()` 返回远程 Process 包装，调用 `isAlive()` / `exitValue()` / `waitFor()` 会把服务端 `process hasn't exited` 当作异常透出（即使 getevent 正在正常运行）**，因此启动器禁止查询进程状态，须并发消费 stderr、给 400ms 启动宽限，并以 `stdout.readLine()` 读到 EOF 作为进程退出的唯一事实源，失败时把原始 stderr 透传到 UI。释放 `honor_keymapd` 后必须轮询等待进程真正消失，确认 EVIOCGRAB 已松开。对应守卫 `ARCH-18`。

17. **Shizuku 瞬时命令唯一入口**：所有 `newProcess` 瞬时命令（pidof/kill/input/settings/ls/cat）统一经 `keymap/ShizukuProcessRunner.run()`，以 stdout/stderr EOF 判定结束；**整个 `keymap` 包禁止 `isAlive()` / `exitValue()` / `waitFor()`**（包括本地 `Runtime.exec` 与 `ProcessBuilder`，避免同类错误在热路径复发）。对应守卫 `ARCH-23`、`ShizukuProcessRunnerTest`。
18. **按键防抖按源键维度**：`KeyMappingManager.shouldDebounce(sourceKey)` 必须按源键值隔离，禁止全局时间戳；全局 300ms 会吞掉连续按下的不同映射键。对应守卫与 `KeyDebounceTest`。
19. **监听状态写回所有权**：`getevent` 监听线程退出时，只有在 `geteventMonitorThread === Thread.currentThread()` 时才允许把 `_geteventActive` 置 false，`geteventProcess` 也仅在引用相等时清空，防止旧线程拉回新线程激活态。对应守卫 `ARCH-21`。
20. **按键热路径零同步 IO / 零每键新建线程**：`KeyMappingLogger.writeLog` 只做内存入队，单后台线程按 200ms 批量落盘；`KeyMappingManager` 的 Shizuku/Shell 注入复用单一 `injectionExecutor`，DB 写复用单一 `dbScope`。对应守卫 `ARCH-20`。
21. **UI 与数据不变量**：UI 禁止裸 `Color(0x...)`（全部走 `AppColors.kt` token）、字号下限 11.sp、快捷入口禁用态必须给原因或引导（对应 `ARCH-02/19/22`）；电量写缓冲失败必须回填队首；SINGLE 通道只由主电量 collect 独占写库；悬浮窗刷新条件必须包含设备名变化；BLE 连接状态按实际 MAC 而非选中 ID 写库。
22. **真笔双击/单击单一键源与单一状态机**：本机笔身唯一物理键码是 evdev 240（Android 755；`getevent -l` 显示 `KEY_UNKNOWN`，`.kl` 映射为 `STYLUS_DOUBLE_CLICK`），12,936 行真机日志中从未出现 `BTN_STYLUS=331`，**禁止把 331 作为触发源**；755 是系统识别双击后发出的瞬时键，无持续按住信号，**禁止提供长按手势**，旧持久化值 2 由 `fromId()` 回退到默认双击。双击/单击由纯 JVM `stylus/StylusGesture.kt`（`StylusGestureDetector`）在 240 的 DOWN/UP 时间序列上聚合（双击间隔 500ms、单击确认窗口 550ms、异常长按上限 700ms、按手势 800ms 防抖），`StylusKeyWatch` 只做事件翻译、实时采样与真笔门控，禁止散写 `evdevCode == 240` 之类硬判断；用户选择持久化到 DataStore 并纳入全量备份。对应 `ARCH-25`、`StylusGestureDetectorTest`。
23. **首次引导与设置页精简**：`OnboardingScreen` 仅在 `PreferencesManager.onboardingCompleted == false` 时自动出现，完成/跳过后由 DataStore 标记永久不再自动弹出（设置页可手动重看）；引导必须讲清「无障碍服务 + Shizuku 授权」双层保护与控制中心「键值映射」总开关。设置页只保留实用入口（蓝牙阈值、控制中心、显示设置、桌面小组件说明、权限与注入状态、全量备份、软键盘、后台保活、免责声明与关于），移除静态功能介绍、更新日志与分享应用模块。对应 `ARCH-24/26`。
24. **悬浮窗宽度与品牌脱敏单一入口**：`TYPE_APPLICATION_OVERLAY` 窗口禁止 `WRAP_CONTENT` 宽度（应用内软键盘弹出时测量会被压窄，导致设备名硬裁切），固定 `CARD_WIDTH_DP` 并给 TextView 配 `ellipsize`；设备显示名统一经 `DeviceDisplayNames.shortName/compact` 剥离 HONOR/HUAWEI 与 Magic/M 品牌词，**保留 Pencil 系列名与代数（如 `Pencil 3`）**，悬浮窗与小组件同源。对应 `ARCH-28`、`DeviceDisplayNamesTest`。
24b. **悬浮窗边界与拖动几何不变量**：禁止在 `FloatingBatteryService.onCreate()` 缓存 `displayMetrics.widthPixels/heightPixels` 或用 `status_bar_height`/`navigation_bar_height` 静态资源推算「安全区」；每次拖动/更新必须现取 `WindowManager.currentWindowMetrics`，只约束窗口完整落在当前屏幕内。拖动增量必须经纯 JVM `util/FloatingWindowGeometry.kt` 累加，geometry 只保存已 clamp 的真实停点，禁止「初始窗口坐标 + 累计位移」再裁剪（撞边后基准错位，表现为桌面主页/全屏应用下出现看不见的边界、反向拖动跳变或卡死）。`Service` 不是 Activity，必须显式 `registerComponentCallbacks` 并在 `onConfigurationChanged` 中按比例重定位（纯 JVM `rescaleOnBoundsChanged`），`ACTION_DOWN` 只从真实停点 clamp、不从 `params.x/y` 盲重置；API 36+ 反射调用 `setFitTypes(0)` 关闭系统按 insets 自动重排窗口，避免切桌面/全屏应用时窗口被悄悄挪走。对应 `ARCH-35/36`、`FloatingWindowGeometryTest`。
29. **桌面小组件只显示有电量读数的设备**：`INPUT_DEVICE` 键盘/鼠标无 `battery_records`，必须由纯 JVM `WidgetDeviceSelector.pickMulti/resolveSingle` 过滤，避免占据有限卡片行数把 BLE 手写笔挤出可见区域。对应 `ARCH-33`、`WidgetDeviceSelectorTest`。
25. **扁平卡片与手写笔使用状态**：映射卡片 `elevation` 必须为 0.dp（部分荣耀平板把 3.dp 渲染成粗灰框），编辑态改用 1.dp 主题色边框；手写笔「充电中 / 使用中 / 待机中 / 未连接」由纯 JVM `StylusUsageStateTracker` 判定（悬浮菜单可见=使用中，菜单收起且超 45s 宽限无活动=待机中；充电优先且模拟运行时不采信伪造菜单），禁止退化为 `isCharging` 二元判定。对应 `ARCH-27/29`、`StylusUsageStateTest`。
26. **已配对设备与版本号单一事实**：系统已连接蓝牙的外设会停止广播，扫描启动必须调用 `addBondedDevices()` 合并 `getBondedDevices()`，以 `isBonded` 标记并优先排序，UI 显示「已配对」及直连入口；`app/build.gradle.kts` 的 `versionName` 与设置页关于版本文本必须同步修改。对应 `ARCH-30/31`。
27. **745 软键盘 toggle 单一事实源**：软键盘动作必须「按一次打开、再按一次关闭」，状态取自 `AccessibilityService.windows` 的 `TYPE_INPUT_METHOD` 窗口并经纯 JVM `SoftKeyboardToggle` 收敛（350ms settle 窗口防异步状态滞后）；显示走 `SHOW_MODE_IGNORE_HARD_KEYBOARD` + 重聚焦可编辑节点，隐藏走 `SHOW_MODE_HIDDEN` 并延迟恢复 AUTO；**无障碍显示分支禁止调用 `InputMethodManager.toggleSoftInput()`**（既可能 no-op 也可能反向关闭）；该动作跳过 300ms 通用防抖，否则第二次按键会被吞。对应 `ARCH-32`、`SoftKeyboardToggleTest`。
28. **调研范围边界**：用户提出「看某应用怎么用某键」时，默认只基于本项目代码、本机已有日志/文档与公开资料分析；**拉取或反编译第三方 APK、启动后台调研任务前必须先获得明确授权**，不得自行扩大范围。
30. **多设备映射运行时事实源与控制中心概览**：`KeyMappingManager.getEnabledMappings()` 必须来自 `DeviceKeyMappingDao.getAllMappingsFlow()` 订阅的 `_allEnabledMappings`（全设备已启用规则），禁止只读 `_mappingsList` 当前单设备；`MainViewModel.setKeyMappingDeviceId()` 必须同步 `switchToDevice()`；控制中心用 `DeviceMappingStats.countByDevice` 展示全部设备规则数与启用状态，禁止单选下拉。对应 `ARCH-37`、`DeviceMappingStatsTest`。
31. **745 软键盘只读诊断**：745 触发后通过 `ImeDiagnostic.scheduleAfterToggle()` 在后台按需读一次 `input_method` CRITICAL 快照，由纯 JVM `ImeTrackerSnapshot.parse` 解析 `TYPE_SHOW` 状态/reason 与 `mCurClient`/`mInputShown`；诊断只写日志，禁止改变弹窗动作或以猜测替代系统跟踪事实。快照读取超时须覆盖完整 CRITICAL dump（本机约 126KB / 2021 行，History 段在约 880 行），250ms 会造成 `recentShow=[]` 假阴性。对应 `ARCH-38`、`ImeTrackerSnapshotTest`。
32. **745 SHOW 的多窗口可编辑节点搜索与能力边界**：`SoftKeyboardHelper.refocusEditableNode` 必须遍历 `service.windows` 的全部 `TYPE_APPLICATION` 窗口，不得只看 `rootInActiveWindow`；Moonlight V+ 前台主窗口是全屏 SurfaceView，真正的输入目标可能在另开的透明子窗口。若前台应用无障碍树中完全没有可编辑节点（如 V+ 未开启「本地输入法」时的纯 SurfaceView），App 侧无法凭无障碍手势唤起软键盘，须如实告知边界，不得反编译第三方 APK 或臆造可编辑节点。对应 `ARCH-39`。
33. **真笔悬浮菜单开关的前台应用屏蔽**：`StylusKeyWatch.handleGesture` 在调用 `StylusSimulator.toggleMenu` 之前必须先经纯 JVM `StylusAppExclusion.isBlocked` 判定；屏蔽名单唯一持久化源为 DataStore `KEY_STYLUS_MENU_BLOCKED_APPS`，由 `MainActivity` 进程级订阅同步到 `StylusKeyWatch.setBlockedPackages`，禁止手势热路径读 DataStore；前台包名由 `ForegroundPackageResolver.resolve()` 双通道解析（无障碍在线读 `rootInActiveWindow.packageName`，否则 Shizuku 瞬时命令读 `topResumedActivity`），解析失败时按不屏蔽处理且不得中断监听。对应 `ARCH-40`、`StylusAppExclusionTest`。
34. **745 唤出软键盘 UI 入口隐藏、底层代码保留**：真机证据表明第三方无障碍服务在 Android 17 / 荣耀上无法可靠替前台窗口发起 IME SHOW（launcher 可编辑节点重聚焦成功仍无 `TYPE_SHOW`，V+ 主画面纯 SurfaceView 无可编辑节点，自建 overlay 输入窗会把输入送往错误目标并抢焦点）。按用户 2026-12-31 决定，仅隐藏设置页「实体键盘下唤出软键盘」卡片、映射页「一键配置：745 语音键 → 弹出软键盘」按钮与「⌨️ 弹出软键盘」动作选项、引导页举例文案；`SoftKeyboardHelper` / `SoftKeyboardToggle` / `ImeDiagnostic` / `ImeTrackerSnapshot` 与 `ACTION_SHOW_SOFT_KEYBOARD` 运行时兼容全部保留以便日后恢复，不得擅自删除用户已保存的旧规则。对应 `ARCH-44`。
35. **全量复查四项防回退**：① 已安装应用列表必须在 `Dispatchers.IO` 加载，禁止在 Compose 组合线程调用 `getInstalledPackages`/`getApplicationInfo`；② 屏蔽名单的手动输入与历史数据都必须排除本应用自身包名（`BlockedAppPicker.isSelectable` + `MainActivity` 同步前 `raw - appContext.packageName`）；③ `StylusKeyWatch.process` 跨线程读写必须 `@Volatile`；④ `KeyMappingLogger` 批量落盘在 `flushScheduled.set(false)` 后必须双重检查 `pendingEntries.isNotEmpty()` 并补调度，防止丢失唤醒滞留最后一条日志。对应 `ARCH-45`。
36. **版本与命名规则（2026-12-31 用户确认）**：`applicationId` 永久固定 `com.batteryanalyzer`，禁止随版本变更（否则系统视为新应用，覆盖升级失败且配置、无障碍与 Shizuku 授权全丢）；`versionCode` 为单调递增整数，是 Android 升级判定的唯一依据；`versionName` 由 `versionCode` 单一派生，格式 `3.<minor><A-Z>`——A–Z 逐版推进，每 5 次发布 `minor +1`（基线 `10→3.0`，`11→3.0A`，`15→3.0E`，`16→3.1F`，`36→3.5Z`，`37→3.5A`；字母 26 次回绕而 minor 按每 5 次进位，故 `3.5Z` 之后为 `3.5A`，排序以 `versionCode` 为准）。每次发布只改 `app/build.gradle.kts` 的 `APP_VERSION_CODE +1` 并运行 `python scripts/next-version.py`，禁止手写 `versionName`、设置页版本文本或给 APK 附加 `-imefix`/`-audit` 等功能后缀；APK 固定 `BatteryAnalyzer-v<versionName>-<buildType>.apk`，设置页必须读 `BuildConfig.VERSION_NAME`。对应 `ARCH-31`、`ARCH-46`、`VersionNamingTest`。

## 荣耀键盘与手写笔已确认语义（真机 framework.jar 实测）

| 键码 | 常量 | 真实功能 |
|---|---|---|
| 745 | `KEYCODE_VOICE_INPUT` | 语音输入法唤醒 |
| 755 | `KEYCODE_STYLUS_DOUBLE_CLICK` | 手写笔双击笔身（evdev 240） |
| 756 | `KEYCODE_SCREEN_RECORD` | 录屏 |
| 757 | `KEYCODE_TOUCHPAD` | 禁用/开启触摸板 |
| 758 | `KEYCODE_MIC_MUTE` | 麦克风开启/关闭 |
| 759 | `KEYCODE_CAMERA_FRONT` | 前置摄像头开启/关闭 |
| 760 | `KEYCODE_HONOR_SEARCH` | 问号 / 荣耀搜索 |
| 761 | `KEYCODE_NOTEPAD` | 打开笔记 |
| 762 / 763 | `KEYCODE_APP1` / `KEYCODE_APP2` | 打开可自选的两个应用 |
| 764 | `KEYCODE_TOUCHPAD_REMIND` | 触摸板状态 |
| 765 | `KEYCODE_SCREEN_OFF` | 锁屏 |

## 权限与能力边界（已证实，不要再试）

- 无障碍服务收不到荣耀 OEM 扩展键；`injectTargetKey` 只是事后 `input keyevent` 补发，不能吞掉原键。真正拦截需 `/dev/input/event*` 的 `EVIOCGRAB(1)` + `/dev/uinput` 注入（免 root 的 `honor_keymapd` 路线）。
- `getevent` 与 `honor_keymapd` 的 `EVIOCGRAB` 互斥：自学习时须先暂停守护进程，学完再恢复。
- `O_RDWR /dev/input/event*` 被 SELinux 拒绝；`O_RDONLY + EVIOCGRAB(1)` 可用。
- 华为 M-Pencil 单击没有可靠公开 Android keycode：华为悬浮菜单由 `com.huawei.bluetooth.action.HWPENCIL_*` 广播 + `Settings.Global` 驱动，不能猜数字，须真机实测。
- 实体键盘唤软键盘：`show_ime_with_hard_keyboard` 在本机已是 1，真正闸门在 IME 的 `onEvaluateInputViewShown()`；若 IME 自身硬拒，App 侧无解。

## 文件地图

- `keymap/KeyCodeResolver.kt`：命名空间、`.kl` 解析、getevent 解析、来源匹配
- `keymap/KeyMappingManager.kt`：映射规则、自学习、荣耀特殊键表
- `keymap/KeyMappingService.kt`：无障碍监听与动作分发
- `stylus/StylusSimulator.kt`：悬浮菜单状态机与 Settings 写入
- `stylus/HonorSystemPenState.kt` / `HonorPenIdentifier.kt` / `StylusEnvDetector.kt`：真笔识别
- `data/PreferencesManager.kt` / `data/BatteryRepository.kt`：偏好与全量备份
- `util/DeviceDisplayNames.kt`：设备显示名去品牌单一入口
- `ui/theme/AppColors.kt`：唯一视觉 token
- `scripts/check-architecture.py`：静态守卫
- `docs/rules/`：按改动领域索引的规则

## 接手后的推荐工作流程（Shift Left）

1. 先跑 `python scripts/check-architecture.py` 与 `gradlew.bat -p <项目根> :app:testDebugUnitTest --tests <纯 JVM 单测类>`，红灯先修再改功能；每完成一组跨文件关联改动立即跑一次 `gradlew.bat -p <项目根> :app:compileDebugKotlin`，不要攒到最后统一编译（可第一时间定位漏传构造参数、Compose 状态声明顺序等问题）。
2. 改键码必须先确定命名空间，再补 `KeyCodeResolverTest` 单测；改几何或状态机必须同时改对应规则文档与测试。
3. 改 UI 先改 token，不在屏幕里就近写死；改依赖先看体积守卫。
4. 每次涉及悬浮菜单/输入法/配置的改动，必须在真机连续观察至少 3 个周期，确认无闪烁、无回退、数据不丢。
5. 推送到公开仓库前确认无令牌、无内网 IP、无本机绝对路径。
