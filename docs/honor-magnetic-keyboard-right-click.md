# 荣耀磁吸键盘「右键」实现机制（完整技术文档）

> 适用设备：HONOR CGA-W00（MagicOS / Android 11+）搭配 `HONOR Smart Touch Keyboard`（磁吸智能触控键盘）与 `HONOR Magic-Pencil 3`。
> 证据来源：本机 `dumpsys input`、`getevent -il`、`_key_monitor.log`（12,936 行）、`Vendor_09c6_Product_0511.kl`、荣耀官方支持文档、AOSP 官方文档与源码。
> 配套文档：[`README.md`](./README.md)（文档索引）、[`honor-keycodes-complete.md`](./honor-keycodes-complete.md)（荣耀全量键值表）、[`honor-magnetic-keyboard-adb-inventory.md`](./honor-magnetic-keyboard-adb-inventory.md)（ADB 全量硬件/手势/隐藏功能清单）。

---

## 0. 一句话结论

**荣耀磁吸键盘的触控板右键不是普通「按键」，而是一个由触控板手势识别层合成出的鼠标次键事件：**

```
右下区域单指按压（触控板 ABS 坐标）
  → TouchpadInputMapper / libchrome-gestures 区域判定
  → evdev BTN_RIGHT (0x111 / 273)
  → Android MotionEvent.BUTTON_SECONDARY / ACTION_BUTTON_PRESS / ACTION_CONTEXT_CLICK
  → 应用 onGenericMotionEvent / setOnContextClickListener
```

它**不经过 `.kl` 键布局，不产生 `KeyEvent`，因此无障碍服务的 `onKeyEvent()` 收不到**。这与键盘上的菜单键（`KEY_COMPOSE` → `KEYCODE_MENU`）和手写笔侧键（`BTN_STYLUS` → `BUTTON_SECONDARY`）是三条不同的链路。

---

## 1. 先分清「右键」的四种形态

| 形态 | 用户动作 | evdev 信号 | Android 层表现 | 能否被无障碍 `onKeyEvent` 收到 |
|---|---|---|---|---|
| **A. 触控板右键（本文主线）** | 触控板**右下区域单指按压** | `BTN_RIGHT`(273) 合成 | `MotionEvent.BUTTON_SECONDARY` / `ACTION_CONTEXT_CLICK` | ❌ 不能 |
| **B. 触控板「更多功能」** | 单指按压或**双指轻按** | 手势层合成上下文点击 | `ACTION_CONTEXT_CLICK` / 系统上下文菜单 | ❌ 不能 |
| **C. 键盘菜单/应用键** | 键盘右下角菜单键（若存在） | `KEY_COMPOSE`(127) / `KEY_MENU`(139) | `KeyEvent.KEYCODE_MENU`(82) | ✅ 能（若未被系统消费） |
| **D. 手写笔/鼠标右键** | Magic-Pencil 3 鼠标右键或笔身侧键 | `BTN_RIGHT`(273) / `BTN_STYLUS`(330) | `MotionEvent.BUTTON_SECONDARY` | ❌ 不能 |

> 荣耀官方支持文档把「更多功能」定义为**单指按压或双指轻按**，而把「单击鼠标右键」单独定义为**在右下区域单指按压**——所以不要按 PC 习惯把「双指轻点」直接等同于右键，这是荣耀与 Chromebook 默认配置的差异。

---

## 2. 本机实测硬件与输入节点清单

来自 `_dumpsys_input.txt` 与 `_getevent_il.txt`（`adb shell dumpsys input` / `getevent -il`）：

| 设备名 | 节点 | bus / VID:PID | Android Classes | 按键布局 / IDC | 关键能力 |
|---|---|---|---|---|---|
| `HONOR Smart Touch` | `/dev/input/event14` | `0006:09c6:0511` | `TOUCH \| TOUCH_MT \| TOUCHPAD \| EXTERNAL` | `Vendor_09c6_Product_0511.idc`，无独立 `.kl` | `BTN_MOUSE`, `BTN_RIGHT`, `BTN_TOOL_FINGER`, `BTN_TOOL_DOUBLETAP`…`BTN_TOOL_QUINTTAP`, `BTN_TOUCH`; `ABS_X/Y`(0..3684 / 0..2176), `ABS_MT_*`(10 slots) |
| `HONOR Smart Touch Keyboard` | `/dev/input/event12` | `0006:09c6:0511` | `KEYBOARD \| ALPHAKEY \| EXTERNAL` | `Vendor_09c6_Product_0511.kl` | 全键盘 + `KEY_COMPOSE`(127), `KEY_RIGHTMETA`, `KEY_PROPS`, `KEY_STOP`, `KEY_AGAIN`… |
| `HONOR Smart Touch Consumer Control` | `/dev/input/event13` | `0006:09c6:0511` | `KEYBOARD \| JOYSTICK \| EXTERNAL` | `Vendor_09c6_Product_0511.kl` | 消费电子控制键（截图/录屏/音量等） |
| `HONOR Magic-Pencil 3 Keyboard` | `/dev/input/event11` | `0005:09c6:2502` | `KEYBOARD \| EXTERNAL` | `Generic.kl` | 含 `KEY_COMPOSE`；`key 240 STYLUS_DOUBLE_CLICK` 由 `Vendor_09c6_Product_0506.kl` 生效于对应设备 |
| `HONOR Magic-Pencil 3 Mouse` | `/dev/input/event10` | `0005:09c6:2502` | `CURSOR \| EXTERNAL` | `Generic.kl` | `BTN_MOUSE`, **`BTN_RIGHT`**, `BTN_MIDDLE`; `REL_X/Y/WHEEL` |

**关键事实**：
- 三个磁吸键盘子设备共享同一个 `uhid` 根路径 `/sys/devices/virtual/misc/uhid/0006:09C6:0511.000A`，说明是同一 HID 配件拆出的多个 evdev 子节点（键盘 / 触控板 / 消费控制）；
- `InputReader` 把它们合并为逻辑设备 `Device 19: HONOR Smart Touch`，`Sources: KEYBOARD | TOUCHSCREEN | MOUSE | TOUCHPAD | JOYSTICK`（`0x0110311b`），`IsTouchKeyboard: true`；
- 触控板节点**明确声明了 `BTN_RIGHT` 能力位**，同时具备 `INPUT_PROP_POINTER | INPUT_PROP_DIRECT`。

---

## 3. 荣耀官方定义的右键手势

来源：荣耀支持文档《使用触控手势，实现多样操作》（[zh-cn15886874](https://www.honor.com/cn/support/content/zh-cn15886874/)、[zh-cn15898466](https://www.honor.com/cn/support/content/zh-cn15898466)，MagicOS 10.0）及 MagicPad 4 智能触控键盘配件页。

| 手势 | 官方定义 |
|---|---|
| **单击鼠标右键** | **在触控板右下区域单指按压**，模拟单击鼠标右键 |
| **单击鼠标左键** | 在其余区域单指按压，模拟单击鼠标左键 |
| **更多功能** | 单指按压或**双指轻按** |
| 选择对象 / 移动对象 | 单指点击 / 单指按压滑动 |
| 滚动 / 缩放 | 双指左右滑动 / 双指捏合 |
| 亮度 / 音量 | 左侧边缘上下滑动 / 右侧边缘上下滑动 |

**启用条件（官方要求）**：
1. 平板吸附到键盘后打开蓝牙，按屏幕提示完成配件配对；
2. `设置 > 辅助功能 > 触摸板与光标`，确认「**轻点以点按**」开关已开启；
3. `设置 > 系统和更新 > 软件更新 > 配件版本`，将键盘固件升级到最新版——右下角右键是**配件固件版本迭代加入**的功能（荣耀俱乐部帖证实 MagicPad 3/3 Pro 在配件升级后新增「触摸板右下角模拟鼠标右键点击」）；
4. 触控手势不受平板导航手势开关影响，开启三键导航仍生效。

---

## 4. 完整链路 A：触控板右下角右键（核心）

### 4.1 第一层：evdev 按钮码

Linux `input-event-codes.h` 中：

| 常量 | 十进制 / 十六进制 | 含义 |
|---|---|---|
| `BTN_MOUSE` | 272 / `0x110` | 鼠标主键（`BTN_LEFT` 同值） |
| `BTN_RIGHT` | **273 / `0x111`** | 鼠标次键（右键） |
| `BTN_STYLUS` | 330 / `0x14a` | 触控笔侧键 |
| `BTN_STYLUS2` | 331 / `0x14b` | 触控笔第二侧键 |

本机 `HONOR Smart Touch`（`/dev/input/event14`）的 `KEY (0001)` 能力位包含 `BTN_MOUSE` 与 `BTN_RIGHT`，但**没有 `BTN_LEFT` 独立位**。右下角按压是否由固件直接上报 `BTN_RIGHT`，还是由手势库在识别区域后合成，需用 `getevent -l` 实测（见第 8 节）。

### 4.2 第二层：AOSP TouchpadInputMapper + libchrome-gestures

AOSP 的 `InputReader` 为触控板加载 `TouchpadInputMapper`（`frameworks/native/services/inputflinger/reader/mapper/TouchpadInputMapper.cpp`），内部使用 `external/libchrome-gestures` 做手势识别：接收 `HardwareState`（触点坐标集合 + 按钮状态），经解释器栈输出 `Gesture`（指针移动、滚动、点击等），再由 `consumeGesture()` 转成 Android 事件。

**本机 `dumpsys input` 中 `Touchpad Input Mapper` 实测参数**（来自 `_dumpsys_input.txt` 第 296 行起的 `Gesture properties`）：

| 参数 | 实测值 | 意义 |
|---|---|---|
| `Device Touchpad` | `true` | 按触控板路径处理 |
| `Orientation` | `Rotation270` | 坐标旋转 270° |
| `Tap Enable` | `true` | 轻点点击已启用 |
| `Button Right Click Zone Enable` | **`false`** | 本次转储时右下角右键区域手势**未启用** |
| `Button Right Click Zone Width / Height` | `20.000000` / `20.000000` | 右下角区域尺寸参数（百分比/归一化单位，已预置） |
| `Right Click Second Finger Age Thresh` | `0.500000` | 双指右键：第二根手指年龄阈值（秒） |
| `Right Click Start Time Diff Thresh` | `0.100000` | 双指右键：起始时间差阈值（秒） |
| `Three Finger Click Enable` | `true` | 三指点击启用 |
| `Zero Finger Click Enable` | `true` | 零指点击启用 |
| `Button Evaluation Timeout` | `0.050000` | 按钮判定超时（秒） |
| `Button Move Distance` | `10.000000` | 按压允许的移动距离 |
| `Tap Timeout` | `0.200000` | 轻点判定窗口（秒） |
| `Pointer capture mode` | `UNCAPTURED` | 指针未捕获 |

> **重要判读**：`Button Right Click Zone Enable=false` 与官方「右下区域单指按压=右键」并存，可能原因是：① 该转储时键盘配件版本尚未开启区域手势；② 荣耀在私有输入层而非 libchrome-gestures 中合成右键。两种可能都可以通过第 8 节的 `getevent -l` 实测一锤定音，不应凭猜测断言固件内部实现。

### 4.3 第三层：evdev → Android MotionEvent（AOSP 官方规范）

AOSP《触摸设备》文档明确给出按钮映射表：

| evdev 按钮 | Android `MotionEvent` 常量 |
|---|---|
| `BTN_LEFT` / `BTN_MOUSE` | `BUTTON_PRIMARY` |
| **`BTN_RIGHT`** | **`BUTTON_SECONDARY`** |
| `BTN_MIDDLE` | `BUTTON_MIDDLE` |
| `BTN_BACK` / `BTN_SIDE` | `BUTTON_BACK`（同时合成 `KEYCODE_BACK`） |
| `BTN_FORWARD` / `BTN_EXTRA` | `BUTTON_FORWARD`（同时合成 `KEYCODE_FORWARD`） |
| `BTN_STYLUS` | `BUTTON_SECONDARY` |
| `BTN_STYLUS2` | `BUTTON_TERTIARY` |

分发到应用时的事件形态：
- `MotionEvent.ACTION_BUTTON_PRESS` / `ACTION_BUTTON_RELEASE`，`event.actionButton == MotionEvent.BUTTON_SECONDARY`；
- 或 `ACTION_DOWN` / `ACTION_UP` 中 `event.buttonState and MotionEvent.BUTTON_SECONDARY != 0`；
- 语义化入口 `ACTION_CONTEXT_CLICK`（API 23+，由 `View.performContextClick()` / `setOnContextClickListener` 接收），官方说明「上下文单击通常发生在鼠标指针右键单击或触笔按钮按下」；
- 事件来源 `event.source` 为 `SOURCE_MOUSE` 或 `SOURCE_TOUCHPAD`（不是 `SOURCE_TOUCHSCREEN`）。

### 4.4 为什么无障碍 `onKeyEvent()` 收不到右键

`AccessibilityService.onKeyEvent(KeyEvent)` 只接收 `InputDispatcher` 分发的**键盘按键事件**。触控板右键走的是 `MotionEvent` 按钮通道，不会生成 `KeyEvent`；而 `AccessibilityService` 也不接收 `MotionEvent`。

因此：
- `KeyMappingService.onKeyEvent()` 无法拦截触控板右键；
- 无障碍层唯一相关的入口是 `AccessibilityNodeInfo.ACTION_CONTEXT_CLICK`（API 23+，对已标记 `contextClickable` 的节点执行上下文点击），但它是**主动触发**而非全局监听；
- 要全局捕获/重映射右键，只能走底层 `getevent -l` + Shizuku（与本项目 `StylusKeyWatch` / `EvdevStream` 同架构），或 `EVIOCGRAB` / `uinput` 注入。

---

## 5. 完整链路 B：键盘菜单键（若物理存在）

这是唯一会走 `KeyEvent` 的「右键类」按键：

```
USB HID 0x07 0x0065 (Keyboard Application / ContextMenu)
  → Linux evdev KEY_COMPOSE (127 / 0x7f)
  → .kl: key 127 MENU
  → Android KeyEvent.KEYCODE_MENU (82 / 0x52)
```

本机证据：
- `HONOR Smart Touch Keyboard` 与 `HONOR Magic-Pencil 3 Keyboard` 的 `KEY (0001)` 能力位均包含 `KEY_COMPOSE`；
- 本机 `_kl/Vendor_09c6_Product_0511.kl` 中显式定义了 `key 125 META_LEFT`、`key 126 META_RIGHT`，**未显式定义 `key 127`**，因此按 AOSP 规则回退到 `Generic.kl` 的 `key 127 MENU`；
- 荣耀 `.kl` 系列（`Vendor_09c6_Product_0506.kl` 等）则显式写了 `key 127 MENU` 与 `key 139 MENU`。

注意区分：
- `KEYCODE_MENU`(82) ≠ `KEYCODE_CONTEXT_MENU`(117 / `0x75`)；
- HID `0x0c 0x0040 Menu` → `KEY_MENU`(139) → `KEYCODE_MENU`(82)，与键盘应用键不是同一个 HID 用途；
- AOSP 从 Android 1.6 起把 `0x07 0x0065` 同时列为 `KEYCODE_MENU`(3.0) 与 `KEYCODE_SEARCH`(1.6) 的历史映射，实际以当前 `.kl` 为准。

---

## 6. 完整链路 C：手写笔 / 鼠标右键

- `HONOR Magic-Pencil 3 Mouse`（`/dev/input/event10`）明确上报 `BTN_MOUSE` + `BTN_RIGHT` + `BTN_MIDDLE`，走与触控板相同的 `MotionEvent.BUTTON_SECONDARY` 路径；
- 触控笔侧键 `BTN_STYLUS`(330) 按 AOSP 规范同样映射到 `BUTTON_SECONDARY`，`BTN_STYLUS2`(331) 映射到 `BUTTON_TERTIARY`；
- 因此应用收到 `BUTTON_SECONDARY` 时，应结合 `event.source` 与 `event.getToolType(0)` 区分「触控板右键 / 鼠标右键 / 手写笔侧键」，避免误判。

> 与本项目已有结论的衔接：本机 12,936 行 `_key_monitor.log` 中**从未出现 `BTN_STYLUS=331`**，笔身唯一键码是 evdev 240（`KEY_UNKNOWN` → `STYLUS_DOUBLE_CLICK` → Android 755）；详见 `honor-keycodes-complete.md`。

---

## 7. 应用层如何实现右键

### 7.1 View 层（推荐，覆盖全部来源）

```kotlin
class RightClickAwareView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onContextClick(e: MotionEvent): Boolean {
                handleRightClick(e)
                return true
            }
        }
    ).apply { setContextClickListener { true } }

    // 1) 鼠标/触控板/手写笔右键主入口
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val secondary = (event.buttonState and MotionEvent.BUTTON_SECONDARY) != 0 ||
            event.actionButton == MotionEvent.BUTTON_SECONDARY
        if (secondary && (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS ||
                    event.actionMasked == MotionEvent.ACTION_DOWN)
        ) {
            handleRightClick(event)
            return true
        }
        // 使用 GestureDetector 时必须转发，否则 onContextClick 不会回调
        return gestureDetector.onGenericMotionEvent(event) || super.onGenericMotionEvent(event)
    }

    // 2) 语义化上下文点击（API 23+）
    override fun performContextClick(): Boolean {
        handleRightClick(null)
        return true
    }

    // 3) 键盘菜单键（KEY_COMPOSE 127 -> KEYCODE_MENU 82）
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            handleRightClick(null)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleRightClick(e: MotionEvent?) {
        val source = when (e?.source) {
            InputDevice.SOURCE_TOUCHPAD -> "touchpad"
            InputDevice.SOURCE_MOUSE -> "mouse"
            else -> "keyboard/accessibility"
        }
        val tool = e?.getToolType(0) ?: MotionEvent.TOOL_TYPE_UNKNOWN
        // 根据 source/tool 分别处理，避免把 BTN_STYLUS 当成鼠标右键
    }
}
```

**要点**：
- 不要只监听 `onTouchEvent` 的 `ACTION_POINTER_DOWN`：触控板双指/区域手势在 InputFlinger 层已被转换为鼠标/上下文事件，不会下发原始多指触摸序列；
- 必须同时转发 `GestureDetector.onGenericMotionEvent()`，否则 `OnContextClickListener` 收不到回调；
- `ACTION_BUTTON_PRESS` 与 `ACTION_DOWN` 都要处理，不同 ROM 可能只发其一；
- 若应用处于输入转换模式（如 `android.hardware.type.pc` 未声明），系统可能把左键转成虚拟点按，右键按上述方式仍可识别。

### 7.2 Jetpack Compose 层

```kotlin
Modifier.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press &&
                event.button == PointerButton.Secondary
            ) {
                onRightClick()
            }
        }
    }
}
```

### 7.3 无障碍层的能力边界

| 入口 | 能否捕获触控板右键 | 说明 |
|---|---|---|
| `AccessibilityService.onKeyEvent()` | ❌ | 只收 `KeyEvent`，右键是 `MotionEvent` |
| `AccessibilityNodeInfo.performAction(ACTION_CONTEXT_CLICK)` | ⚠️ 只能主动触发 | 需要目标节点 `contextClickable=true`，不是全局监听 |
| `getevent -l` + Shizuku | ✅ | 可捕获 `BTN_RIGHT`(0x111)，与 `EvdevStream` 同架构 |
| `EVIOCGRAB` / `uinput` | ✅ | 需要 root/Shizuku 与设备节点权限，注意与 `honor_keymapd` 的 grab 互斥 |

**对本项目的直接结论**：若后续要把「磁吸键盘右键」纳入键值映射，不能复用现有 `KeyMappingService.onKeyEvent()` 路径，必须新增底层 evdev 通道（捕获 `BTN_RIGHT` 后由 `ShizukuProcessRunner` 注入目标动作），且要遵守 `AGENTS.md` 不变量 17/20/23。

---

## 8. 真机验证与排障命令

### 8.1 确认右键上报的底层码

```bash
adb shell getevent -l
# 然后按触控板右下角、双指轻按、以及键盘菜单键，观察输出：
#   /dev/input/event14: EV_KEY  BTN_RIGHT           DOWN / UP   ← 触控板右键
#   /dev/input/event12: EV_KEY  KEY_COMPOSE         DOWN / UP   ← 键盘菜单键
#   /dev/input/event10: EV_KEY  BTN_RIGHT           DOWN / UP   ← 鼠标右键
```

若右下角按压**没有任何 `BTN_RIGHT` 输出**，说明当前配件版本未启用右下角右键，按官方要求升级：
`设置 > 系统和更新 > 软件更新 > 配件版本`。

### 8.2 查看触控板手势参数与按键映射

```bash
adb shell dumpsys input | grep -A80 "Touchpad Input Mapper"
adb shell dumpsys input | grep -E "HONOR Smart Touch|KeyLayoutFile|ConfigurationFile"
adb shell getevent -il | grep -i -B2 -A8 "HONOR Smart Touch"
```

### 8.3 开启 gestures 库详细日志（AOSP）

```bash
adb shell setprop log.tag.TouchpadInputMapperGestures DEBUG
# 需重启 shell 生效；日志会输出 TouchpadInputMapper::consumeGesture 的 Gesture 详情
```

### 8.4 应用层快速对照

- 开启 `开发者选项 > 指针位置（Pointer location）`，观察右下角按压是否出现右键标记；
- 在普通 `EditText` 上长按/右键，观察是否弹出系统上下文菜单（选区/粘贴），以区分「系统已消费」与「应用未处理」。

---

## 9. 确定性标注

| 结论 | 确定性 | 依据 |
|---|---|---|
| 触控板节点声明 `BTN_MOUSE` / `BTN_RIGHT`，尺寸 3684×2176，10 触点 | **本机实测** | `getevent -il` / `dumpsys input` |
| 触控板使用 `TouchpadInputMapper` + gestures 库，含 `Button Right Click Zone` 参数 | **本机实测** | `dumpsys input` Gesture properties |
| 右下区域单指按压 = 右键，其余区域 = 左键，双指轻按 = 更多功能 | **官方确认** | 荣耀支持文档 zh-cn15886874 / zh-cn15898466 |
| 右键是配件固件版本迭代加入，需升级配件版本 | **官方确认** | 荣耀支持文档 + 荣耀俱乐部升级说明 |
| `BTN_RIGHT`(273) → `MotionEvent.BUTTON_SECONDARY` | **AOSP 官方规范** | source.android.com 触摸设备文档 |
| `KEY_COMPOSE`(127) → `KEYCODE_MENU`(82) | **AOSP 官方规范** | source.android.com 键盘设备 HID 映射表 |
| `ACTION_CONTEXT_CLICK` / `OnContextClickListener` 为 API 23+ 右键语义入口 | **AOSP 官方 API** | Android Developers 文档 |
| 本机右下角按压最终是否原生上报 `BTN_RIGHT`，还是由荣耀私有层合成 | **未证实，待真机 `getevent -l` 确认** | 本次转储 `Button Right Click Zone Enable=false` |
| 荣耀是否有物理菜单键及其 HID 用途 | **未证实** | 本机仅确认能力位含 `KEY_COMPOSE`，未做物理按键实测 |

---

## 10. 参考来源

1. 荣耀支持文档《使用触控手势，实现多样操作》：https://www.honor.com/cn/support/content/zh-cn15886874/
2. 荣耀支持文档（MagicPad 3 Pro 适配）：https://www.honor.com/cn/support/content/zh-cn15898466
3. HONOR MagicPad 4 Smart Touch Keyboard 产品页：https://www.honor.com/my/accessories/honor-magicpad-4-smart-touch-keyboard
4. 荣耀俱乐部《MagicPad3 智能触控键盘升级触摸板右下角模拟右键》：https://club.honor.com/thread-30047114-1-1.html
5. AOSP《触摸设备》按钮映射表：https://source.android.com/docs/core/interaction/input/touch-devices?hl=zh-cn
6. AOSP《键盘设备》HID→Linux→Android 映射表：https://source.android.com/docs/core/interaction/input/keyboard-devices?hl=zh-cn
7. AOSP `TouchpadInputMapper.cpp` 与 `external/libchrome-gestures`：https://android.googlesource.com/platform/frameworks/native/+/c5025370d8058b0503525c8b0dab74be2ca13e55%21/
8. Android Developers《GestureDetector.OnContextClickListener》：https://developer.android.com/reference/android/view/GestureDetector.OnContextClickListener.html
9. Android Developers《鼠标输入》：https://developer.android.com/games/playgames/input-mouse?hl=zh-cn
10. 本机证据：`_dumpsys_input.txt`、`_getevent_il.txt`、`_key_monitor.log`、`_kl/Vendor_09c6_Product_0511.kl`
