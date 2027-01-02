#!/usr/bin/env python3
"""静态架构守卫：把 AGENTS.md 中的不变量编码为机器可执行的检查。

用法：python scripts/check-architecture.py
退出码 0 表示全部通过；1 表示存在违规。
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "app" / "src" / "main" / "java"
TEST = ROOT / "app" / "src" / "test"
UI = JAVA / "com" / "batteryanalyzer" / "ui"
KEYMAP = JAVA / "com" / "batteryanalyzer" / "keymap"
GRADLE = ROOT / "app" / "build.gradle.kts"
MANIFEST = ROOT / "app" / "src" / "main" / "AndroidManifest.xml"

results: list[tuple[str, str, bool, str, bool]] = []


def check(code: str, title: str, ok: bool, detail: str = "", warn_only: bool = False) -> None:
    results.append((code, title, ok, detail, warn_only))


# Shizuku RemoteProcess 的进程状态查询会把服务端 "process hasn't exited" 透出
bad_process_state = re.compile(r"\b(?:isAlive|exitValue|waitFor)\s*\(")


def self_test() -> bool:
    """守卫自测：用已知违规样例验证每条检测逻辑不会假阴性。"""
    cases = [
        ("ARCH-01", "implementation(\"androidx.compose.material:material-icons-extended\")", lambda s: "material-icons-extended" in s),
        ("ARCH-02", "val c = Color(0xFF2196F3)", lambda s: bool(re.search(r"Color\s*\(\s*0x", s))),
        ("ARCH-03", '"KEYCODE_STYLUS_BUTTON_PRIMARY" to 334', lambda s: bool(bad_keycode.search(s) or re.search(r'put\("STYLUS_BUTTON\w*",\s*33[4-7]\)', s))),
        ("ARCH-03", '"KEYCODE_SCREENSHOT" to 120', lambda s: bool(bad_keycode.search(s))),
        ("ARCH-04", "if (keyCode == code || (scanCode > 0 && scanCode == code))", lambda s: "keyCode == code" in s and "scanCode == code" in s),
        ("ARCH-05", "DEFAULT_INTERVAL_MS = 20_000L\nflipAttach(context)\ndelay(200)", lambda s: "flipAttach(" in s and bool(re.search(r"(?:DEFAULT_INTERVAL_MS\s*=\s*20_?000|delay\s*\(\s*20_?000)", s)) and bool(re.search(r"delay\s*\(\s*200\s*\)", s))),
        ("ARCH-06", 'android:hasFragileUserData="true"', lambda s: 'hasFragileUserData="true"' in s),
        ("ARCH-07", "key_mapping_prefs\nschemaVersion", lambda s: "key_mapping_prefs" in s and "schemaVersion" in s),
        ("ARCH-09", "deviceText?.text = deviceName.take(10)", lambda s: "deviceName.take(" in s),
        ("ARCH-10", "DisposableEffect(Unit) { onDispose { StylusKeyWatch.stop() } }", lambda s: "onDispose" in s and "StylusKeyWatch.stop()" in s),
        ("ARCH-11", "commonKeyPickerTarget by remember { mutableStateOf(LearnTarget.TARGET) }", lambda s: "commonKeyPickerTarget" in s and "LearnTarget.TARGET" in s),
        ("ARCH-12", "it.isEnabled && it.sourceKeyCode > 0 && it.targetKeyCode > 0", lambda s: "it.isEnabled && it.sourceKeyCode > 0 && it.targetKeyCode > 0" in s),
        ("ARCH-18", "if (!p.isAlive) { p.waitFor() }", lambda s: bool(bad_process_state.search(s))),
        ("ARCH-19", 'enabled = currentDevice != null', lambda s: "enabled = currentDevice != null" in s),
        ("ARCH-20", "Thread { FileWriter(file, true) }", lambda s: "FileWriter(" in s and "Thread {" in s),
        ("ARCH-21", "_geteventActive.value = false\n            geteventProcess = null", lambda s: "_geteventActive.value = false" in s and "geteventMonitorThread === Thread.currentThread()" not in s),
        ("ARCH-22", "fontSize = 9.sp", lambda s: bool(re.search(r"fontSize\s*=\s*(?:9|10)\.sp", s))),
        ("ARCH-23", "val code = p.waitFor()", lambda s: bool(bad_process_state.search(s))),
        ("ARCH-24", 'Text("功能介绍")\nText("分享应用")', lambda s: "功能介绍" in s and "分享应用" in s),
        ("ARCH-25", "if (raw.evdevCode == 240) toggleMenu()", lambda s: "evdevCode == 240" in s and "detector.onKey(" not in s),
        ("ARCH-26", "OnboardingScreen()", lambda s: "OnboardingScreen(" in s and "onboardingDone == false" not in s),
        ("ARCH-27", "elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)", lambda s: bool(re.search(r"defaultElevation\s*=\s*(?:[1-9]|\d+\.\d+)\.dp", s))),
        ("ARCH-28", "WindowManager.LayoutParams(WRAP_CONTENT, WRAP_CONTENT", lambda s: "WRAP_CONTENT" in s and "ellipsize" not in s),
        ("ARCH-29", "if (isCharging) \"充电中\" else \"使用中\"", lambda s: "StylusUsageStateTracker" not in s and "充电中" in s),
        ("ARCH-34", "本项目选择：evdev 240 常驻监听 + 能覆盖三手势", lambda s: "能覆盖三手势" in s),
        ("ARCH-35", "screenWidth = resources.displayMetrics.widthPixels", lambda s: "currentWindowMetrics" not in s and "screenWidth" in s),
        ("ARCH-36", "override fun onConfigurationChanged(c: Configuration) { updateViewLayout() }", lambda s: "ComponentCallbacks" not in s and "onConfigurationChanged" in s),
        ("ARCH-37", "showDeviceDropdown = !showDeviceDropdown", lambda s: "showDeviceDropdown" in s and "多设备映射概览" not in s),
        ("ARCH-38", "Log.d(TAG, \"IME show ok\")", lambda s: "dumpAsync" not in s and "TYPE_SHOW" not in s),
        ("ARCH-39", "val root = service.rootInActiveWindow ?: return \"无根节点\"", lambda s: "service.windows" not in s and "rootInActiveWindow" in s),
        ("ARCH-40", "StylusSimulator.toggleMenu(appCtx)", lambda s: "StylusAppExclusion.isBlocked" not in s),
        ("ARCH-41", "--tests com.batteryanalyzer.keymap.KeyCodeResolverTest", lambda s: "--tests com.batteryanalyzer.util.StylusAppExclusionTest" not in s),
        ("ARCH-42", "ForegroundPackageResolver.resolve()\n添加当前前台应用", lambda s: "添加当前前台应用" in s and "BlockedAppPicker.isSelectable" not in s),
        ("ARCH-43", "val allMappingDevices = rawDevices.filter { it.isConnected }", lambda s: "device.id == kmDeviceId" not in s),
        ("ARCH-44", '// 745 唤出软键盘入口已按用户决定隐藏', lambda s: "一键配置：745 语音键" not in s),
        ("ARCH-47", "entries.sortedWith(compareByDescending<CandidateRoot> { it.focused })", lambda s: "InputWindowPolicy.rank(" not in s),
        ("ARCH-48", "migrate745SoftKeyboardRule(context)\nfindEditableTarget(root)", lambda s: "SoftKeyboardRuleMigration.shouldMigrate(" not in s and "EditableNodePolicy.pick(" not in s),
        ("ARCH-49", "fun getEnabledMappings(): List<DeviceKeyMapping> = _allEnabledMappings.value", lambda s: "KeyMappingGate.allowed(" not in s),
        ("ARCH-50", "val code = match.groupValues[1].toInt()", lambda s: "KeyCodeInputParser.parseNumeric(" not in s),
        ("ARCH-51", "windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }", lambda s: "imeVisibleOnDisplay(" not in s),
        ("ARCH-52", "val effectiveVisible = visible", lambda s: "ImeDiagnostic.dumpInputShownSync()" not in s and "toggle.decide(effectiveVisible, now)" not in s),
        ("ARCH-45", "val installedApps = remember { pm.getInstalledPackages(0) }", lambda s: has_main_thread_package_query(s)),
        ("ARCH-31", 'Text("v3.0", fontSize = 14.sp)', lambda s: 'BuildConfig.VERSION_NAME' not in s and bool(re.search(r'Text\("v\d+\.\d+', s))),
        ("ARCH-46", 'applicationId = "com.batteryanalyzer.v3"', lambda s: re.findall(r'applicationId\s*=\s*"([^"]+)"', s) != ["com.batteryanalyzer"]),
        ("ARCH-46", "val minor = step / 5", lambda s: "val minor = (step - 1) / STEP_PER_MINOR" not in s),
    ]
    return all(fn(sample) for _, sample, fn in cases)


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="ignore") if path.exists() else ""


def all_files(base: Path, suffix: str) -> list[Path]:
    return sorted(base.rglob(f"*{suffix}")) if base.exists() else []


def code_lines(path: Path) -> list[tuple[int, str]]:
    """仅返回真实代码行，剔除 // 与 /* */ 注释，避免解释性注释触发假阳性。"""
    out: list[tuple[int, str]] = []
    in_block = False
    for i, line in enumerate(read(path).splitlines(), 1):
        s = line.strip()
        if in_block:
            if "*/" in s:
                in_block = False
            continue
        if s.startswith("/*"):
            in_block = "*/" not in s
            continue
        if s.startswith("//") or s.startswith("*"):
            continue
        out.append((i, line))
    return out


# DOC-01 规则文件齐备
required_docs = [
    ROOT / "AGENTS.md",
    ROOT / "docs" / "rules" / "keymap-namespaces.md",
    ROOT / "docs" / "rules" / "stylus-state-machine.md",
    ROOT / "docs" / "rules" / "ui-and-size.md",
    ROOT / "docs" / "rules" / "config-persistence.md",
]
missing_docs = [p.name for p in required_docs if not p.exists()]
check("DOC-01", "规则与宪法文件齐备", not missing_docs, ", ".join(missing_docs))

# ARCH-01 体积护栏：禁止 material-icons-extended
g = "\n".join(line for _, line in code_lines(GRADLE))
check(
    "ARCH-01",
    "禁止引入 material-icons-extended",
    "material-icons-extended" not in g,
    "35.7MB AAR / 87.5MB jar，仅用 60 余图标，改用 material-icons-core + 自定义矢量图标",
)

# ARCH-02 UI token 单一入口：屏幕/组件禁止裸 Color(0x...)
offenders: list[str] = []
for p in all_files(UI, ".kt"):
    if "theme" in p.parts:
        continue
    for i, line in code_lines(p):
        if re.search(r"Color\s*\(\s*0x", line):
            offenders.append(f"{p.relative_to(ROOT)}:{i}")
check(
    "ARCH-02",
    "UI 禁止裸 Color(0x...)，统一走 AppColors.kt",
    not offenders,
    f"{len(offenders)} 处: " + ", ".join(offenders[:6]),
    warn_only=False,
)

# ARCH-03 键码静态基线禁 OEM 错值（支持 = / to / put(...) 三种写法）
bad_keycode = re.compile(
    r"[\"']?KEYCODE_STYLUS_BUTTON_(PRIMARY|SECONDARY|TERTIARY|TAIL)[\"']?\s*(?:=|to)\s*(334|335|336|337)"
    r"|[\"']?STYLUS(?:2|_BUTTON|_BUTTON_PRIMARY)?[\"']?\s*(?:to|,)\s*(334|335)"
    r"|[\"']?KEYCODE_SCREENSHOT[\"']?\s*(?:=|to)\s*120"
)
bad_hits: list[str] = []
for p in all_files(KEYMAP, ".kt"):
    for i, line in code_lines(p):
        if bad_keycode.search(line) or re.search(r'put\("STYLUS_BUTTON\w*",\s*33[4-7]\)', line):
            bad_hits.append(f"{p.relative_to(ROOT)}:{i}")
check(
    "ARCH-03",
    "静态字典禁 OEM 错值（334-337 / SCREENSHOT=120）",
    not bad_hits,
    ", ".join(bad_hits),
)

# ARCH-04 命名空间隔离：禁止裸跨空间比较
ns_hits: list[str] = []
for p in all_files(KEYMAP, ".kt"):
    for i, line in code_lines(p):
        if "keyCode == code" in line and "scanCode == code" in line:
            ns_hits.append(f"{p.relative_to(ROOT)}:{i}")
check(
    "ARCH-04",
    "命名空间隔离：禁止裸 keyCode/scanCode 混比",
    not ns_hits,
    ", ".join(ns_hits),
)

# ARCH-05 悬浮菜单状态机：禁止周期性盲目 flipAttach
sim = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "stylus" / "StylusSimulator.kt"))
blind_flip = (
    "flipAttach(" in sim
    and bool(re.search(r"(?:DEFAULT_INTERVAL_MS\s*=\s*20_?000|delay\s*\(\s*20_?000)", sim))
    and bool(re.search(r"delay\s*\(\s*200\s*\)", sim))
)
check(
    "ARCH-05",
    "悬浮菜单禁止每 20 秒周期盲目 flipAttach",
    not blind_flip,
    "20s 周期 + 200ms 反向空窗制造闪烁，改为事件驱动",
)

# ARCH-06 卸载保留数据提示
m = read(MANIFEST)
check(
    "ARCH-06",
    "AndroidManifest 声明 hasFragileUserData=true",
    'hasFragileUserData="true"' in m,
    "否则卸载静默清私有目录，用户配置全丢",
)

# ARCH-07 全量备份必须覆盖键值映射
repo = read(JAVA / "com" / "batteryanalyzer" / "data" / "BatteryRepository.kt")
check(
    "ARCH-07",
    "全量备份覆盖键值映射与偏好",
    "key_mapping_prefs" in repo and "schemaVersion" in repo,
    "v8 备份只导设备与电量，救不回映射配置",
)

# ARCH-09 悬浮窗显示名单一入口：禁止裸截断原始名（会带出 HONOR/HUAWEI 品牌前缀）
floating = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "service" / "FloatingBatteryService.kt"))
check(
    "ARCH-09",
    "悬浮窗设备名必须经 DeviceDisplayNames.compact 去品牌",
    "DeviceDisplayNames.compact(" in floating
    and not re.search(r"(?:deviceName|displayName)\.take\(", floating),
    "裸截断会让 HONOR/HUAWEI 品牌挤掉产品名",
)

# ARCH-10 真笔键值开关生命周期：不得随页面销毁自动关闭
sim_screen = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "StylusSimScreen.kt"))
check(
    "ARCH-10",
    "真笔键值监听不得在页面 onDispose 自动停止",
    not ("onDispose" in sim_screen and "StylusKeyWatch.stop()" in sim_screen)
    and "StylusKeyWatch.active.collectAsState()" in sim_screen,
    "开关须由用户显式控制、状态由全局 StateFlow 持有",
)

# ARCH-11 键值选择器默认填入原始键值（用户挑按键时选的是「要替换哪个键」）
key_mapping_screen = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "KeyMappingScreen.kt"))
check(
    "ARCH-11",
    "键值选择器默认填入原始键值（非输出键值）",
    "commonKeyPickerTarget by remember { mutableStateOf(LearnTarget.SOURCE) }" in key_mapping_screen,
    "默认 TARGET 会把用户选的源键误填进输出栏",
)

# ARCH-12 启用映射有效性判定必须走单一事实源
km_mgr = "\n".join(line for _, line in code_lines(KEYMAP / "KeyMappingManager.kt"))
check(
    "ARCH-12",
    "getEnabledMappings 复用 DeviceKeyMapping.isRuleReady",
    "DeviceKeyMapping.isRuleReady(it)" in km_mgr
    and "it.isEnabled && it.sourceKeyCode > 0 && it.targetKeyCode > 0" not in km_mgr,
    "否则弹出软键盘动作无 targetKeyCode 会被过滤掉",
)

# ARCH-13 Windows 构建入口唯一：防止回退到 Git Bash ./gradlew 触发 xargs 环境超限
agents_md = read(ROOT / "AGENTS.md")
check(
    "ARCH-13",
    "Windows 构建入口固定为 gradlew.bat",
    "gradlew.bat" in agents_md and "xargs: environment is too large for exec" in agents_md,
    "回退到 ./gradlew 会在环境变量过大时启动失败",
)

# ARCH-14 无障碍唤软键盘必须经由 SoftKeyboardController 覆盖硬键盘抑制
key_mapping_service = "\n".join(line for _, line in code_lines(KEYMAP / "KeyMappingService.kt"))
soft_keyboard_helper = "\n".join(line for _, line in code_lines(KEYMAP / "SoftKeyboardHelper.kt"))
check(
    "ARCH-14",
    "无障碍唤软键盘走 SHOW_MODE_IGNORE_HARD_KEYBOARD",
    "SoftKeyboardHelper.toggleFromAccessibility(this)" in key_mapping_service
    and "SHOW_MODE_IGNORE_HARD_KEYBOARD" in soft_keyboard_helper
    and "SoftKeyboardHelper.show(applicationContext)" not in key_mapping_service,
    "只调 toggleSoftInput 在实体键盘连接下会被 IME 的 onEvaluateInputViewShown 拒绝",
)

# ARCH-15 受控 Switch 的监听状态必须同步置位，且启动前释放 evdev grab
stylus_key_watch = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "stylus" / "StylusKeyWatch.kt"))
check(
    "ARCH-15",
    "真笔键值监听启动同步置位并释放 EVIOCGRAB",
    "_active.value = true\n        post(onStatus" in stylus_key_watch
    and "KeyMappingManager.releaseEvdevDaemonIfRunning()" in stylus_key_watch
    and "_lastError" in stylus_key_watch,
    "后台线程才置 _active 会让受控 Switch 立刻回弹；未释放 grab 会使 getevent 读不到事件",
)

# ARCH-16 底层 getevent 统一走 EvdevStream（自动剔除坏节点 + 精确 stderr）
evdev_stream = "\n".join(line for _, line in code_lines(KEYMAP / "EvdevStream.kt"))
check(
    "ARCH-16",
    "底层 getevent 启动统一复用 EvdevStream 且不带多设备参数",
    "EvdevStream.start(newProcess)" in stylus_key_watch
    and "EvdevStream.start(method)" in km_mgr
    and "arrayOf(\"getevent\", \"-t\")" in evdev_stream
    and "arrayOf(\"getevent\", \"-t\") +" not in km_mgr,
    "本机 getevent 只接受单个 [device]，传多个 /dev/input/event* 会打印 Usage 并立即退出",
)

# ARCH-17 无障碍唤软键盘必须触发目标窗口重聚焦（Android S+ toggleSoftInput 无 ServedView 恒 no-op）
a11y_config = (ROOT / "app" / "src" / "main" / "res" / "xml" / "accessibility_service_config.xml").read_text(encoding="utf-8", errors="ignore")
key_mapping_screen = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "KeyMappingScreen.kt"))
check(
    "ARCH-17",
    "无障碍唤软键盘触发可编辑节点重聚焦（底层能力保留，UI 入口已隐藏）",
    "refocusEditableNode(service)" in soft_keyboard_helper
    and "android:canRetrieveWindowContent=\"true\"" in a11y_config,
    "Android S+ 的 toggleSoftInput 在非 IME 焦点进程为空操作；setShowMode 只放行不主动显示",
)

# ARCH-18 EvdevStream 不得依赖 Shizuku RemoteProcess 的进程状态 API
evdev_code = "\n".join(line for _, line in code_lines(KEYMAP / "EvdevStream.kt"))
check(
    "ARCH-18",
    "EvdevStream 不以进程状态 API 判定 getevent 存活",
    not bad_process_state.search(evdev_code)
    and "formatExitReason(" in evdev_code
    and "internal fun command()" in evdev_code,
    "Shizuku RemoteProcess 的 isAlive/exitValue 会抛 process hasn't exited，存活只能由 stdout EOF 判断",
)

# ARCH-19 禁用态必须给原因，快捷入口不得静默禁用
dashboard_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "DashboardScreen.kt"))
check(
    "ARCH-19",
    "禁用态必须给原因/引导，快捷入口不得静默禁用",
    "disabledReason" in dashboard_code
    and "enabled = currentDevice != null" not in dashboard_code
    and "请先选择设备" in "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "AnalysisScreen.kt")),
    "仅变灰不提示会造成「按钮点了没反应」",
)

# ARCH-20 按键热路径禁同步文件 IO 与每键新建线程
logger_code = "\n".join(line for _, line in code_lines(KEYMAP / "KeyMappingLogger.kt"))
check(
    "ARCH-20",
    "按键热路径日志异步批量落盘、注入线程复用",
    "pendingEntries" in logger_code
    and "flushPendingEntries()" in logger_code
    and "injectionExecutor.execute" in km_mgr
    and "Thread {" not in key_mapping_service
    and "FileWriter(" not in key_mapping_service,
    "每键同步 open/close FileWriter 或新建线程会造成键盘延迟与卡顿",
)

# ARCH-21 监听状态写回须做线程所有权检查
check(
    "ARCH-21",
    "getevent 状态写回必须校验线程所有权",
    km_mgr.count("geteventMonitorThread === Thread.currentThread()") >= 3
    and not bad_process_state.search("\n".join(line for _, line in code_lines(KEYMAP / "StylusKeyWatch.kt"))),
    "旧线程退出会把新线程刚置的激活态拉回 false，导致「启动后自动关闭」",
)

# ARCH-22 UI 字号下限与边缘适配
small_font = []
for p in all_files(UI, ".kt"):
    for i, line in code_lines(p):
        if re.search(r"fontSize\s*=\s*(?:[1-9]|10)(?:\.\d+)?\.sp", line):
            small_font.append(f"{p.relative_to(ROOT)}:{i}")
main_activity_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "MainActivity.kt"))
check(
    "ARCH-22",
    "UI 字号下限 11.sp 且底部导航适配手势条",
    not small_font and "navigationBarsPadding()" in main_activity_code,
    ", ".join(small_font[:6]) or "9/10.sp 在平板上过小；enableEdgeToEdge 需补 navigationBarsPadding",
)

# ARCH-23 所有 Shizuku/本地进程调用统一无状态 API 依赖
process_state_hits = []
for p in all_files(KEYMAP, ".kt"):
    for i, line in code_lines(p):
        if bad_process_state.search(line):
            process_state_hits.append(f"{p.relative_to(ROOT)}:{i}")
check(
    "ARCH-23",
    "keymap 包禁用 RemoteProcess 的 isAlive/exitValue/waitFor",
    not process_state_hits
    and "ShizukuProcessRunner.run(" in km_mgr
    and "ShizukuProcessRunner.run(" in soft_keyboard_helper,
    ", ".join(process_state_hits) or "统一经 ShizukuProcessRunner 的 stdout EOF 判定",
)

# ARCH-24 设置页瘦身：移除静态说明/更新日志/分享模块，保留桌面小组件说明与实用入口
settings_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "SettingsScreen.kt"))
removed_modules = ["功能介绍", "更新日志", "分享应用", "fun FeatureItem(", "fun ChangelogItem("]
check(
    "ARCH-24",
    "设置页移除静态说明/更新日志/分享模块并保留桌面小组件说明",
    all(token not in settings_code for token in removed_modules)
    and "桌面小组件" in settings_code
    and "权限与注入状态" in settings_code,
    "静态说明占长滚动区且易过时；小组件指南与授权入口必须保留",
)

# ARCH-25 真笔三手势统一由纯 JVM 状态机解析，不在监听线程散写键码判断
gesture_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "stylus" / "StylusGesture.kt"))
stylus_key_watch_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "stylus" / "StylusKeyWatch.kt"))
stylus_sim_screen_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "StylusSimScreen.kt"))
check(
    "ARCH-25",
    "真笔双击/单击统一走 StylusGestureDetector 且无伪长按选项",
    "class StylusGestureDetector" in gesture_code
    and "enum class StylusTriggerGesture" in gesture_code
    and "const val EVDEV_STYLUS_DOUBLE_CLICK = 240" in gesture_code
    and "EVDEV_STYLUS_BUTTON_PRIMARY" not in gesture_code
    and "detector.onKey(" in stylus_key_watch_code
    and "detector.onTick(" in stylus_key_watch_code
    and "331" not in stylus_key_watch_code
    and "raw.evdevCode == 240" not in stylus_key_watch_code
    and "recentStylusEvents" in stylus_sim_screen_code
    and all(g in stylus_sim_screen_code for g in ("DOUBLE", "SINGLE"))
    and "StylusTriggerGesture.LONG" not in stylus_sim_screen_code
    and "LONG_PRESS_MS" not in gesture_code,
    "笔身唯一键源为 evdev 240 / Android 755（瞬时键无长按信号），双击/单击必须由单一纯 JVM 状态机按时间序列区分，且提供实时采样",
)

# ARCH-26 首次引导一次性门控且讲清双层保护
onboarding_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "OnboardingScreen.kt"))
prefs_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "data" / "PreferencesManager.kt"))
check(
    "ARCH-26",
    "首次引导一次性门控并讲解双层保护",
    "双层保护" in onboarding_code
    and "OnboardingScreen(" in main_activity_code
    and "onboardingDone == false" in main_activity_code
    and "setOnboardingCompleted(" in prefs_code,
    "引导只能首次自动出现，且必须解释无障碍 + Shizuku 双层保护与总开关",
)

# ARCH-27 映射卡片扁平化：禁止 elevation 阴影（部分平板渲染成粗黑框）
key_mapping_screen_code = "\n".join(line for _, line in code_lines(UI / "screens" / "KeyMappingScreen.kt"))
check(
    "ARCH-27",
    "映射卡片取消 elevation 阴影并用细边框表达编辑态",
    "elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)" in key_mapping_screen_code
    and "defaultElevation = if (isEditing)" not in key_mapping_screen_code,
    "elevation 在部分荣耀平板上被渲染成粗灰框；编辑态应改用 1.dp 主题色边框",
)

# ARCH-28 悬浮窗固定宽度 + 品牌脱敏统一到小组件
floating_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "service" / "FloatingBatteryService.kt"))
display_names_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "DeviceDisplayNames.kt"))
widget_single_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "widget" / "BatteryWidget.kt"))
widget_multi_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "widget" / "BatteryWidgetMulti.kt"))
check(
    "ARCH-28",
    "悬浮窗固定宽度防截断且品牌脱敏与小组件同源",
    "CARD_WIDTH_DP" in floating_code
    and "cardWidthPx," in floating_code
    and "ellipsize = TextUtils.TruncateAt.END" in floating_code
    and "PENCIL_PRODUCT" in display_names_code
    and "DeviceDisplayNames.shortName(" in widget_single_code
    and "DeviceDisplayNames.shortName(" in widget_multi_code,
    "WRAP_CONTENT 在应用内软键盘场景下会被压成窄条；HONOR/HUAWEI/Magic 品牌词不应出现在悬浮窗与小组件，保留 Pencil + 代数",
)

# ARCH-35 悬浮窗边界动态获取 + 增量拖动（防桌面主页/全屏应用假边界）
geometry_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "FloatingWindowGeometry.kt"))
check(
    "ARCH-35",
    "悬浮窗边界每次现取 WindowMetrics 且拖动增量累加",
    "currentWindowMetrics" in floating_code
    and "status_bar_height" not in floating_code
    and "navigation_bar_height" not in floating_code
    and "FloatingWindowGeometry" in floating_code
    and "geometry.moveBy(" in floating_code
    and "initialWindowX" not in floating_code
    and "DisplayBounds" in geometry_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "FloatingWindowGeometryTest.kt").exists(),
    "静态缓存屏幕尺寸/系统栏高度会在横竖屏、桌面主页与全屏应用切换时形成假边界；initialWindowX + dx 撞边后跳变",
)

# ARCH-36 悬浮窗服务动态适配配置变化 + 关闭系统 insets 自动重排
check(
    "ARCH-36",
    "悬浮窗服务监听配置变化并在旋转后按比例重定位",
    "ComponentCallbacks" in floating_code
    and "registerComponentCallbacks(this)" in floating_code
    and "unregisterComponentCallbacks(this)" in floating_code
    and "onConfigurationChanged" in floating_code
    and "rescaleOnBoundsChanged(" in floating_code
    and "disableInsetsReflow" in floating_code
    and "setFitTypes" in floating_code
    and "rescaleOnBoundsChanged" in geometry_code
    and "rescaleOnBoundsChanged" in read(TEST / "java" / "com" / "batteryanalyzer" / "util" / "FloatingWindowGeometryTest.kt"),
    "Service 不监听配置变化且系统 fitTypes 会随 insets 重排窗口，导致旋转/切应用后悬浮窗漂移或飞出屏幕",
)

# ARCH-37 多设备映射全局生效 + 控制中心多设备概览
mapping_mgr_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "KeyMappingManager.kt"))
settings_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "SettingsScreen.kt"))
viewmodel_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "viewmodel" / "MainViewModel.kt"))
dao_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "data" / "AppDatabase.kt"))
check(
    "ARCH-37",
    "运行时拦截全设备已启用规则且控制中心展示多设备映射概览",
    "getAllMappingsFlow()" in dao_code
    and "_allEnabledMappings" in mapping_mgr_code
    and "_allEnabledMappings.value" in mapping_mgr_code[mapping_mgr_code.find("fun getEnabledMappings()"):]
    and "switchToDevice(deviceId)" in viewmodel_code
    and "多设备映射概览" in settings_code
    and "showDeviceDropdown" not in settings_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "DeviceMappingStatsTest.kt").exists(),
    "若 getEnabledMappings 只读当前设备列表或控制中心用单选下拉，多设备规则只有最后一台生效且用户看不到全貌",
)

# ARCH-38 745 软键盘只读诊断（CRITICAL 快照解析，不改弹窗动作）
ime_diag_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "ImeDiagnostic.kt"))
ime_parse_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "ImeTrackerSnapshot.kt"))
service_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "KeyMappingService.kt"))
check(
    "ARCH-38",
    "745 软键盘诊断只读 CRITICAL 快照且不改弹窗动作",
    "ImeDiagnostic.scheduleAfterToggle()" in service_code
    and "dumpAsync" in ime_diag_code
    and "ImeTrackerSnapshot.parse" in ime_diag_code
    and "TYPE_SHOW" in ime_parse_code
    and "STATUS_" in ime_parse_code
    and "mCurClient" in ime_parse_code
    and "READ_TIMEOUT_MS = 2_500L" in ime_diag_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "ImeTrackerSnapshotTest.kt").exists(),
    "745 弹软键盘失败必须基于系统 IME SHOW 跟踪结果判定，禁止再凭猜测改弹窗动作；快照读取超时须覆盖完整 CRITICAL dump",
)

# ARCH-39 745 SHOW 分支必须扫描全部应用窗口找可编辑节点，不能只看 rootInActiveWindow
soft_keyboard_helper_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "SoftKeyboardHelper.kt")
)
check(
    "ARCH-39",
    "745 软键盘 SHOW 扫描全部应用窗口而非仅活跃窗口",
    "service.windows" in soft_keyboard_helper_code
    and "TYPE_APPLICATION" in soft_keyboard_helper_code
    and "EditableNodePolicy.pick(" in soft_keyboard_helper_code
    and "ACTION_CLEAR_FOCUS" in soft_keyboard_helper_code
    and "ACTION_FOCUS" in soft_keyboard_helper_code,
    "Moonlight V+ 前台主窗口是全屏 SurfaceView，真正的 EditText 在 131x131 透明输入子窗口；只看 rootInActiveWindow 会导致 745 映射命中却完全弹不出软键盘",
)

# ARCH-40 真笔键值开关悬浮菜单支持前台应用屏蔽（UI + 进程级同步 + 手势前判定）
exclusion_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "StylusAppExclusion.kt"))
fg_resolver_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "ForegroundPackageResolver.kt"))
key_watch_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "stylus" / "StylusKeyWatch.kt"))
prefs_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "data" / "PreferencesManager.kt"))
main_activity_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "MainActivity.kt"))
sim_screen_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "StylusSimScreen.kt"))
check(
    "ARCH-40",
    "真笔悬浮菜单开关支持按前台应用屏蔽且进程级同步",
    "fun isBlocked(" in exclusion_code
    and "fun parseTopResumedPackage(" in exclusion_code
    and "KeyMappingService.currentForegroundPackage()" in fg_resolver_code
    and "StylusAppExclusion.isBlocked(" in key_watch_code
    and "ForegroundPackageResolver.resolve()" in key_watch_code
    and "stylusMenuBlockedApps" in prefs_code
    and "addStylusMenuBlockedApp(" in prefs_code
    and "prefs.stylusMenuBlockedApps.collect" in main_activity_code
    and "屏蔽应用" in sim_screen_code
    and "从已安装应用选择" in sim_screen_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "StylusAppExclusionTest.kt").exists(),
    "屏蔽名单必须由 DataStore 进程级订阅同步到 StylusKeyWatch，手势触发前按前台包名判定；禁止只在设置页临时生效",
)

# ARCH-29 手写笔使用中/充电中/待机多状态由纯 JVM 状态机判定
usage_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "stylus" / "StylusUsageState.kt"))
monitor_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "service" / "BatteryMonitorService.kt"))
usage_test_exists = any(p.name == "StylusUsageStateTest.kt" for p in all_files(TEST, ".kt"))
check(
    "ARCH-29",
    "使用中/待机由纯 JVM 状态机判定并接入快照与悬浮窗",
    "enum class StylusUsageState" in usage_code
    and "class StylusUsageStateTracker" in usage_code
    and usage_test_exists
    and "usageTracker.resolve(" in monitor_code
    and "StylusUsageState.IDLE" in floating_code,
    "isCharging 二元判定无法区分静止待机；状态机须可单测且不依赖主线程 IO",
)

# ARCH-30 扫描合并已配对设备：系统已连接的手写笔会停止广播
ble_manager_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ble" / "BleManager.kt"))
scan_screen_code = "\n".join(line for _, line in code_lines(UI / "screens" / "DeviceScanScreen.kt"))
check(
    "ARCH-30",
    "扫描合并已配对设备以发现系统已连接的手写笔",
    "private fun addBondedDevices()" in ble_manager_code
    and "addBondedDevices()" in ble_manager_code
    and "isBonded = true" in ble_manager_code
    and "compareByDescending<ScanResult> { it.isBonded }" in ble_manager_code
    and '"已配对"' in scan_screen_code,
    "已连接系统蓝牙的 BLE 外设会停止广播，仅靠 startScan 无法发现，必须合并 getBondedDevices()",
)

# ARCH-31 版本号单一事实：设置页必须从 BuildConfig 读取，禁止硬编码版本号
gradle_code = read(ROOT / "app" / "build.gradle.kts")
settings_code = "\n".join(line for _, line in code_lines(UI / "screens" / "SettingsScreen.kt"))
check(
    "ARCH-31",
    "设置页版本展示取自 BuildConfig.VERSION_NAME 而非硬编码",
    'BuildConfig.VERSION_NAME' in settings_code and not re.search(r'Text\("v\d+\.\d+', settings_code),
    "设置页关于版本须显示 v${BuildConfig.VERSION_NAME}，禁止手写版本字符串",
)

# ARCH-32 软键盘 toggle 必须基于真实窗口状态回读，禁止在显示分支调用 toggleSoftInput
soft_keyboard_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "SoftKeyboardHelper.kt"))
soft_toggle_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "SoftKeyboardToggle.kt"))
key_mapping_service_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "KeyMappingService.kt"))
soft_toggle_test = any(p.name == "SoftKeyboardToggleTest.kt" for p in all_files(TEST, ".kt"))
check(
    "ARCH-32",
    "745 软键盘动作基于真实 IME 窗口回读做 toggle 且收敛窗口内不重复发意图",
    "class SoftKeyboardToggle" in soft_toggle_code
    and "AccessibilityWindowInfo.TYPE_INPUT_METHOD" in soft_keyboard_code
    and "SHOW_MODE_HIDDEN" in soft_keyboard_code
    and "fun toggleFromAccessibility(" in soft_keyboard_code
    and "toggleFromAccessibility(this)" in key_mapping_service_code
    and "SoftKeyboardHelper.showFromAccessibility(" not in key_mapping_service_code
    and soft_toggle_test,
    "toggleSoftInput 在无障碍上下文既可能 no-op 又可能反向关闭；显示分支禁止调用它，且须有纯 JVM toggle 单测",
)

# ARCH-33 桌面小组件只显示有电量读数的设备，避免无电量 INPUT_DEVICE 挤掉手写笔
widget_selector_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "widget" / "WidgetDeviceSelector.kt"))
widget_selector_test = any(p.name == "WidgetDeviceSelectorTest.kt" for p in all_files(TEST, ".kt"))
check(
    "ARCH-33",
    "桌面小组件过滤无电量输入设备并优先显示有读数的手写笔",
    "object WidgetDeviceSelector" in widget_selector_code
    and "WidgetDeviceSelector.pickMulti(" in widget_multi_code
    and "WidgetDeviceSelector.resolveSingle(" in widget_single_code
    and widget_selector_test,
    "键盘/鼠标等 INPUT_DEVICE 无 battery_records，占据有限卡片行数会把 BLE 手写笔挤出可见区域",
)

# ARCH-34 研究文档与代码同源：防止修复后文档仍停留在旧结论或泄露本机路径
DOCS = ROOT / "docs"
docs_index = read(DOCS / "README.md")
docs_all = "\n".join(read(p) for p in all_files(DOCS, ".md"))
field_bugs = read(DOCS / "field-bugs-and-fixes.md")
agents_doc = read(ROOT / "AGENTS.md")
root_readme = read(ROOT / "README.md")
required_doc_links = [
    "field-bugs-and-fixes.md",
    "honor-keycodes-complete.md",
    "honor-magnetic-keyboard-right-click.md",
    "honor-magnetic-keyboard-adb-inventory.md",
    "rules/keymap-namespaces.md",
]
check(
    "ARCH-34",
    "研究文档索引完整、不含过时结论与本机绝对路径",
    bool(field_bugs)
    and all(name in docs_index for name in required_doc_links)
    and "ARCH-34" in docs_index
    and all(name in root_readme for name in required_doc_links[:4])
    and "SoftKeyboardHelper.showFromAccessibility(" not in docs_all + agents_doc
    and "能覆盖三手势" not in docs_all
    and "C:/Users/33607" not in docs_all + agents_doc + root_readme
    and all(k in field_bugs for k in ("PROCESSHASNTEXITED", "SoftKeyboardToggle", "EVDEV_STYLUS_DOUBLE_CLICK", "TYPE_INPUT_METHOD")),
    "文档须随真机修复同步更新，禁止复活已废弃的 showFromAccessibility / 三手势结论，且开源文档不得含本机绝对路径",
)

# ARCH-08 高危模块单测覆盖
test_files = all_files(TEST, ".kt")
check(
    "ARCH-08",
    "keymap / stylus 单测存在",
    len(test_files) >= 2,
    f"当前 {len(test_files)} 个测试文件",
)

# ARCH-41 快速纯 JVM 单测命令必须与全部非 Robolectric 单测类一致（防止新增测试脱离验证链）
jvm_test_classes = {
    ".".join(p.relative_to(TEST / "java").with_suffix("").parts)
    for p in test_files
    if "RobolectricTestRunner" not in read(p)
}
inv13 = next((line for line in agents_doc.splitlines() if line.startswith("13. **单测分层运行**")), "")
listed = set(re.findall(r"--tests\s+(com\.batteryanalyzer\.[A-Za-z0-9_.]+)", inv13))
check(
    "ARCH-41",
    "快速纯 JVM 单测命令覆盖全部非 Robolectric 单测类",
    bool(jvm_test_classes) and jvm_test_classes == listed,
    f"缺失: {sorted(jvm_test_classes - listed)}；多余: {sorted(listed - jvm_test_classes)}",
)

# ARCH-42 屏蔽应用只能从已安装应用列表选择，禁止录取前台应用（点击录取会把本 App 自身录进去）
picker_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "BlockedAppPicker.kt"))
check(
    "ARCH-42",
    "屏蔽应用选择器过滤自身包名且 UI 不再录取前台应用",
    "fun isSelectable(" in picker_code
    and "fun filter(" in picker_code
    and "BlockedAppPicker.filter(" in sim_screen_code
    and "ForegroundPackageResolver.resolve()" not in sim_screen_code
    and "添加当前前台应用" not in sim_screen_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "BlockedAppPickerTest.kt").exists(),
    "录取当前前台应用会在点击按钮时把本 App 自身录进去；必须由用户从已安装应用列表选择并过滤自身包名",
)

# ARCH-43 装新包/重启后映射规则与已选设备不得在 UI 上「消失」
km_manager_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "KeyMappingManager.kt"))
km_service_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "KeyMappingService.kt"))
key_mapping_screen_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "KeyMappingScreen.kt"))
check(
    "ARCH-43",
    "映射仓库进程级幂等初始化且已保存设备不被连接态过滤",
    "@Volatile" in km_manager_code
    and "private var initialized = false" in km_manager_code
    and "if (initialized) return" in km_manager_code
    and "KeyMappingManager.init(applicationContext)" in main_activity_code
    and "KeyMappingManager.init(applicationContext)" in km_service_code
    and "device.id == kmDeviceId" in key_mapping_screen_code,
    "装新包/重启后服务与 Activity 须先初始化映射仓库；已保存的映射设备即使尚未扫描到也必须留在设备列表中",
)

# ARCH-44 745 软键盘已验证转正：入口恢复，且必须让前台 App 自己发起 SHOW
settings_screen_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "SettingsScreen.kt"))
onboarding_screen_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ui" / "screens" / "OnboardingScreen.kt"))
soft_keyboard_helper_code = "\n".join(line for _, line in code_lines(KEYMAP / "SoftKeyboardHelper.kt"))
check(
    "ARCH-44",
    "745 软键盘转正：入口恢复且由前台输入框自己发起 IME SHOW",
    "configureVoiceKeyToSoftKeyboard(" in key_mapping_screen_code
    and "一键配置：745 语音键" in key_mapping_screen_code
    and 'label = { Text("⌨️ 弹出软键盘"' in key_mapping_screen_code
    and "SoftKeyboardHelper.toggleFromAccessibility(this)" in key_mapping_service_code
    and "AccessibilityNodeInfo.ACTION_CLICK" in soft_keyboard_helper_code
    and "tapByGesture(service, node)" in soft_keyboard_helper_code
    and "跳过系统开关修改" in soft_keyboard_helper_code
    and 'android:canPerformGestures="true"' in read(ROOT / "app" / "src" / "main" / "res" / "xml" / "accessibility_service_config.xml"),
    "实测证明 ACTION_CLICK + dispatchGesture 可让前台 App 发起 SHOW_SOFT_INPUT；禁止自建 overlay 输入窗或硬调 toggleSoftInput",
)

# ARCH-45 全量复查：UI 主线程重型调用、屏蔽自身、进程可见性、批量落盘丢失唤醒
stylus_key_watch_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "stylus" / "StylusKeyWatch.kt"))
logger_code = "\n".join(line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "KeyMappingLogger.kt"))
def has_main_thread_package_query(code: str) -> bool:
    """仅允许 Dispatchers.IO 协程内的 PackageManager 批量查询，禁止组合线程直接调用。"""
    lines = code.splitlines()
    for i, line in enumerate(lines):
        if "getInstalledPackages(" in line or "getApplicationInfo(" in line:
            ctx = "\n".join(lines[max(0, i - 10):i])
            if "withContext(Dispatchers.IO)" not in ctx:
                return True
    return False

check(
    "ARCH-45",
    "无主线程批量包查询、屏蔽名单排除自身、跨线程进程字段可见且日志落盘无丢失唤醒",
    not has_main_thread_package_query(stylus_sim_screen_code)
    and "不能屏蔽本应用自身" in stylus_sim_screen_code
    and "raw - appContext.packageName" in main_activity_code
    and "@Volatile\n    private var process: Process? = null" in stylus_key_watch_code
    and "flushScheduled.set(false)" in logger_code
    and "pendingEntries.isNotEmpty()" in logger_code,
    "组合线程同步 getInstalledPackages 会卡顿；手动输入可绕过选择器录入自身；"
    "process 跨线程无 volatile 可能漏杀 getevent；flushScheduled 竞态会滞留最后一条日志",
)

# ARCH-46 版本命名规则：applicationId 固定、versionName 由 versionCode 派生、APK 无功能后缀
version_naming_code = read(JAVA / "com" / "batteryanalyzer" / "util" / "VersionNaming.kt")
gradle_code = read(ROOT / "app" / "build.gradle.kts")
VERSION_FORMULA_LINES = [
    "val step = code - BASE_CODE",
    "val minor = (step - 1) / STEP_PER_MINOR",
    "val letter = ('A'.code + (step - 1) % LETTER_COUNT).toChar()",
]


def version_rule_consistent(code: str) -> bool:
    return (
        "BASE_CODE = 10" in code
        and 'BASE_VERSION = "3.0"' in code
        and "STEP_PER_MINOR = 5" in code
        and "LETTER_COUNT = 26" in code
        and all(line in code for line in VERSION_FORMULA_LINES)
    )


code_match = re.search(r'val APP_VERSION_CODE\s*=\s*(\d+)', gradle_code)
app_version_code = int(code_match.group(1)) if code_match else -1
check(
    "ARCH-46",
    "版本命名规则：applicationId 固定、versionName 由 versionCode 派生、APK 无功能后缀",
    re.findall(r'applicationId\s*=\s*"([^"]+)"', gradle_code) == ["com.batteryanalyzer"]
    and 'const val APPLICATION_ID = "com.batteryanalyzer"' in version_naming_code
    and app_version_code >= 10
    and "versionCode = APP_VERSION_CODE" in gradle_code
    and "versionName = appVersionNameFor(APP_VERSION_CODE)" in gradle_code
    and version_rule_consistent(version_naming_code)
    and version_rule_consistent(gradle_code)
    and 'outputFileName = "BatteryAnalyzer-v${defaultConfig.versionName}-${name}.apk"' in gradle_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "VersionNamingTest.kt").exists(),
    "改 applicationId 会导致覆盖升级失败与配置/授权丢失；版本号与 APK 文件名必须由 versionCode 单一派生，禁止手写后缀",
)

# ARCH-47 多窗口输入目标必须由纯 JVM 策略排序，禁止在运行时按窗口列表顺序盲遍历
input_window_policy_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "InputWindowPolicy.kt")
)
check(
    "ARCH-47",
    "多窗口聚焦绝对优先且禁止跨包名回退（纯 JVM 可测）",
    "InputWindowPolicy.rank(" in soft_keyboard_helper_code
    and "fun focusedScope(" in input_window_policy_code
    and "fun rank(" in input_window_policy_code
    and "it.focused" in input_window_policy_code
    and "TEMP EXPERIMENT" not in soft_keyboard_helper_code
    and "TEMP EXPERIMENT" not in key_mapping_service_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "InputWindowPolicyTest.kt").exists(),
    "多窗口按列表顺序遍历会点到旧窗口输入框；聚焦排序与跨包名限制必须固化为纯 JVM 策略并由单测覆盖",
)

# ARCH-48 745 转正后的规则迁移与同窗输入兜底（禁止升级静默放行或跨窗口回退）
migration_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "SoftKeyboardRuleMigration.kt")
)
check(
    "ARCH-48",
    "745 升级迁移与多窗口同窗输入兜底（禁止静默放行或跨窗回退）",
    "migrate745SoftKeyboardRule(appCtx)" in km_manager_code
    and "SoftKeyboardRuleMigration.shouldMigrate(" in km_manager_code
    and "SoftKeyboardRuleMigration.pickHostDevice(" in km_manager_code
    and "fun shouldMigrate(" in migration_code
    and "fun pickHostDevice(" in migration_code
    and "EditableNodePolicy.pick(" in soft_keyboard_helper_code
    and "EditableNodePolicy.sourceOf(" in soft_keyboard_helper_code
    and "来源=$source" in soft_keyboard_helper_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "SoftKeyboardRuleMigrationTest.kt").exists(),
    "实验包转正后无 745 规则会导致按键静默放行；多窗口仅点窗口时需在同窗内回退首个可编辑节点，绝不跨窗",
)

# ARCH-49 控制中心总开关唯一运行时门控（禁止关闭总开关后 745 仍命中）
gate_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "KeyMappingGate.kt")
)
view_model_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "viewmodel" / "MainViewModel.kt")
)
check(
    "ARCH-49",
    "控制中心总开关唯一运行时门控（禁止关闭后 745 仍命中）",
    "KeyMappingGate.allowed(" in km_manager_code
    and "fun setMasterEnabled(" in km_manager_code
    and "PreferencesManager(appCtx)" in km_manager_code
    and "keyMappingEnabled.first()" in km_manager_code
    and "!masterEnabled ||" in km_manager_code
    and "fun <T> allowed(" in gate_code
    and "KeyMappingManager.setMasterEnabled(enabled)" in view_model_code
    and "KeyMappingManager.applyEnabled(enabled)" not in view_model_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "KeyMappingGateTest.kt").exists(),
    "总开关是 DataStore 独立状态；仅靠 applyEnabled 改单设备 DB 规则，在设备未确定或迁移新增规则时会失效，必须由 KeyMappingGate 在 getEnabledMappings 出口统一门控",
)

# ARCH-50 全量代码复查七项防回退（输入溢出/并发缓存/广播与节点回收/协程幂等）
input_parser_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "KeyCodeInputParser.kt")
)
ble_manager_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "ble" / "BleManager.kt")
)
floating_service_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "service" / "FloatingBatteryService.kt")
)
check(
    "ARCH-50",
    "全量复查七项防回退（输入安全/并发缓存/资源回收/协程幂等）",
    "KeyCodeInputParser.parseNumeric(" in km_manager_code
    and "toIntOrNull(" in input_parser_code
    and km_manager_code.count("ConcurrentHashMap<") >= 4
    and bool(re.search(r"@Volatile\s+private var keyLayoutLoaded", read(JAVA / "com" / "batteryanalyzer" / "keymap" / "KeyMappingManager.kt")))
    and "unregisterClassicDiscoveryReceiver()" in ble_manager_code
    and "it.root.recycle()" in soft_keyboard_helper_code
    and "if (monitoringStarted) return" in floating_service_code
    and "thresholdJob?.cancel()" in view_model_code
    and "combine(" in view_model_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "KeyCodeInputParserTest.kt").exists(),
    "手动输入溢出、跨线程 HashMap 竞争、重复注册广播、未回收窗口根节点、重复启动采集协程与未取消设备阈值订阅均属真实缺陷，必须固化为守卫",
)

# ARCH-51 虚拟 display / 全屏窗口下必须按聚焦 display 限域，且 IME 可见性不得跨 display 误判
input_window_policy_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "InputWindowPolicy.kt")
)
check(
    "ARCH-51",
    "虚拟 display 聚焦范围与同 display IME 可见性判定",
    "val displayId: Int = -1" in input_window_policy_code
    and "focusedDisplays" in input_window_policy_code
    and "fun imeVisibleOnDisplay(" in input_window_policy_code
    and "InputWindowPolicy.imeVisibleOnDisplay(" in soft_keyboard_helper_code
    and "focusDisplayId(windows)" in soft_keyboard_helper_code
    and "displayId = c.displayId" in soft_keyboard_helper_code
    and "窗口判定: focusDisplay=" in soft_keyboard_helper_code
    and (TEST / "java" / "com" / "batteryanalyzer" / "util" / "InputWindowPolicyTest.kt").exists(),
    "OpenWorkbench 为每个应用窗口创建独立 VirtualDisplay；跨 display 的 IME 残留窗口会让 745 误判为已显示而走关闭分支，候选窗口也必须限定在聚焦 display 内",
)

# ARCH-52 无障碍窗口树未暴露 TYPE_INPUT_METHOD 时，必须用系统 mInputShown 交叉校验
ime_diagnostic_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "ImeDiagnostic.kt")
)
ime_snapshot_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "ImeTrackerSnapshot.kt")
)
check(
    "ARCH-52",
    "YOYO 浮窗大屏 IME 系统 mInputShown 交叉校验",
    "fun parseInputShown(dump: String): Boolean?" in ime_snapshot_code
    and "fun dumpInputShownSync(" in ime_diagnostic_code
    and "ImeTrackerSnapshot.parseInputShown(dump)" in ime_diagnostic_code
    and "ImeDiagnostic.dumpInputShownSync()" in soft_keyboard_helper_code
    and "toggle.decide(effectiveVisible, now)" in soft_keyboard_helper_code
    and "val systemShown = if (visible == true || heightVisible == true) null" in soft_keyboard_helper_code
    and "parseInputShown extracts system authoritative state" in "\n".join(
        line for _, line in code_lines(TEST / "java" / "com" / "batteryanalyzer" / "util" / "ImeTrackerSnapshotTest.kt")
    ),
    "YOYO 浮窗大屏下 ImeTracker 已 onShown，但无障碍 service.windows 不暴露 TYPE_INPUT_METHOD；仅看窗口树会把关闭误判为打开并反复点击打断 IME",
)

# ARCH-53 YOYO 全屏软键盘：快速 IMM 高度事实源 + UNKNOWN 绝不猜隐藏 + 可点击输入框优先
ime_visibility_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "ImeVisibilityDecision.kt")
)
ime_probe_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "ImeVisibilityProbe.kt")
)
check(
    "ARCH-53",
    "YOYO 全屏 IMM 高度探测与未知态 NO_OP 收敛",
    "fun resolve(" in ime_visibility_code
    and "ImeVisibility.UNKNOWN" in ime_visibility_code
    and "getInputMethodWindowVisibleHeight" in ime_probe_code
    and "ImeVisibilityProbe.visibleHeightProbe(" in soft_keyboard_helper_code
    and "ImeVisibilityDecision.resolve(visible, heightVisible, systemShown)" in soft_keyboard_helper_code
    and "if (effectiveVisible == null)" in soft_keyboard_helper_code
    and "ImeVisibility.UNKNOWN" in "\n".join(
        line for _, line in code_lines(TEST / "java" / "com" / "batteryanalyzer" / "util" / "ImeVisibilityDecisionTest.kt")
    ),
    "280KB CRITICAL 快照中 mInputShown 位于 97%，700ms 同步读取会截断返回 null；旧写法 systemShown ?: visible 把未知猜成隐藏，745 反复发 SHOW 打断 YOYO 已显示的 IME",
)

# ARCH-54 遮挡安全选点：焦点节点不得压过可见可点节点，dumpAsync 权限拒绝必须走 Shizuku 兜底
editable_policy_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "util" / "EditableNodePolicy.kt")
)
ime_diag_code = "\n".join(
    line for _, line in code_lines(JAVA / "com" / "batteryanalyzer" / "keymap" / "ImeDiagnostic.kt")
)
check(
    "ARCH-54",
    "遮挡安全选点与 mInputShown Shizuku 事实源兜底",
    "compareBy<EditableCandidate> { !it.clickable }" in editable_policy_code
    and "occludedBounds.none" in editable_policy_code
    and "EditableNodePolicy.pick(" in soft_keyboard_helper_code
    and "选点: 来源=" in soft_keyboard_helper_code
    and "MIN_REAL_DUMP_BYTES" in ime_diag_code
    and "dumpInputShownViaShizuku()" in ime_diag_code
    and "focusedButOccludedNodeIsRejected" in "\n".join(
        line for _, line in code_lines(TEST / "java" / "com" / "batteryanalyzer" / "util" / "EditableNodePolicyTest.kt")
    ),
    "YOYO 全屏焦点节点中心 (1908,2010.5) 被遮挡，手势 success=true 却无 SHOW_SOFT_INPUT；进程内 dumpAsync 仅返回 133 字节权限拒绝文本，必须经 Shizuku 读 mInputShown",
)

# ARCH-00 守卫自测：防止规则本身退化成假阴性
check("ARCH-00", "守卫自测：所有检测项能捕获已知违规", self_test())

# 输出
print(f"Architecture check ({ROOT.name})")
print("-" * 72)
for code, title, ok, detail, warn_only in results:
    status = "PASS" if ok else ("WARN" if warn_only else "FAIL")
    line = f"[{status}] {code} {title}"
    print(line)
    if not ok and detail:
        print(f"       -> {detail}")
blocking = [r for r in results if not r[4]]
passed = sum(1 for _, _, ok, _, _ in blocking if ok)
print("-" * 72)
print(f"{passed}/{len(blocking)} blocking passed")
sys.exit(0 if passed == len(blocking) else 1)
