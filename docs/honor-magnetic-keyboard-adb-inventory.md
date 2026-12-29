# 荣耀磁吸键盘 ADB 全量功能清单（含触摸板定义 / 未启用 / 隐藏功能）

> 采集设备：HONOR CGA-W00（MagicOS / Android 11+），吸附配件 `HONOR Smart Touch Keyboard`（`bus=0x0006, VID=0x09c6, PID=0x0511`）。
> 采集时间：2026-12-29 13:09（本机当前运行态）。
> 采集方式：**纯只读 ADB 查询**，未安装/卸载应用、未修改系统设置、未反编译第三方 APK。
> 配套文档：[`README.md`](./README.md)（文档索引与开源说明）、[`field-bugs-and-fixes.md`](./field-bugs-and-fixes.md)（实战 Bug 与修复档案）、[`honor-magnetic-keyboard-right-click.md`](./honor-magnetic-keyboard-right-click.md)（右键机制）、[`honor-keycodes-complete.md`](./honor-keycodes-complete.md)（全量荣耀键值表）。

---

## 0. 结论先行：ADB 能查到什么、查不到什么

| 层级 | ADB 可查性 | 事实源 |
|---|---|---|
| HID 子节点拓扑、VID/PID、节点路径 | ✅ 完全可查 | `dumpsys input`、`getevent -il` |
| evdev 能力位（声明支持哪些键/轴/LED） | ✅ 完全可查 | `getevent -il` |
| `.kl` 键布局、`.idc` 设备配置、`.kcm` 字符映射 | ✅ 完全可查 | `cat /system/usr/...` |
| 触控板手势库全部参数（启用/禁用/阈值） | ✅ 完全可查（**220 项**） | `dumpsys input` → `Touchpad Input Mapper` |
| 系统级触控板/键盘/光标开关 | ✅ 可查 | `settings list secure/system` |
| 哪些功能**物理上存在但未被系统启用** | ✅ 可通过「能力位 ∩ 配置 ∩ Enable 标志」推断 | 上述交叉比对 |
| 哪些 HID 能力位**只是报告描述符声明、没有物理按键** | ⚠️ 需 `getevent -l` 实按验证 | 本报告已标注「声明≠物理键」 |
| 荣耀私有系统服务的手势逻辑（如 MagicOS 右键合成） | ❌ 未公开，无法从 ADB 读取源码 | 需实按 + 日志推断 |

**一句话**：ADB 能拿到「硬件声明的全部能力 + 系统当前启用的全部功能 + 被显式关闭的全部开关」，但**不能直接证明某个 HID 能力位背后一定有物理按键**。

---

## 1. 设备拓扑：一个磁吸键盘拆成 4 个 HID 子节点

来自 `getevent -il` 与 `dumpsys input`：

| 子节点 | 设备名 | 类别（Classes） | 关键能力 | 配置文件 |
|---|---|---|---|---|
| `/dev/input/event14` | `HONOR Smart Touch` | `TOUCH \| TOUCH_MT \| TOUCHPAD \| EXTERNAL` | `BTN_MOUSE`, `BTN_RIGHT`, `BTN_TOOL_*`, `ABS_X/Y/MT_*` | `Vendor_09c6_Product_0511.idc` |
| `/dev/input/event13` | `HONOR Smart Touch Consumer Control` | `KEYBOARD \| JOYSTICK \| EXTERNAL` | **148 个唯一 KEY/BTN 能力位**、`REL_HWHEEL`、`ABS_VOLUME` | `Vendor_09c6_Product_0511.kl` |
| `/dev/input/event12` | `HONOR Smart Touch Keyboard` | `KEYBOARD \| ALPHAKEY \| EXTERNAL` | 全键盘 + `KEY_COMPOSE`(127) + 媒体/编辑键，`LED_CAPSL/LED_MUTE` | `Vendor_09c6_Product_0511.kl` |
| `/dev/input/event11`（同 VID 不同 PID `2502`） | `HONOR Magic-Pencil 3 Keyboard` | `KEYBOARD \| EXTERNAL` | 手写笔键盘节点，`KEY_UNKNOWN`→evdev 240→Android 755 | `Generic.kl` / `Vendor_09c6_Product_0506.kl` |
| `/dev/input/event10`（`2502`） | `HONOR Magic-Pencil 3 Mouse` | `CURSOR \| EXTERNAL` | `BTN_MOUSE`, `BTN_RIGHT`, `BTN_MIDDLE`, `REL_X/Y/WHEEL` | `Generic.kl` |

- 四个 `0511` 子节点共享 `SysfsRootPath: /sys/devices/virtual/misc/uhid/0006:09C6:0511.000A`，即同一 BLE HID 配件；
- `InputReader` 合并为逻辑设备 `Device 19: HONOR Smart Touch`，`Sources: KEYBOARD | TOUCHSCREEN | MOUSE | TOUCHPAD | JOYSTICK`（`0x0110311b`），`IsTouchKeyboard: true`、`HasAppSwitch: true`、`HasFnKey: false`、`IsKeyboardSixRows: true`；
- 逻辑设备挂载 4 个 Mapper：`Keyboard Input Mapper`、`Cursor Input Mapper`、`Touchpad Input Mapper`、`Joystick Input Mapper`（摇杆通道由 `ABS_VOLUME` 伪装，实为 Consumer Control 的滚轮/音量条）。

---

## 2. `.idc` 设备定义（22 行全量解读）

`/system/usr/idc/Vendor_09c6_Product_0511.idc`，文件头注释 `# Honor changan keyboard configuration file`：

| 配置项 | 值 | 含义 / 状态 |
|---|---|---|
| `device.internal` | `0` | 外部配件 |
| `device.hasMicLed` | `1` | **带麦克风静音指示灯**（对应 `key 176 MIC_MUTE`） |
| `device.isTouchKeyboard` | `1` | 触摸键盘 |
| `device.appSwitch` | `1` | 支持应用切换手势 |
| `device.fnKey` | **`0`** | **⚠️ Fn 键功能被显式关闭**（隐藏/未启用功能） |
| `device.isKeyboardSixRows` | `1` | 六行键盘布局 |
| `touch.exponentialV` | `1.5` | 光标速度指数曲线 |
| `touch.amplitudeV` | `10` | 光标速度幅度 |
| `touch.zoomA` | `2.2` | 缩放/滚动加速度系数 |
| `touch.exponentialA` | `1.1` | 加速度指数 |
| `touch.amplitudeA` | `3000.0` | 加速度幅度 |
| `touch.compensationA` | `0.7` | 加速度补偿 |

> `device.fnKey = 0` 与 `dumpsys input` 的 `HasFnKey: false` 一致：即便 HID 报告了 Fn 组合键，系统层也不把它当独立 Fn 修饰键处理。

---

## 3. `.kl` 键布局全量（102 条 key + 11 条 LED）

`/system/usr/keylayout/Vendor_09c6_Product_0511.kl`，文件头 `# honor hey3 keyboard layout`。

### 3.1 标准按键（evdev → Android 键名）

| evdev 范围 | 数量 | 对应功能 |
|---|---|---|
| `1–13` | 13 | `ESCAPE`, `1–0`, `MINUS`, `EQUALS` |
| `14–28` | 15 | `DEL`, `TAB`, `Q–P`, `LEFT_BRACKET`, `RIGHT_BRACKET`, `ENTER` |
| `29–43` | 15 | `CTRL_LEFT`, `A–L`, `SEMICOLON`, `APOSTROPHE`, `GRAVE`, `SHIFT_LEFT`, `BACKSLASH` |
| `44–58` | 14 | `Z–M`, `COMMA`, `PERIOD`, `SLASH`, `SHIFT_RIGHT`, `ALT_LEFT`, `SPACE`, `CAPS_LOCK` |
| `59–68, 86` | 11 | `F1–F10` + 额外 `BACKSLASH`(86) |
| `97, 99, 100` | 3 | `CTRL_RIGHT`, `SYSRQ`, `ALT_RIGHT` |
| `102–111` | 10 | `MOVE_HOME`, `DPAD_UP/LEFT/RIGHT/DOWN`, `PAGE_UP/DOWN`, `MOVE_END`, `FORWARD_DEL` |
| `113–115` | 3 | `VOLUME_MUTE`, `VOLUME_DOWN`, `VOLUME_UP` |
| `125–126, 158` | 3 | `META_LEFT`, `META_RIGHT`, `BACK` |
| `224–225` | 2 | `BRIGHTNESS_DOWN`, `BRIGHTNESS_UP` |

**注意**：`key 127 (KEY_COMPOSE)`、`key 139 (KEY_MENU)`、`key 158` 之外的部分键在本 `.kl` 中**未显式定义**，按 AOSP 规则回退到 `Generic.kl`（如 `key 127 MENU` → `KEYCODE_MENU` 82）。

### 3.2 荣耀 OEM / 隐藏功能键（18 条，重点）

| evdev | `.kl` 键名 | Android KeyEvent | 功能与状态 |
|---|---|---|---|
| `176` | `MIC_MUTE` |  mic mute（系统消费） | 麦克风静音，对应 IDC `hasMicLed=1` |
| `230` | `VOICE_INPUT` | **745** | 语音输入唤醒键（键盘侧；笔身 755 来自 `key 240 STYLUS_DOUBLE_CLICK`） |
| `231` | `TOUCHPAD_BRIGHTNESS_DOWN` | 私有 OEM | **触控板调低亮度手势**（DTS2026011254985） |
| `232` | `TOUCHPAD_BRIGHTNESS_UP` | 私有 OEM | **触控板调高亮度手势** |
| `233` | `TOUCHPAD_VOLUME_DOWN` | 私有 OEM | **触控板调低音量手势** |
| `234` | `TOUCHPAD_VOLUME_UP` | 私有 OEM | **触控板调高音量手势** |
| `422` | `SCREEN_OFF` | 熄屏 | 熄屏键（DTS AR000G5TLO） |
| `576` | `SCREEN_RECORD` | 756 | 录屏 |
| `577` | `TOUCHPAD` | 757 | 触摸板开关 |
| `579` | `CAMERA_FRONT` | 759 | 前摄 |
| `608` | `HONOR_SEARCH` | 760 | `?` / 荣耀搜索（InputDispatcher 层消费，无障碍收不到） |
| `609` | `NOTEPAD` | 761 | 备忘录 |
| `610` | `APP1` | 762 | 自定义应用 1 |
| `611` | `APP2` | 763 | 自定义应用 2 |

> 这些 OEM 键在 `Vendor_09c6_Product_0506.kl` 等手写笔/键盘布局中也有对应条目，详见 `honor-keycodes-complete.md`。

### 3.3 LED 定义（11 条，多数未启用）

```
led 0x00 NUM_LOCK     led 0x01 CAPS_LOCK   led 0x02 SCROLL_LOCK
led 0x03 COMPOSE      led 0x04 KANA        led 0x05 SLEEP
led 0x06 SUSPEND      led 0x07 MUTE        led 0x08 MISC
led 0x09 MAIL         led 0x0a CHARGING
```

`getevent -il` 显示键盘节点实际只声明 `LED_CAPSL`、`LED_MUTE` 两个能力位；其余 9 个 LED（MAIL / CHARGING / SLEEP / SUSPEND / KANA / COMPOSE 等）是 `.kl` 预留定义，**硬件或未启用**。

---

## 4. Consumer Control 隐藏能力位（148 个唯一用法）

`/dev/input/event13` 声明了 **148 个唯一 `KEY_/BTN_` 能力位**，但 `0511.kl` 仅显式映射其中一小部分，其余走 `Generic.kl` 或被 MagicOS 消费。

**重要说明**：HID 报告描述符常把整组标准用法一次性声明，**能力位 ≠ 物理按键**。以下是「声明存在、但 `.kl` 未显式定义」的代表性功能，按类别整理，供实按验证：

| 类别 | 代表性能力位 | 说明 |
|---|---|---|
| 语音 / 助手 | `KEY_VOICECOMMAND`, `KEY_ASSISTANT`, `KEY_DICTATE`, `KEY_EMOJI_PICKER`, `KEY_SEARCH`, `KEY_CHAT` | 语音命令、助手、听写、表情选择器；多数由 MagicOS 私有层接管 |
| 键盘输入辅助 | `KEY_KBDINPUTASSIST_P`, `KEY_KBDINPUTASSIST_N`, `KEY_KBD_LAYOUT_NEXT` | 输入法切换 / 布局切换 |
| 亮度 / 背光 | `KEY_BRIGHTNESS_AUTO`, `KEY_BRIGHTNESS_MIN/MAX`, `KEY_KBDILLUMTOGGLE`, `KEY_KBDILLUMDOWN/UP` | 自动亮度、键盘背光调节 |
| 媒体 / 影音 | `KEY_PVR`, `KEY_SUBTITLE`, `KEY_CHANNELUP/DOWN`, `KEY_RED/GREEN/YELLOW/BLUE`, `KEY_TV`, `KEY_DVD`, `KEY_AUDIO`, `KEY_VIDEO`, `KEY_MEDIA_REPEAT` | 电视/机顶盒类消费键，平板端大概率无物理键 |
| 办公 / 文档 | `KEY_WORDPROCESSOR`, `KEY_EDITOR`, `KEY_SPREADSHEET`, `KEY_GRAPHICSEDITOR`, `KEY_PRESENTATION`, `KEY_DATABASE`, `KEY_DOCUMENTS`, `KEY_SPELLCHECK` | 办公应用快捷启动 |
| 系统 / 任务 | `KEY_TASKMANAGER`, `KEY_CONTROLPANEL`, `KEY_APPSELECT`, `KEY_BUTTONCONFIG`, `KEY_JOURNAL`, `KEY_SCREENSAVER`, `KEY_LOGOFF` | 任务管理器、控制面板等 |
| 编辑 / 文件 | `KEY_UNDO`, `KEY_REDO`, `KEY_CUT`, `KEY_COPY`, `KEY_PASTE`, `KEY_FIND`, `KEY_SAVE`, `KEY_NEW`, `KEY_CLOSE`, `KEY_REFRESH`, `KEY_PRINT` | 部分与 `Fn + 字母` 组合复用 |
| 其他 | `KEY_CALC`, `KEY_CAMERA`, `KEY_CALENDAR`, `KEY_ADDRESSBOOK`, `KEY_MESSENGER`, `KEY_VOICEMAIL`, `KEY_NEWS`, `KEY_FINANCE`, `KEY_GAMES`, `KEY_ZOOMIN/OUT/RESET`, `KEY_HOMEPAGE`, `KEY_CONFIG`, `KEY_SCALE` | 声明存在，需实按确认 |

另有 `REL_HWHEEL` / `REL_HWHEEL_HI_RES`（水平滚轮）、`ABS_VOLUME`（范围 1..714，音量/滚轮条）与 `MSC_SCAN`。

---

## 5. 触控板定义与手势参数（220 项，含全部未启用项）

### 5.1 硬件能力（`/dev/input/event14`）

| 项目 | 实测值 |
|---|---|
| 按键能力 | `BTN_MOUSE`(272), **`BTN_RIGHT`(273)**, `BTN_TOUCH`, `BTN_TOOL_FINGER`, `BTN_TOOL_DOUBLETAP`, `BTN_TOOL_TRIPLETAP`, `BTN_TOOL_QUADTAP`, `BTN_TOOL_QUINTTAP` |
| 绝对坐标 | `ABS_X` 0..3684 (res 36), `ABS_Y` 0..2176 (res 31) |
| 多点触控 | `ABS_MT_SLOT` 0..9（**10 触点**）、`ABS_MT_POSITION_X/Y`、`ABS_MT_TRACKING_ID` 0..65535 |
| 时间戳 | `MSC_TIMESTAMP` |
| input props | `INPUT_PROP_POINTER`, `INPUT_PROP_DIRECT` |
| 方向 | `Orientation: Rotation270`（Cursor Input Mapper 也是 `Rotation270`） |
| 光标轴 | `XScale=YScale=1.312`, `ViewportDensityDpi=420`, `HaveVWheel=true`, `HaveHWheel=false` |

### 5.2 已启用的手势（15 项）

| 参数 | 值 | 功能 |
|---|---|---|
| `Device Touchpad` | `true` | 触控板模式 |
| `Tap Enable` | `true` | 轻点点击 |
| `Pinch Enable` | `true` | 双指捏合缩放 |
| `Three Finger Click Enable` | `true` | 三指点击 |
| `Three Finger Swipe Enable` | `true` | 三指滑动 |
| `Zero Finger Click Enable` | `true` | 零指（悬停/边缘）点击 |
| `Pointer Acceleration` | `true` | 指针加速 |
| `Invert Scrolling` | `true` | 自然滚动（对应 `touchpad_natural_scrolling=1`） |
| `Drumroll Suppression Enable` | `true` | 快速滚动抑制 |
| `Fling Buffer Suppress Zero Length Scrolls` | `true` | 惯性与零长度滚动抑制 |
| `Suppress Immediate Tapdown` | `true` | 抑制立即点按 |
| `Compute Surface Area from Pressure` | `true` | 压力→接触面积换算 |
| `Trend Classifying Filter Enabled` | `true` | 趋势分类滤波 |
| `Use Custom Touchpad Pointer Accel Curve` | `true` | 自定义指针加速曲线 |
| `Use Custom Touchpad Scroll Accel Curve` | `true` | 自定义滚动加速曲线 |

### 5.3 显式禁用的手势 / 隐藏功能（28 项，重点清单）

| 参数 | 值 | 潜在功能与影响 |
|---|---|---|
| **`Button Right Click Zone Enable`** | **`false`** | **右下角右键区域手势未启用**（但 `Zone Width/Height=20` 已预置）；官方称需配件固件升级支持 |
| `Drag and Scroll Enable` | `false` | 拖拽同时滚动被禁用 |
| `Tap Drag Enable` / `Tap Drag Lock Enable` | `false` / `false` | 轻点拖拽 / 拖拽锁定（双击后拖动）未启用 |
| `T5R2 Three Finger Click Enable` | `false` | T5R2 规范的三指点击（与 `Three Finger Click Enable=true` 的旧路径并存） |
| `Australian Scrolling` | `false` | 澳洲反向滚动未启用 |
| `Enable Haptic Button Generation` | `false` | 触感按钮生成未启用 |
| `Use Custom Haptic Button Force Thresholds` | `false` | 自定义触感压力阈值未启用 |
| `Use Dynamic Haptic Thresholds` | `false` | 动态触感阈值未启用 |
| `Device Pointing Stick` / `Device Mouse` | `false` / `false` | 指点杆/鼠标模式未启用 |
| `Integrated Touchpad` | `false` | 非内置触控板 |
| `Palm Filter Top Edge Enable` | `false` | 顶边掌托过滤未启用 |
| `Finger Merge Filter Enabled` | `false` | 手指合并滤波未启用 |
| `Stationary Wiggle Filter Enabled` | `false` | 静止抖动滤波未启用 |
| `Filter Low Pressure` | `false` | 低压滤波未启用 |
| `Force Touch Count To Match Finger Count` | `false` | 强制触点数匹配未启用 |
| `Delay On Possible Liftoff` | `false` | 离屏延迟未启用 |
| `Smooth Accel` | `false` | 平滑加速未启用 |
| `Mouse Accel Curves` / `Mouse Scroll Curves` / `Old Mouse Accel Curves` / `Use Custom Mouse Pointer Accel Curve` | 全 `false` | 鼠标曲线相关配置未启用 |
| `Tracing Enabled` / `Trend Classifying 2nd-order Motion Enabled` / `Event Logging Enable` | 全 `false` | 调试追踪与事件日志未启用（可通过 `setprop` 打开） |
| `Tap Paused` | `false` | 轻点未暂停 |

### 5.4 关键手势阈值（数值型隐藏参数）

| 参数 | 值 | 意义 |
|---|---|---|
| `Button Right Click Zone Width / Height` | `20.0` / `20.0` | 右下角右键区域尺寸预置 |
| `Right Click Second Finger Age Thresh` | `0.500000` s | 双指右键：第二指年龄阈值 |
| `Right Click Start Time Diff Thresh` | `0.100000` s | 双指右键：起始时间差阈值 |
| `Bottom Zone Size` | `10.000000` | 底部区域尺寸 |
| `Button Evaluation Timeout` | `0.050000` s | 按钮判定超时 |
| `Button Finger Timeout` | `0.030000` s | 按钮手指超时 |
| `Button Move Distance` | `10.000000` | 按压允许位移 |
| `Button Max Distance From Expected` | `20.000000` | 期望位置偏差 |
| `Tap Timeout` / `Inter-Tap Timeout` | `0.200000` / `0.150000` s | 轻点/双击窗口 |
| `One Finger Click Wiggle Timeout` | `0.200000` s | 单指点击抖动窗口 |
| `Palm Edge Zone Width` / `Palm Pressure` | `14.0` / `200.0` | 掌托边缘过滤 |
| `Evaluation Timeout` | `0.150000` s | 手势评估超时 |
| `Input Queue Delay / Max / Min` | `0.000 / 0.017 / 0.000` s | 输入队列延迟 |
| `Max Finger Stationary Speed` | `0.000000` | 静止手指速度阈值 |
| `Log Path` | `/var/log/xorg/touchpad_activity_log.txt` | 手势库遗留日志路径（X11 兼容字段，Android 端不落盘） |

---

## 6. 系统设置中的相关开关（当前运行态）

`settings list secure`：

| 键 | 当前值 | 含义 |
|---|---|---|
| `show_ime_with_hard_keyboard` | `1` | 连接实体键盘时允许软键盘（本 App 已写入） |
| `Double_Touch_Keycode` | `131` | 荣耀私有双击键值配置 |
| `Single_Touch_Keycode` | `-1` | 荣耀私有单击键值配置（未启用） |
| `accessibility_soft_keyboard_mode` | `536870912` | 无障碍软键盘模式 |
| `accessibility_mouse_keys_use_primary_keys` | `1` | 鼠标键无障碍 |
| `secure_gesture_navigation` | `1` | 手势导航 |
| `keyPowerWakeSilentlyOpened` | `1` | 电源键静默唤醒 |
| `persist.sys.shortcut.power_double_click_open_target_app` | 空 | 电源双击快捷启动未配置 |
| `persist.sys.shortcut.vol_down_double_click_open_target_app` | 空 | 音量下双击快捷启动未配置 |

`settings list system`：

| 键 | 当前值 | 含义 |
|---|---|---|
| `touchpad_tap_to_click` | `1` | **轻点以点按：已开启** |
| `touchpad_natural_scrolling` | `1` | **自然滚动：已开启** |
| `keyboard_vibration_enabled` | `0` | 键盘振动：关闭（未启用功能） |
| `keyboard_edge_prevent_accidental_touch` | `0` | 键盘边缘防误触：关闭 |
| `mouse_scrolling_acceleration` | `0` | 鼠标滚动加速：关闭 |
| `pointer_scale` | `1.5` | 指针大小 1.5× |
| `pointer_location` / `show_touches` | `0` / `0` | 指针位置/触摸显示（调试开关，未开） |
| `touch_disable_mode` | `0` | 触摸未禁用 |

`pm list features`：`feature:hihonor.android.hardware.stylus`（手写笔），无 `android.hardware.touchpad` 标准 feature 声明——MagicOS 通过私有栈提供触控板能力。

---

## 7. 「隐藏 / 未启用功能」总表（按成因分类）

| 类别 | 功能 | 当前状态 | 依据 |
|---|---|---|---|
| **IDC 显式禁用** | Fn 独立修饰键 | `device.fnKey=0` / `HasFnKey=false` | `.idc` + `dumpsys input` |
| **IDC 声明但无对应键** | 麦克风 LED | `device.hasMicLed=1`，但 `LED_MUTE` 是唯一 LED 能力位之一 | `.idc` + `getevent -il` |
| **.kl 预留但无硬件能力** | 9 个 LED（NUM/SCROLL/COMPOSE/KANA/SLEEP/SUSPEND/MISC/MAIL/CHARGING） | 仅声明 11 条，硬件仅 2 个 | `.kl` vs `getevent -il` |
| **.kl 预留 OEM 键** | `TOUCHPAD_BRIGHTNESS_*`、`TOUCHPAD_VOLUME_*`、`SCREEN_OFF`、`APP1/APP2`、`NOTEPAD` | 键布局存在，物理触发方式待实按 | `0511.kl` |
| **HID 能力位声明但 KL/系统未启用** | 语音命令/助手/听写/表情选择器、自动亮度、键盘背光、办公/影音/电视快捷键等 148 用法中的绝大多数 | 声明≠物理键，多数未映射或被 MagicOS 消费 | `getevent -il` vs `0511.kl` |
| **手势库显式关闭** | 右下角右键区域、拖拽滚动、轻点拖拽/锁定、触感按钮、澳洲滚动、掌托顶边过滤、手指合并滤波、平滑加速等 28 项 | `Enable=false` | `dumpsys input` Gesture properties |
| **系统设置关闭** | 键盘振动、边缘防误触、鼠标滚动加速、指针位置调试 | `0` | `settings list system` |
| **需配件固件升级** | 右下角单指按压右键 | 官方称需升级配件版本；本机 `Button Right Click Zone Enable=false` | 荣耀支持文档 + 本机转储 |
| **系统层独占消费** | 760 `HONOR_SEARCH`、745 语音输入（部分场景） | 无障碍 `onKeyEvent` 收不到 | 12,936 行 `_key_monitor.log` |

---

## 8. ADB 复核命令（可重复执行）

```bash
# 1. 完整输入栈转储（含 220 项手势参数）
adb shell dumpsys input > input.txt

# 2. HID → evdev 能力位全量
adb shell getevent -il > getevent_il.txt

# 3. 键盘/触控板配置
adb shell cat /system/usr/keylayout/Vendor_09c6_Product_0511.kl
adb shell cat /system/usr/idc/Vendor_09c6_Product_0511.idc

# 4. 系统开关
adb shell settings list secure | grep -i -E "touch|mouse|pointer|keyboard|gesture"
adb shell settings list system  | grep -i -E "touchpad|keyboard|pointer"

# 5. 实按验证某个隐藏功能是否真的存在物理键
adb shell getevent -l
# 然后按对应按键/手势，观察 /dev/input/event1x 上报的 evdev 码

# 6. 打开 gestures 调试日志（可不改系统设置，仅改 prop）
adb shell setprop log.tag.TouchpadInputMapperGestures DEBUG
```

---

## 9. 顺带发现的运行态异常（与 745 直接相关）

本次采集时 `settings get secure enabled_accessibility_services` 的**实际值**为：

```
com.hihonor.globalwrite/com.hihonor.globalwrite.service.WriteAccessibilityService:
com.limelight.qiin/com.limelight.services.KeyboardAccessibilityService
```

**我们的 `com.batteryanalyzer/com.batteryanalyzer.keymap.KeyMappingService` 当前不在已启用无障碍服务列表中**（而 12:53 的采集里它还在）。同时 `show_ime_with_hard_keyboard=1` 已生效。

这意味着此刻按 745 时：
- 我们的 `onKeyEvent()` 根本不会被调用，任何 `SoftKeyboardHelper.toggleFromAccessibility()` 修复都无从触发；
- 需要在「设置 → 无障碍 → 已下载的服务」中重新打开「键值映射服务」，再测 745 → 软键盘。

这也解释了为什么单靠改代码修 toggle 仍然「有时能、有时不能」——**服务开关本身也是状态的一部分**。排查 745 时须按固定顺序核对三件事：① `enabled_accessibility_services` 包含 `KeyMappingService`；② `show_ime_with_hard_keyboard=1`；③ 前台窗口存在可编辑节点（V+ 串流 `SurfaceView` 无 `InputConnection`，不属于本链路）。详见 [`field-bugs-and-fixes.md`](./field-bugs-and-fixes.md) §3。

---

## 10. 参考与原始证据

- 本机原始转储（本次采集，保存在作者本地工作区 `_kbd_dump/`，**不随仓库发布**）：`input.txt`（1551 行）、`getevent_il.txt`（340 行）、`0511.kl`（132 行）、`0511.idc`（22 行）；可按第 8 节命令在同类设备上复现
- 历史证据：`_dumpsys_input.txt`、`_getevent_il.txt`、`_key_monitor.log`（12,936 行，本地留存）
- AOSP：`TouchpadInputMapper.cpp`、`external/libchrome-gestures`、`source.android.com/docs/core/interaction/input/touch-devices`
- 荣耀支持文档：https://www.honor.com/cn/support/content/zh-cn15886874/
