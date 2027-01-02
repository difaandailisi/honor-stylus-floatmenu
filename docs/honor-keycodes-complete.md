# 荣耀（MagicOS）键值全表与捕获 / 监听 / 映射 / 软键盘完整说明

> 数据来源：HONOR 真机（CGA-W00 / MagicOS）实测，非推测。
> - `/system/framework/framework.jar` dexdump：`android.view.KeyEvent` 共 **422** 个常量；
> - `/system/usr/keylayout/Vendor_09c6_Product_*.kl`：**18** 个键布局、**302** 条 `key <evdev> <KeyName>` 映射；
> - `getevent -t` 原始流：**12,936** 行实测按键日志（`_key_monitor.log`）；
> - 荣耀官方 Pen Kit 文档（手写笔双击广播）；
> - Android AOSP 输入管线与 KeyEvent 公开文档。

---

## 0. 先分清三个「键值空间」——这是所有映射问题的根

同一个物理按键在不同层有**三个完全不同的编号**，绝不能拿裸整数直接比较：

| 层 | 名称 | 来源 | 例子（`?` / 荣耀搜索键） |
|---|---|---|---|
| ① Linux 内核 | **evdev code**（`EV_KEY` 的 code 列，等于 `KeyEvent.getScanCode()`） | `linux/input.h` + HID 驱动 | `608`（十六进制 `0260`） |
| ② HID 协议 | **HID Usage**（`EV_MSC MSC_SCAN` 的 value 列） | 键盘 HID 报告描述符 | `000c02c7` |
| ③ Android 框架 | **KeyEvent.keyCode** | 设备 `/system/framework/framework.jar` + `.kl` 映射 | `760`（`KEYCODE_HONOR_SEARCH`） |

转换链路：`HID Usage → Linux evdev →（.kl 键布局）→ Android KeyEvent`；
Android 应用层（`View.onKeyDown`、`AccessibilityService.onKeyEvent`、`adb shell input keyevent`）**只认第 ③ 层**；
`getevent` / `honor_keymapd` 只看第 ①② 层。项目里用 `KeyCodeResolver` 的 `KeySpace` 枚举在类型层隔离，禁止混用。

**AOSP 官方与荣耀 OEM 的精确分界线**：

- **`0–288`**：AOSP 官方 `android.view.KeyEvent` 标准常量（如 `KEYCODE_A=29`、`KEYCODE_SEARCH=84`、`KEYCODE_VOICE_ASSIST=231`、`KEYCODE_PROFILE_SWITCH=288`）。
- **`289–765`**：厂商自定义扩展区。荣耀在 `framework.jar` 里定义了 **133 个 OEM 常量**，其中 745–765 是磁吸键盘/手写笔功能键，**AOSP 官方全部不存在**。

---

## 1. 荣耀特殊键完整详表（核心）

> 「实测 HID / Linux 键名」列来自 `_key_monitor.log` 中 `EV_MSC MSC_SCAN → EV_KEY → EV_SYN` 的完整原始事件；
> 「无障碍」列来自 `AccessibilityService.onKeyEvent` 真机统计（745 收到 100 次，760 收到 0 次）。

| Android 码 | 荣耀 framework 常量 | 谷歌官方 / AOSP 对应 | evdev | HID Usage | 实测 Linux 键名 | 荣耀实际功能 | 捕获方式 | 映射替换方式 |
|---:|---|---|---:|---|---|---|---|---|
| **117** | `KEYCODE_META_LEFT` | ✅ AOSP 官方标准 KEYCODE_META_LEFT | 125 | 000700e3 | `KEY_LEFTMETA` | 键盘左 Win / Command 键（evdev 125，HID 000700e3） | 无障碍可见（event12 主键盘） | ✅ 标准无障碍映射可处理 |
| **308** | `KEYCODE_STYLUS_BUTTON_PRIMARY` | ✅ AOSP 官方标准 KEYCODE_STYLUS_BUTTON_PRIMARY | 331 | — | `—` | 手写笔主按键（蓝牙笔身按键，evdev 331 / BTN_STYLUS） | 系统标准键，可达无障碍（视 ROM 而定） | ✅ 标准无障碍映射可处理 |
| **309** | `KEYCODE_STYLUS_BUTTON_SECONDARY` | ✅ AOSP 官方标准 KEYCODE_STYLUS_BUTTON_SECONDARY | 332 | — | `—` | 手写笔副按键（evdev 332 / BTN_STYLUS2） | 系统标准键，可达无障碍（视 ROM 而定） | ✅ 标准无障碍映射可处理 |
| **310** | `KEYCODE_STYLUS_BUTTON_TERTIARY` | ✅ AOSP 官方标准 KEYCODE_STYLUS_BUTTON_TERTIARY | 329 | — | `—` | 手写笔第三按键（evdev 329） | 系统标准键 | ✅ 标准无障碍映射可处理 |
| **311** | `KEYCODE_STYLUS_BUTTON_TAIL` | ✅ AOSP 官方标准 KEYCODE_STYLUS_BUTTON_TAIL | — | — | `—` | 手写笔尾端按键 | 系统标准键；本机 .kl 未映射 | ✅ 标准无障碍映射可处理 |
| **623** | `KEYCODE_TOUCHPAD_BRIGHTNESS_UP` | AOSP 无；接近 KEYCODE_BRIGHTNESS_UP=221 | 232 | — | `—` | 触控板亮度 +（evdev 232） | evdev 232 / 0511.kl | ⚠️ 仅 evdev 层 |
| **624** | `KEYCODE_TOUCHPAD_BRIGHTNESS_DOWN` | AOSP 无；接近 KEYCODE_BRIGHTNESS_DOWN=220 | 231 | — | `—` | 触控板亮度 -（evdev 231） | evdev 231 / 0511.kl | ⚠️ 仅 evdev 层 |
| **625** | `KEYCODE_TOUCHPAD_VOLUME_UP` | AOSP 无；接近 KEYCODE_VOLUME_UP=24 | 234 | — | `—` | 触控板音量 +（evdev 234） | evdev 234 / 0511.kl | ⚠️ 仅 evdev 层 |
| **626** | `KEYCODE_TOUCHPAD_VOLUME_DOWN` | AOSP 无；接近 KEYCODE_VOLUME_DOWN=25 | 233 | — | `—` | 触控板音量 -（evdev 233） | evdev 233 / 0511.kl | ⚠️ 仅 evdev 层 |
| **704** | `KEYCODE_STYLUS_WAKEUP` | AOSP 无对应 | 197 | — | `—` | 手写笔唤醒（STYLUS_WAKEUP，evdev 197） | 0506 等 .kl 映射 evdev 197 | ⚠️ 仅 evdev 层 |
| **705** | `KEYCODE_STYLUS_POWERON` | AOSP 无对应 | 198 | — | `—` | 手写笔上电（STYLUS_POWERON，evdev 198） | 0506 等 .kl 映射 evdev 198 | ⚠️ 仅 evdev 层 |
| **707** | `KEYCODE_SCREEN_FLIP` | AOSP 无对应 | 250 | — | `—` | 屏幕翻转（SCREEN_FLIP，evdev 250） | 0506 等 .kl 映射 evdev 250 | ⚠️ 仅 evdev 层 |
| **716** | `KEYCODE_SINGLE_TOUCH` | AOSP 无对应 | 251 | — | `—` | 单次触控（SINGLE_TOUCH，evdev 251） | 0506 等 .kl 映射 evdev 251 | ⚠️ 仅 evdev 层 |
| **745** | `KEYCODE_VOICE_INPUT` | AOSP 无 745；最接近 KEYCODE_VOICE_ASSIST=231（语音助手） | 230 | 000c0079 | `KEY_KBDILLUMUP` | 磁吸键盘「语音输入」键：唤起荣耀语音输入/语音转文字（实测 HID 000c0079，Linux 键名 KEY_KBDILLUMUP） | 无障碍 onKeyEvent 可见（实测 100 次）；evdev 230 亦可见 | ✅ 可通过无障碍拦截并替换为任意 AOSP 键或「弹出软键盘」动作 |
| **746** | `KEYCODE_INPUTMETHOD_ACTION` | AOSP 无对应（通用动作由 EditorInfo.imeOptions 处理） | — | — | `—` | 输入法动作键（IME Action，确认/切换输入法动作） | framework 定义；本机 .kl 未映射，键盘不报此码 | ⚠️ 本机无物理输入，仅可手工作为目标键码 |
| **753** | `KEYCODE_DEFAULT_INPUT_METHOD` | AOSP 无对应（系统由 InputMethodManager 管理） | — | — | `—` | 切换默认输入法 | framework 定义；本机 .kl 未映射 | ⚠️ 本机无物理输入 |
| **754** | `KEYCODE_GLOBA_BROWSER` | AOSP 无对应；接近 KEYCODE_WWW=208 | 229 | — | `—` | 全局浏览器快捷键（荣耀常量拼写为 GLOBA_BROWSER） | framework 定义；0506 等 .kl 映射 evdev 229 | ⚠️ 需 evdev 层替换 |
| **755** | `KEYCODE_STYLUS_DOUBLE_CLICK` | AOSP 无 755；对应手写笔按钮族 KEYCODE_STYLUS_BUTTON_PRIMARY/SECONDARY/TERTIARY/TAIL=308–311 | 240 | — | `—` | 手写笔双击键：MagicOS 7.0+ 双击笔身；系统默认切换画笔/橡皮擦或悬浮菜单；荣耀官方另有广播 com.hihonor.stylus.action.STYLUS_DOUBLE_CLICK | 无障碍收不到；evdev 240（0506 等 .kl）+ 荣耀官方广播；本项目 StylusKeyWatch 监听 evdev 240 | ✅ 仅 evdev 层可用；App 内「真笔键值开关悬浮菜单」用它切换悬浮菜单（需真笔门控） |
| **756** | `KEYCODE_SCREEN_RECORD` | AOSP 无对应（接近 KEYCODE_SYSRQ=120 截屏） | 576 | 000c0181 | `KEY_BUTTONCONFIG` | 录屏键（HID 000c0181，Linux 键名 KEY_BUTTONCONFIG） | 无障碍收不到；evdev 576 / HID 000c0181，event11 Consumer Control | ⚠️ 只能 evdev 层捕获；需通过 honor_keymapd 的 uinput 注入目标 evdev 码替换 |
| **757** | `KEYCODE_TOUCHPAD` | AOSP 无对应 | 577 | 000c018f | `KEY_TASKMANAGER` | 禁用/开启触摸板（HID 000c018f，Linux 键名 KEY_TASKMANAGER） | 无障碍收不到；evdev 577 / HID 000c018f | ⚠️ 只能 evdev 层替换 |
| **758** | `KEYCODE_MIC_MUTE` | AOSP 无 758；最接近 KEYCODE_MUTE=91（媒体静音） | 176 | — | `—` | 麦克风静音开/关（HID 常为 000c00e9 / evdev 176 由 0511.kl 定义） | 无障碍收不到；evdev 176 / 0511.kl | ⚠️ 只能 evdev 层替换 |
| **759** | `KEYCODE_CAMERA_FRONT` | AOSP 无 759；最接近 KEYCODE_CAMERA=27 | 579 | 000c019f | `KEY_CONTROLPANEL` | 前置摄像头/自拍键（HID 000c019f，Linux 键名 KEY_CONTROLPANEL） | 无障碍收不到；evdev 579 / HID 000c019f | ⚠️ 只能 evdev 层替换 |
| **760** | `KEYCODE_HONOR_SEARCH` | AOSP 无 760；最接近 KEYCODE_SEARCH=84 | 608 | 000c02c7 | `KEY_KBDINPUTASSIST_P` | 「?」键 / 荣耀搜索（HID 000c02c7，Linux 键名 KEY_KBDINPUTASSIST_P） | 无障碍 onKeyEvent 累计 0 次（被 MagicOS InputDispatcher 消费）；仅 evdev 608 / HID 000c02c7 可见 | ❌ 无障碍映射与「弹出软键盘」动作均无法触发；只能 evdev 层替换或映射为系统搜索 |
| **761** | `KEYCODE_NOTEPAD` | AOSP 无对应 | 609 | 000c02c8 | `KEY_KBDINPUTASSIST_N` | 打开笔记（HID 000c02c8，Linux 键名 KEY_KBDINPUTASSIST_N） | 无障碍收不到；evdev 609 / HID 000c02c8 | ⚠️ 只能 evdev 层替换 |
| **762** | `KEYCODE_APP1` | AOSP 无对应；接近 KEYCODE_ALL_APPS=284 / KEYCODE_APP_SWITCH=187 | 610 | 000c02c9 | `KEY_KBDINPUTASSIST_P` | 打开自定义应用 1（HID 000c02c9，Linux 键名 KEY_KBDINPUTASSIST_P） | 无障碍收不到；evdev 610 / HID 000c02c9 | ⚠️ 只能 evdev 层替换 |
| **763** | `KEYCODE_APP2` | AOSP 无对应 | 611 | 000c02ca | `KEY_KBDINPUTASSIST_N` | 打开自定义应用 2（HID 000c02ca，Linux 键名 KEY_KBDINPUTASSIST_N） | 无障碍收不到；evdev 611 / HID 000c02ca | ⚠️ 只能 evdev 层替换 |
| **764** | `KEYCODE_TOUCHPAD_REMIND` | AOSP 无对应 | — | — | `—` | 触摸板状态提示/提醒（TOUCHPAD_REMIND） | framework 定义；本机 .kl 未映射 | ⚠️ 本机无物理输入 |
| **765** | `KEYCODE_SCREEN_OFF` | AOSP 无 765；最接近 KEYCODE_SLEEP=223 / KEYCODE_POWER=26 | 422 | — | `—` | 熄屏/锁屏（evdev 422，SCREEN_OFF） | 无障碍收不到；evdev 422 / 0511.kl 等 | ⚠️ 只能 evdev 层替换（且系统可能优先执行熄屏） |

### 1.1 特殊键的关键结论

1. **735–765 这批 OEM 键，AOSP 官方一个都没有**。`KEYCODE_VOICE_INPUT=745`、`KEYCODE_HONOR_SEARCH=760`、`KEYCODE_STYLUS_DOUBLE_CLICK=755` 等全是荣耀在自家 `framework.jar` 定义的。因此谷歌标准 API、无障碍 `KeyEvent` 常量类里都查不到它们。
2. **无障碍层只能看到 745，看不到 756–765**。实测 `onKeyEvent` 统计：745 共 100 次、760 共 0 次；因为 MagicOS 在 `InputDispatcher` 阶段把 OEM 功能键消费掉了，不会分发给窗口/无障碍。
3. **所以「用 760 映射弹出软键盘」从原理上就走不通**：`AccessibilityService.onKeyEvent` 收不到 760，任何挂在无障碍上的动作（包括软键盘）都不会被触发。能触发软键盘动作的是 745 这类可达无障碍的键。
4. **755（手写笔双击）有荣耀官方接口**：`com.hihonor.stylus.action.STYLUS_DOUBLE_CLICK` 广播（MagicOS 7.0+，需在 Activity 有焦点时注册）；同时底层 evdev 码为 240。本项目选择 evdev 240 + `RealPenResolver` 真笔门控。

---

## 2. 荣耀全部 OEM Android 键值附录（289–765，共 133 个）

> 完整列出真机 `framework.jar` 中 289 以上的全部常量；`evdev` 列来自 18 个 `Vendor_09c6_Product_*.kl`（`—` 表示该键仅在 framework 定义，本机键布局未绑定物理输入）。

| Android 码 | 荣耀 framework 常量 | 对应 evdev（.kl 实测） | 归属 / 说明 |
|---:|---|---|---|
| — | *华为/荣耀通用扩展：视频/推荐/演示应用快捷启动、键盘背光、手写笔按钮、宏按键、功能键 F13–F24、截图/锁屏/全屏等* | — | — |
| 289 | `KEYCODE_VIDEO_APP_1` | — | AOSP 无此码（荣耀 OEM） |
| 290 | `KEYCODE_VIDEO_APP_2` | — | AOSP 无此码（荣耀 OEM） |
| 291 | `KEYCODE_VIDEO_APP_3` | — | AOSP 无此码（荣耀 OEM） |
| 292 | `KEYCODE_VIDEO_APP_4` | — | AOSP 无此码（荣耀 OEM） |
| 293 | `KEYCODE_VIDEO_APP_5` | — | AOSP 无此码（荣耀 OEM） |
| 294 | `KEYCODE_VIDEO_APP_6` | — | AOSP 无此码（荣耀 OEM） |
| 295 | `KEYCODE_VIDEO_APP_7` | — | AOSP 无此码（荣耀 OEM） |
| 296 | `KEYCODE_VIDEO_APP_8` | — | AOSP 无此码（荣耀 OEM） |
| 297 | `KEYCODE_FEATURED_APP_1` | — | AOSP 无此码（荣耀 OEM） |
| 298 | `KEYCODE_FEATURED_APP_2` | — | AOSP 无此码（荣耀 OEM） |
| 299 | `KEYCODE_FEATURED_APP_3` | — | AOSP 无此码（荣耀 OEM） |
| 300 | `KEYCODE_FEATURED_APP_4` | — | AOSP 无此码（荣耀 OEM） |
| 301 | `KEYCODE_DEMO_APP_1` | — | AOSP 无此码（荣耀 OEM） |
| 302 | `KEYCODE_DEMO_APP_2` | — | AOSP 无此码（荣耀 OEM） |
| 303 | `KEYCODE_DEMO_APP_3` | — | AOSP 无此码（荣耀 OEM） |
| 304 | `KEYCODE_DEMO_APP_4` | — | AOSP 无此码（荣耀 OEM） |
| 305 | `KEYCODE_KEYBOARD_BACKLIGHT_DOWN` | — | AOSP 无此码（荣耀 OEM） |
| 306 | `KEYCODE_KEYBOARD_BACKLIGHT_UP` | — | AOSP 无此码（荣耀 OEM） |
| 307 | `KEYCODE_KEYBOARD_BACKLIGHT_TOGGLE` | 228 | AOSP 无此码（荣耀 OEM） |
| 308 | `KEYCODE_STYLUS_BUTTON_PRIMARY` | 331 | ✅ AOSP 官方标准 |
| 309 | `KEYCODE_STYLUS_BUTTON_SECONDARY` | 332 | ✅ AOSP 官方标准 |
| 310 | `KEYCODE_STYLUS_BUTTON_TERTIARY` | 329 | ✅ AOSP 官方标准 |
| 311 | `KEYCODE_STYLUS_BUTTON_TAIL` | — | ✅ AOSP 官方标准 |
| 312 | `KEYCODE_RECENT_APPS` | 120 | AOSP 无此码（荣耀 OEM） |
| 313 | `KEYCODE_MACRO_1` | 656 | AOSP 无此码（荣耀 OEM） |
| 314 | `KEYCODE_MACRO_2` | 657 | AOSP 无此码（荣耀 OEM） |
| 315 | `KEYCODE_MACRO_3` | 658 | AOSP 无此码（荣耀 OEM） |
| 316 | `KEYCODE_MACRO_4` | 659 | AOSP 无此码（荣耀 OEM） |
| 317 | `KEYCODE_EMOJI_PICKER` | — | AOSP 无此码（荣耀 OEM） |
| 318 | `KEYCODE_SCREENSHOT` | — | AOSP 无此码（荣耀 OEM） |
| 319 | `KEYCODE_DICTATE` | — | AOSP 无此码（荣耀 OEM） |
| 320 | `KEYCODE_NEW` | — | AOSP 无此码（荣耀 OEM） |
| 321 | `KEYCODE_CLOSE` | — | AOSP 无此码（荣耀 OEM） |
| 322 | `KEYCODE_DO_NOT_DISTURB` | — | AOSP 无此码（荣耀 OEM） |
| 323 | `KEYCODE_PRINT` | — | AOSP 无此码（荣耀 OEM） |
| 324 | `KEYCODE_LOCK` | — | AOSP 无此码（荣耀 OEM） |
| 325 | `KEYCODE_FULLSCREEN` | — | AOSP 无此码（荣耀 OEM） |
| 326 | `KEYCODE_F13` | — | AOSP 无此码（荣耀 OEM） |
| 327 | `KEYCODE_F14` | — | AOSP 无此码（荣耀 OEM） |
| 328 | `KEYCODE_F15` | — | AOSP 无此码（荣耀 OEM） |
| 329 | `KEYCODE_F16` | — | AOSP 无此码（荣耀 OEM） |
| 330 | `KEYCODE_F17` | — | AOSP 无此码（荣耀 OEM） |
| 331 | `KEYCODE_F18` | — | AOSP 无此码（荣耀 OEM） |
| 332 | `KEYCODE_F19` | — | AOSP 无此码（荣耀 OEM） |
| 333 | `KEYCODE_F20` | 190 | AOSP 无此码（荣耀 OEM） |
| 334 | `KEYCODE_F21` | — | AOSP 无此码（荣耀 OEM） |
| 335 | `KEYCODE_F22` | — | AOSP 无此码（荣耀 OEM） |
| 336 | `KEYCODE_F23` | — | AOSP 无此码（荣耀 OEM） |
| 337 | `KEYCODE_F24` | — | AOSP 无此码（荣耀 OEM） |
| 338 | `KEYCODE_ACCESSIBILITY` | — | AOSP 无此码（荣耀 OEM） |
| 339 | `KEYCODE_CONTEXTUAL_SEARCH` | — | AOSP 无此码（荣耀 OEM） |
| 340 | `KEYCODE_CONTEXTUAL_INSERT` | — | AOSP 无此码（荣耀 OEM） |
| — | *语音触发键 SOUNDTRIGGER_1–5* | — | — |
| 401 | `KEYCODE_SOUNDTRIGGER_1` | 184 | AOSP 无此码（荣耀 OEM） |
| 402 | `KEYCODE_SOUNDTRIGGER_2` | 185 | AOSP 无此码（荣耀 OEM） |
| 403 | `KEYCODE_SOUNDTRIGGER_3` | 186 | AOSP 无此码（荣耀 OEM） |
| 404 | `KEYCODE_SOUNDTRIGGER_4` | 187 | AOSP 无此码（荣耀 OEM） |
| 405 | `KEYCODE_SOUNDTRIGGER_5` | 188 | AOSP 无此码（荣耀 OEM） |
| — | *指纹区域手势键* | — | — |
| 502 | `KEYCODE_FINGERPRINT_LONGPRESS` | — | AOSP 无此码（荣耀 OEM） |
| 511 | `KEYCODE_FINGERPRINT_UP` | — | AOSP 无此码（荣耀 OEM） |
| 512 | `KEYCODE_FINGERPRINT_DOWN` | — | AOSP 无此码（荣耀 OEM） |
| 513 | `KEYCODE_FINGERPRINT_LEFT` | — | AOSP 无此码（荣耀 OEM） |
| 514 | `KEYCODE_FINGERPRINT_RIGHT` | — | AOSP 无此码（荣耀 OEM） |
| — | *AOD / 压感按键 / 触控板亮度音量 / AI 键* | — | — |
| 612 | `KEYCODE_AFT` | — | AOSP 无此码（荣耀 OEM） |
| 613 | `KEYCODE_FULLAOD_SLIDE` | — | AOSP 无此码（荣耀 OEM） |
| 614 | `KEYCODE_AI_BUTTON_PRESS` | — | AOSP 无此码（荣耀 OEM） |
| 615 | `KEYCODE_FORCE_BUTTON_TOUCH` | — | AOSP 无此码（荣耀 OEM） |
| 616 | `KEYCODE_FORCE_BUTTON_LIGHT_PRESS` | — | AOSP 无此码（荣耀 OEM） |
| 617 | `KEYCODE_FORCE_BUTTON_HEAVY_PRESS` | — | AOSP 无此码（荣耀 OEM） |
| 618 | `KEYCODE_FORCE_BUTTON_SLIDE_DOWN` | — | AOSP 无此码（荣耀 OEM） |
| 619 | `KEYCODE_FORCE_BUTTON_SLIDE_UP` | — | AOSP 无此码（荣耀 OEM） |
| 620 | `KEYCODE_FINGERPRINT_TOUCH` | — | AOSP 无此码（荣耀 OEM） |
| 621 | `KEYCODE_FINGERPRINT_SLIDE_DOWN` | — | AOSP 无此码（荣耀 OEM） |
| 622 | `KEYCODE_FINGERPRINT_SLIDE_UP` | — | AOSP 无此码（荣耀 OEM） |
| 623 | `KEYCODE_TOUCHPAD_BRIGHTNESS_UP` | 232 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 624 | `KEYCODE_TOUCHPAD_BRIGHTNESS_DOWN` | 231 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 625 | `KEYCODE_TOUCHPAD_VOLUME_UP` | 234 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 626 | `KEYCODE_TOUCHPAD_VOLUME_DOWN` | 233 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 627 | `KEYCODE_AI_KEY` | — | AOSP 无此码（荣耀 OEM） |
| — | *荣耀手写笔与磁吸键盘 OEM 功能键（详见 §1）* | — | — |
| 701 | `KEYCODE_ROTATE_CAMERA` | 704 | AOSP 无此码（荣耀 OEM） |
| 702 | `KEYCODE_GAMEKEY` | 195 | AOSP 无此码（荣耀 OEM） |
| 703 | `KEYCODE_F26` | 196 | AOSP 无此码（荣耀 OEM） |
| 704 | `KEYCODE_STYLUS_WAKEUP` | 197 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 705 | `KEYCODE_STYLUS_POWERON` | 198 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 706 | `KEYCODE_VIDEO_NEXT` | 241 | AOSP 无此码（荣耀 OEM） |
| 707 | `KEYCODE_SCREEN_FLIP` | 250 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 710 | `KEYCODE_SWING_SWIPE_LEFT` | — | AOSP 无此码（荣耀 OEM） |
| 711 | `KEYCODE_SWING_SWIPE_RIGHT` | — | AOSP 无此码（荣耀 OEM） |
| 712 | `KEYCODE_SWING_SWIPE_UP` | — | AOSP 无此码（荣耀 OEM） |
| 713 | `KEYCODE_SWING_SWIPE_DOWN` | — | AOSP 无此码（荣耀 OEM） |
| 714 | `KEYCODE_SWING_SWIPE_PUSH` | — | AOSP 无此码（荣耀 OEM） |
| 715 | `KEYCODE_GAMESPACE` | 199 | AOSP 无此码（荣耀 OEM） |
| 716 | `KEYCODE_SINGLE_TOUCH` | 251 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 717 | `KEYCODE_CAMERA_AWAKE` | 380 | AOSP 无此码（荣耀 OEM） |
| 720 | `KEYCODE_VOLUME_TRIGGER` | 252 | AOSP 无此码（荣耀 OEM） |
| 721 | `KEYCODE_SWING_MOTION_START_UP` | — | AOSP 无此码（荣耀 OEM） |
| 722 | `KEYCODE_SWING_MOTION_START_DOWN` | — | AOSP 无此码（荣耀 OEM） |
| 723 | `KEYCODE_BLE_POWER` | 381 | AOSP 无此码（荣耀 OEM） |
| 724 | `KEYCODE_BLE_DOUBLE_CLICK` | 384 | AOSP 无此码（荣耀 OEM） |
| 725 | `KEYCODE_BLE_TRIPLE_CLICK` | 386 | AOSP 无此码（荣耀 OEM） |
| 728 | `KEYCODE_FORWARD_ACTION` | — | AOSP 无此码（荣耀 OEM） |
| 729 | `KEYCODE_GESTURE_STOP` | — | AOSP 无此码（荣耀 OEM） |
| 730 | `KEYCODE_VOLUME_CHANGE` | — | AOSP 无此码（荣耀 OEM） |
| 731 | `KEYCODE_GESTURE_PAUSE` | — | AOSP 无此码（荣耀 OEM） |
| 732 | `KEYCODE_PEOPLE_COUNT` | — | AOSP 无此码（荣耀 OEM） |
| 734 | `KEYCODE_GESTURE_STATUS` | — | AOSP 无此码（荣耀 OEM） |
| 735 | `KEYCODE_AOD_FINGER_DOWN` | 705 | AOSP 无此码（荣耀 OEM） |
| 736 | `KEYCODE_AOD_FINGER_UP` | 706 | AOSP 无此码（荣耀 OEM） |
| 737 | `KEYCODE_TV_CUSTOM_1` | — | AOSP 无此码（荣耀 OEM） |
| 738 | `KEYCODE_TV_CUSTOM_2` | — | AOSP 无此码（荣耀 OEM） |
| 739 | `KEYCODE_TV_CUSTOM_3` | — | AOSP 无此码（荣耀 OEM） |
| 740 | `KEYCODE_TV_CUSTOM_4` | — | AOSP 无此码（荣耀 OEM） |
| 741 | `KEYCODE_CARROCKER_UP` | — | AOSP 无此码（荣耀 OEM） |
| 742 | `KEYCODE_CARROCKER_DOWN` | — | AOSP 无此码（荣耀 OEM） |
| 743 | `KEYCODE_CARROCKER_LEFT` | — | AOSP 无此码（荣耀 OEM） |
| 744 | `KEYCODE_CARROCKER_RIGHT` | — | AOSP 无此码（荣耀 OEM） |
| 745 | `KEYCODE_VOICE_INPUT` | 230 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 746 | `KEYCODE_INPUTMETHOD_ACTION` | — | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 750 | `KEYCODE_TOUCHBOARD_GESTURE_1` | — | AOSP 无此码（荣耀 OEM） |
| 751 | `KEYCODE_TOUCHBOARD_GESTURE_DOCKBAR_LEFT` | — | AOSP 无此码（荣耀 OEM） |
| 752 | `KEYCODE_TOUCHBOARD_GESTURE_DOCKBAR_RIGHT` | — | AOSP 无此码（荣耀 OEM） |
| 753 | `KEYCODE_DEFAULT_INPUT_METHOD` | — | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 754 | `KEYCODE_GLOBA_BROWSER` | 229 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 755 | `KEYCODE_STYLUS_DOUBLE_CLICK` | 240 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 756 | `KEYCODE_SCREEN_RECORD` | 576 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 757 | `KEYCODE_TOUCHPAD` | 577 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 758 | `KEYCODE_MIC_MUTE` | 176 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 759 | `KEYCODE_CAMERA_FRONT` | 579 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 760 | `KEYCODE_HONOR_SEARCH` | 608 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 761 | `KEYCODE_NOTEPAD` | 609 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 762 | `KEYCODE_APP1` | 610 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 763 | `KEYCODE_APP2` | 611 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 764 | `KEYCODE_TOUCHPAD_REMIND` | — | ★ 磁吸键盘/手写笔特殊键，详见 §1 |
| 765 | `KEYCODE_SCREEN_OFF` | 422 | ★ 磁吸键盘/手写笔特殊键，详见 §1 |

---

## 3. AOSP 官方标准键（0–288）在荣耀键盘上的实测映射

这 289 个键与谷歌官方 `android.view.KeyEvent` 完全一致，可通过无障碍正常捕获与替换。下表列出磁吸键盘 `Vendor_09c6_Product_0511.kl` 中实际绑定的标准键；HID 与 Linux 键名列仅填 `_key_monitor.log` 中**真实抓到**的样本，未抓到者记 `—`。其余标准键可在 App 内「完整 KeyEvent 常量表」中搜索查看。

| evdev | `.kl` 键名 | Android 码 | 谷歌官方常量 | 实测 HID Usage | 实测 Linux 键名 |
|---:|---|---:|---|---|---|
| 1 | `ESCAPE` | 111 | `KEYCODE_ESCAPE` | — | — |
| 2 | `1` | 8 | `KEYCODE_1` | 0007001e | `KEY_1` |
| 3 | `2` | 9 | `KEYCODE_2` | 0007001f | `KEY_2` |
| 4 | `3` | 10 | `KEYCODE_3` | 00070020 | `KEY_3` |
| 5 | `4` | 11 | `KEYCODE_4` | 00070021 | `KEY_4` |
| 6 | `5` | 12 | `KEYCODE_5` | 00070022 | `KEY_5` |
| 7 | `6` | 13 | `KEYCODE_6` | 00070023 | `KEY_6` |
| 8 | `7` | 14 | `KEYCODE_7` | 00070024 | `KEY_7` |
| 9 | `8` | 15 | `KEYCODE_8` | 00070025 | `KEY_8` |
| 10 | `9` | 16 | `KEYCODE_9` | 00070026 | `KEY_9` |
| 11 | `0` | 7 | `KEYCODE_0` | 00070027 | `KEY_0` |
| 12 | `MINUS` | 69 | `KEYCODE_MINUS` | 0007002d | `KEY_MINUS` |
| 13 | `EQUALS` | 70 | `KEYCODE_EQUALS` | — | — |
| 14 | `DEL` | 67 | `KEYCODE_DEL` | 0007002a | `KEY_BACKSPACE` |
| 15 | `TAB` | 61 | `KEYCODE_TAB` | — | — |
| 16 | `Q` | 45 | `KEYCODE_Q` | 00070014 | `KEY_Q` |
| 17 | `W` | 51 | `KEYCODE_W` | 0007001a | `KEY_W` |
| 18 | `E` | 33 | `KEYCODE_E` | 00070008 | `KEY_E` |
| 19 | `R` | 46 | `KEYCODE_R` | 00070015 | `KEY_R` |
| 20 | `T` | 48 | `KEYCODE_T` | 00070017 | `KEY_T` |
| 21 | `Y` | 53 | `KEYCODE_Y` | 0007001c | `KEY_Y` |
| 22 | `U` | 49 | `KEYCODE_U` | 00070018 | `KEY_U` |
| 23 | `I` | 37 | `KEYCODE_I` | 0007000c | `KEY_I` |
| 24 | `O` | 43 | `KEYCODE_O` | 00070012 | `KEY_O` |
| 25 | `P` | 44 | `KEYCODE_P` | 00070013 | `KEY_P` |
| 26 | `LEFT_BRACKET` | 71 | `KEYCODE_LEFT_BRACKET` | — | — |
| 27 | `RIGHT_BRACKET` | 72 | `KEYCODE_RIGHT_BRACKET` | — | — |
| 28 | `ENTER` | 66 | `KEYCODE_ENTER` | 00070028 | `KEY_ENTER` |
| 29 | `CTRL_LEFT` | 113 | `KEYCODE_CTRL_LEFT` | 000700e0 | `KEY_LEFTCTRL` |
| 30 | `A` | 29 | `KEYCODE_A` | 00070004 | `KEY_A` |
| 31 | `S` | 47 | `KEYCODE_S` | 00070016 | `KEY_S` |
| 32 | `D` | 32 | `KEYCODE_D` | 00070007 | `KEY_D` |
| 33 | `F` | 34 | `KEYCODE_F` | 00070009 | `KEY_F` |
| 34 | `G` | 35 | `KEYCODE_G` | 0007000a | `KEY_G` |
| 35 | `H` | 36 | `KEYCODE_H` | 0007000b | `KEY_H` |
| 36 | `J` | 38 | `KEYCODE_J` | 0007000d | `KEY_J` |
| 37 | `K` | 39 | `KEYCODE_K` | 0007000e | `KEY_K` |
| 38 | `L` | 40 | `KEYCODE_L` | 0007000f | `KEY_L` |
| 39 | `SEMICOLON` | 74 | `KEYCODE_SEMICOLON` | — | — |
| 40 | `APOSTROPHE` | 75 | `KEYCODE_APOSTROPHE` | — | — |
| 41 | `GRAVE` | 68 | `KEYCODE_GRAVE` | — | — |
| 42 | `SHIFT_LEFT` | 59 | `KEYCODE_SHIFT_LEFT` | 000700e1 | `KEY_LEFTSHIFT` |
| 43 | `BACKSLASH` | 73 | `KEYCODE_BACKSLASH` | 00070031 | `KEY_BACKSLASH` |
| 44 | `Z` | 54 | `KEYCODE_Z` | 0007001d | `KEY_Z` |
| 45 | `X` | 52 | `KEYCODE_X` | 0007001b | `KEY_X` |
| 46 | `C` | 31 | `KEYCODE_C` | 00070006 | `KEY_C` |
| 47 | `V` | 50 | `KEYCODE_V` | 00070019 | `KEY_V` |
| 48 | `B` | 30 | `KEYCODE_B` | 00070005 | `KEY_B` |
| 49 | `N` | 42 | `KEYCODE_N` | 00070011 | `KEY_N` |
| 50 | `M` | 41 | `KEYCODE_M` | 00070010 | `KEY_M` |
| 51 | `COMMA` | 55 | `KEYCODE_COMMA` | 00070036 | `KEY_COMMA` |
| 52 | `PERIOD` | 56 | `KEYCODE_PERIOD` | 00070037 | `KEY_DOT` |
| 53 | `SLASH` | 76 | `KEYCODE_SLASH` | 00070038 | `KEY_SLASH` |
| 54 | `SHIFT_RIGHT` | 60 | `KEYCODE_SHIFT_RIGHT` | 000700e5 | `KEY_RIGHTSHIFT` |
| 56 | `ALT_LEFT` | 57 | `KEYCODE_ALT_LEFT` | 000700e2 | `KEY_LEFTALT` |
| 57 | `SPACE` | 62 | `KEYCODE_SPACE` | 0007002c | `KEY_SPACE` |
| 58 | `CAPS_LOCK` | 115 | `KEYCODE_CAPS_LOCK` | 00070039 | `KEY_CAPSLOCK` |
| 59 | `F1` | 131 | `KEYCODE_F1` | — | — |
| 60 | `F2` | 132 | `KEYCODE_F2` | — | — |
| 61 | `F3` | 133 | `KEYCODE_F3` | — | — |
| 62 | `F4` | 134 | `KEYCODE_F4` | — | — |
| 63 | `F5` | 135 | `KEYCODE_F5` | — | — |
| 64 | `F6` | 136 | `KEYCODE_F6` | — | — |
| 65 | `F7` | 137 | `KEYCODE_F7` | — | — |
| 66 | `F8` | 138 | `KEYCODE_F8` | — | — |
| 67 | `F9` | 139 | `KEYCODE_F9` | — | — |
| 68 | `F10` | 140 | `KEYCODE_F10` | — | — |
| 86 | `BACKSLASH` | 73 | `KEYCODE_BACKSLASH` | 00070031 | `KEY_BACKSLASH` |
| 97 | `CTRL_RIGHT` | 114 | `KEYCODE_CTRL_RIGHT` | — | — |
| 99 | `SYSRQ` | 120 | `KEYCODE_SYSRQ` | — | — |
| 100 | `ALT_RIGHT` | 58 | `KEYCODE_ALT_RIGHT` | 000700e6 | `KEY_RIGHTALT` |
| 102 | `MOVE_HOME` | 122 | `KEYCODE_MOVE_HOME` | — | — |
| 103 | `DPAD_UP` | 19 | `KEYCODE_DPAD_UP` | 00070052 | `KEY_UP` |
| 104 | `PAGE_UP` | 92 | `KEYCODE_PAGE_UP` | — | — |
| 105 | `DPAD_LEFT` | 21 | `KEYCODE_DPAD_LEFT` | 00070050 | `KEY_LEFT` |
| 106 | `DPAD_RIGHT` | 22 | `KEYCODE_DPAD_RIGHT` | 0007004f | `KEY_RIGHT` |
| 107 | `MOVE_END` | 123 | `KEYCODE_MOVE_END` | — | — |
| 108 | `DPAD_DOWN` | 20 | `KEYCODE_DPAD_DOWN` | 00070051 | `KEY_DOWN` |
| 109 | `PAGE_DOWN` | 93 | `KEYCODE_PAGE_DOWN` | — | — |
| 111 | `FORWARD_DEL` | 112 | `KEYCODE_FORWARD_DEL` | 0007004c | `KEY_DELETE` |
| 113 | `VOLUME_MUTE` | 164 | `KEYCODE_VOLUME_MUTE` | 0007007f | `KEY_MUTE` |
| 114 | `VOLUME_DOWN` | 25 | `KEYCODE_VOLUME_DOWN` | 00070081 | `KEY_VOLUMEDOWN` |
| 115 | `VOLUME_UP` | 24 | `KEYCODE_VOLUME_UP` | 00070080 | `KEY_VOLUMEUP` |
| 125 | `META_LEFT` | 117 | `KEYCODE_META_LEFT` | 000700e3 | `KEY_LEFTMETA` |
| 126 | `META_RIGHT` | 118 | `KEYCODE_META_RIGHT` | — | — |
| 158 | `BACK` | 4 | `KEYCODE_BACK` | — | — |
| 224 | `BRIGHTNESS_DOWN` | 220 | `KEYCODE_BRIGHTNESS_DOWN` | — | — |
| 225 | `BRIGHTNESS_UP` | 221 | `KEYCODE_BRIGHTNESS_UP` | — | — |

> 完整 289 个 AOSP 标准键的键值对由 `KeyMappingManager.getAllRuntimeKeyCodeOptions()` 在 App 内提供可搜索列表（「键值映射 → 完整常量表」）。

---

## 4. 怎么捕获、怎么监听、怎么映射替换

### 4.1 完整输入管线与四个可观测点

```text
物理按键 / 蓝牙 HID
  │  HID Usage（EV_MSC MSC_SCAN，如 000c02c7）
  ▼
Linux evdev 驱动  /dev/input/event11 (Consumer Control) / event12 (Keyboard) / event7 (ts_pen)
  │  EV_KEY code = evdev 码（如 608）、value = 1 DOWN / 0 UP / 2 REPEAT
  ├──────────────► ① getevent -t（Shizuku newProcess，原始流，能看见全部键）
  │                  └─ 与 honor_keymapd 的 EVIOCGRAB(1) 互斥
  │                  └─ 华为手写笔双击：evdev 240 → StylusKeyWatch
  ▼
Android InputReader（按 /system/usr/keylayout/Vendor_09c6_Product_*.kl 转换）
  │  evdev 608 + HONOR_SEARCH → KeyEvent.keyCode = 760
  ▼
InputDispatcher（★ MagicOS 在此消费 755–765 等 OEM 键）
  │
  ├──────────────► ② AccessibilityService.onKeyEvent（只能看到未被消费的标准键，如 745）
  ├──────────────► ③ 前台窗口 View.onKeyDown / 输入法
  └──────────────► ④ 荣耀官方广播（仅 755 手写笔双击：com.hihonor.stylus.action.STYLUS_DOUBLE_CLICK）
```

### 4.2 三种捕获/监听方式对比

| 方式 | 需要的权限 | 能看到的键 | 能否拦截原键 | 适用场景 |
|---|---|---|---|---|
| **无障碍** `onKeyEvent` | 用户手动开启无障碍服务 | 仅 AOSP 标准键 + 少数未被消费的 OEM 键（745） | ✅ 返回 `true` 即拦截 | 普通键映射、745→弹出软键盘 |
| **evdev** `getevent -t` | Shizuku（或 adb shell） | **全部键**，含 755/756–765（含 760） | ❌ 只能「看」，不能拦截 | 自学习录入、真笔双击监听、诊断 |
| **evdev 守护进程** `honor_keymapd` | Shizuki/adb 启动，`EVIOCGRAB(1)` + `/dev/uinput` | 全部键 | ✅ 抓取原事件并注入替代 evdev 码 | 运行时替换 760 等系统消费键 |
| **荣耀广播** | 普通三方权限 | 仅 755 双击 | ❌ | 手写笔双击业务（官方推荐） |

### 4.3 本项目映射替换的完整流程

1. **自学习录入**（`KeyMappingManager.startGeteventMonitor()`）
   - 先调 `releaseEvdevDaemonIfRunning()` 给 `honor_keymapd` 发 SIGTERM，释放 `EVIOCGRAB(1)`（否则内核不再向 `getevent` 分发事件，会「检测不到任何按键」）。
   - 经 Shizuku 反射 `newProcess` 启动 `getevent -t`，用 `KeyCodeResolver.GeteventLineParser` 解析 `EV_MSC MSC_SCAN` + `EV_KEY`。
   - `parseKeyLayout()` 读 `.kl` 建立 `evdev → Android` 映射；`toAndroidRef()` 只在有明确映射时才转 Android 码，绝不把 Linux 码当 Android 码存库。
2. **存储**（`DeviceKeyMapping`）
   - `sourceKeyCode` / `targetKeyCode`、`actionType`（`KEY` 或 `SHOW_SOFT_KEYBOARD`）、`isEnabled`。
   - 有效性统一由 `DeviceKeyMapping.isRuleReady()` 判断；DB schema v9 迁移 + 全量备份覆盖 `actionType`。
3. **运行时执行**（`KeyMappingService`）
   - `onKeyEvent` → `matchesSourceKey()`（命名空间安全）→ 命中已启用规则 →
     - `actionType=KEY`：`KeyMappingManager.injectTargetKey(mapping.targetKeyCode)`（Shizuku/Accessibility/Shell）并返回 `true` 拦截原键；
     - `actionType=SHOW_SOFT_KEYBOARD`：仅当 `SoftKeyboardHelper.hasPhysicalKeyboard()` 为真，调用 `SoftKeyboardHelper.toggleFromAccessibility(this)`，返回 `true`。状态由 `SoftKeyboardToggle` 依据 `TYPE_INPUT_METHOD` 窗口回读收敛（350ms settle），该动作**跳过 300ms 通用防抖**，否则第二次按键会被吞掉（详见 §5.2、§7）。
4. **evdev 规则导出**（`exportEvdevRules()`）
   - 只导出源为 `EVDEV` 且目标能反查到 `EVDEV` 的规则，格式 `源evdev码 目标evdev码`，供 `honor_keymapd` 运行时抓取替换（这是替换 760 等键的唯一可行路径）。

---

## 5. 怎么弹出软键盘（含实体/蓝牙键盘连接、760 为什么不行）

### 5.1 为什么连着实体键盘时软键盘不弹

Android 在检测到硬件键盘时会默认抑制软键盘，涉及两道开关：
1. 系统设置 `Settings.Secure.SHOW_IME_WITH_HARD_KEYBOARD`（本机已是 `1`）；
2. 输入法自身 `InputMethodService.onEvaluateInputViewShown()`——微信输入法等会检查 `SHOW_MODE_IGNORE_HARD_KEYBOARD` 与硬件键盘状态，仅调 `toggleSoftInput(SHOW_FORCED, 0)` 时可能直接拒绝。

### 5.2 正确调用方式（本项目 3.0 已实现：按一次打开、再按一次关闭）

早期版本在 `AccessibilityService` 上下文里直接调 `imm.toggleSoftInput(SHOW_FORCED, 0)`，真机表现为「有时能弹、有时关不掉」：无障碍不是 Activity，没有 `ServedView/WindowToken`，`toggleSoftInput` 既可能 no-op，也可能把「显示」写成「切换」。现已改为状态机方案：

```kotlin
// 事实源：AccessibilityService.windows 中 TYPE_INPUT_METHOD 窗口（需 flagRetrieveInteractiveWindows）
val visible = isInputMethodWindowVisible(service)
val intent  = toggle.decide(visible, now)          // SoftKeyboardToggle，350ms settle 窗口
// SHOW：setShowMode(SHOW_MODE_IGNORE_HARD_KEYBOARD) + 点击聚焦窗口可编辑节点
//       （ACTION_CLICK → dispatchGesture 兜底），由目标 App 自己的 ImeFocusController
//       发起 ORIGIN_CLIENT / SHOW_SOFT_INPUT；绝不调用 toggleSoftInput
// HIDE：setShowMode(SHOW_MODE_HIDDEN)，400ms 后恢复 SHOW_MODE_AUTO
```

关键点：
- `SHOW_MODE_IGNORE_HARD_KEYBOARD` 是 API 24+ `AccessibilityService.SoftKeyboardController` 的专用模式，用户手动切换键盘会把它复位为 `AUTO`，所以**每次触发都要重设**（显示后 150ms 再复查补设一次）。
- 350ms settle 窗口内若真实窗口状态尚未跟上上一次意图，忽略重复按键；窗口列表不可用时用 2s TTL 的本地兜底状态。
- **触发源必须是无障碍能收到的键**（如 745），触发条件为 `SoftKeyboardHelper.hasPhysicalKeyboard()` 为真（实体/蓝牙键盘已连接），避免无键盘时误弹；且必须确认本服务的 `KeyMappingService` 仍在 `settings get secure enabled_accessibility_services` 中，否则 `onKeyEvent` 根本不会被调用。
- **节点定向（2026-01-02 真机验证）**：候选窗口由纯 JVM `InputWindowPolicy.rank` 按 `isFocused` 绝对优先排序，存在聚焦窗口时禁止跨包名回退到旧窗口；对可编辑节点先 `ACTION_CLICK`，被拒则 `dispatchGesture` 点其 bounds 中心（需 `canPerformGestures="true"`），等价于人点输入框，让前台 App 自己发起 SHOW。找不到可编辑节点时直接返回且**不修改系统开关**（桌面、全屏 SurfaceView 前台属预期不支持）。
- 若目标是 **V+ 串流里的远程输入框**：V+ 的 `SurfaceView` 无 Android `InputConnection`，系统软键盘无法直接输入，需要走 V+ 菜单的「本地输入法」（`Game.toggleKeyboard()` → `StreamView.setTextInputEnabled(true)` → `RemoteImeController.kt`），与本项目的系统 IME 弹出是两条链路。

### 5.3 为什么 760 唤不出软键盘

实测 `onKeyEvent` 对 760 的计数是 **0**：MagicOS 在 `InputDispatcher` 消费了 `KEYCODE_HONOR_SEARCH`。因此：
- 把 760 设为「源键 → 弹出软键盘」：**永远不触发**；
- 把 760 填进「目标键值」：只是注入一个 Android 760 事件，也不会弹软键盘；
- 可行做法：用 **745**（或任意标准键）作为源键，动作选「弹出软键盘」；若坚持用 760 当触发源，只能用 `honor_keymapd` 在 evdev 层把 `608` 改写成某个可达无障碍的标准键（如 `84 KEYCODE_SEARCH`），再由无障碍映射执行软键盘动作。

---

## 6. 真笔键值开关悬浮菜单：入口、原理与本次修复

### 6.1 入口与启动步骤

1. 打开手写笔 App → 底部导航 **「华为手写笔模拟」**（路由 `stylus_sim`）；
2. 向下滚动到卡片 **「真笔键值开关悬浮菜单」**；
3. 在「触发手势」二选一：**双击笔身**（默认推荐，两次 755 间隔 < 500ms）、**单击笔身**（单次 755 短按 + 550ms 确认窗口）；选择会持久化并纳入全量备份；
4. 打开右侧开关（需要荣耀体系 + Shizuku 授权 + `WRITE_SECURE_SETTINGS`）；运行中切换手势会即时生效，无需重启监听；
5. 开关显示「监听中」后，**连接真笔并按所选手势操作笔身**，即可切换悬浮菜单；卡片内「实时按键采样」会显示最近 6 条原始 evdev 事件，便于核对真机实际序列；
6. 同一卡片内的「手动测试：切换一次悬浮菜单」可先验证菜单状态机本身是否正常。

> 为什么只有双击/单击、没有长按：本机 12,936 行 `getevent -l` 日志中**从未出现 BTN_STYLUS=331**，笔身事件全部来自 `HONOR Magic-Pencil 3 Keyboard` 的 `KEY_UNKNOWN`（Linux evdev 240），由 `Vendor_09c6_Product_0506.kl` 的 `key 240 STYLUS_DOUBLE_CLICK` 映射为 Android 755。755 是系统识别双击后发出的**瞬时键**（按下即抬起），不存在持续按住的长按信号；因此单击/双击只是同一键码 240 的 DOWN/UP 时间序列，由 `stylus/StylusGesture.kt` 中的 `StylusGestureDetector` 做聚合（双击间隔 500ms、单击确认窗口 550ms、异常长按上限 700ms、按手势 800ms 防抖）。旧版本持久化过 `stylus_menu_gesture=2`（长按），现由 `fromId()` 安全回退到默认双击；**长按选项已彻底删除**。

> 网上的成熟方法对照：
> - **荣耀官方 Pen Kit**：`com.hihonor.stylus.action.STYLUS_DOUBLE_CLICK` 广播（MagicOS 7.0+，Activity 获焦时注册，需在「设置 > 辅助功能 > 手写笔 > 双击切换」开启）；华为对应 `com.huawei.stylus.action.BUTTON_DOUBLE_PRESSED` + `Settings.Global double_click_switch_mode`。优点是不需要 Shizuku，缺点是**仅覆盖双击且要求 Activity 前台获焦**，后台无法监听。
> - **厂商固件预处理**：联想 Tab 笔身键由固件直接映射为 600（单击）/601（双击）/603（长按）/604（长按落笔），华为部分机型双击为 718；这类私有键码逐机型不同，不能跨平台硬编码。
> - **本项目选择**：evdev 240 常驻监听 + 用户态时序聚合 + `RealPenResolver` 真笔门控，可在后台工作且覆盖「双击 / 单击」两种可由 240 时间序列可靠区分的手势（**不提供长按**）；若真机在某个手势下根本不报 240，实时采样会直接暴露，此时只能退化为官方双击广播。

### 6.2 为什么之前「不知道怎么启动 / 一点开关就自动关」

五个叠加原因，均已在新包修复：

1. **受控 Switch 时序 BUG（主因）**：`StylusKeyWatch.start()` 把 `_active.value = true` 放在后台线程，而 Compose `Switch` 的 `checked` 绑定该状态流；点击瞬间 `checked` 仍是 `false`，UI 立刻弹回关闭。→ 现改为在 `start()` 调用线程**同步置位**。
2. **evdev 抓取互斥**：`honor_keymapd` 若持有 `EVIOCGRAB(1)`，内核不向 `getevent` 分发事件，`readLine()` 立即结束并触发 `finally { stop() }`，静默弹回关闭。→ 现启动前调用 `KeyMappingManager.releaseEvdevDaemonIfRunning()` 释放 grab。
3. **失败原因不可见**：`enabled = isHonor && env.shizukuGranted` 让无授权时开关直接变灰；启动失败也没有错误文案。→ 现 `enabled = isHonor`，未授权/启动失败都在卡片上明确显示原因（`StylusKeyWatch.lastError`），并写明入口路径。
4. **Shizuku 远程进程状态 API 误报**：`newProcess()` 返回的远程 `Process` 包装调用 `isAlive()/exitValue()/waitFor()` 会把服务端 `process hasn't exited` 当作异常透出（用户看到 `PROCESSHASNTEXITED`）。→ 统一经 `ShizukuProcessRunner.run()` 与 `EvdevStream.start()`，以 stdout/stderr EOF 判定结束，禁止查询远程进程状态。
5. **`getevent` 参数不被本机支持**：本机 `getevent` 只接受单个 `[device]` 参数，拼接多个 `/dev/input/event*` 会直接打印 `Usage: getevent ...` 并退出。→ 唯一入口改为无设备参数的 `getevent -t`，由系统打开全部节点并按行前缀区分设备。

### 6.3 菜单切换的状态机与防覆盖

- 真笔判定统一由 `RealPenResolver` / `StylusEnvDetector` 提供（系统 `honor_bt_pencil_connection_state` 为主、BLE 为辅，排除 A/C 模式伪造的 `conn=2`）。
- 双击命中后调用 `StylusSimulator.toggleMenu()`：显示时写 `pstate=2` + `attach=0`（必要时最小跳变 `bumpMenuOnce`）；隐藏时写 `pstate=0` + `attach_type=1` + `attach=1`。
- 设置 `manualToggleUntil = now + 5s` 保护窗口，期间看门狗（`tick()`）不覆盖用户手动切换的结果。
- 开关独立于 A/B/C 模式，离开页面不会自动 `StylusKeyWatch.stop()`。

---

## 7. 快速自查命令（adb）

```bash
# 查看物理键盘节点与能力
adb shell getevent -il | grep -E 'add device|name:|KEY \('

# 抓取真实按键的 HID / evdev / DOWN-UP（按一次 ? 键观察 000c02c7 / 0260）
adb shell 'timeout 30 getevent -t /dev/input/event11'

# 查看 .kl 中 evdev → Android 键名映射
adb shell cat /system/usr/keylayout/Vendor_09c6_Product_0511.kl

# 查看无障碍层实际收到哪些 keyCode
adb logcat -d | grep -o 'onKeyEvent: keyCode=[0-9]*' | sort | uniq -c

# 查看软键盘状态
adb shell 'settings get secure show_ime_with_hard_keyboard; settings get secure default_input_method'
adb shell dumpsys input_method | grep -E 'mShowInputRequested|mInputShown|mShowForced'

# 745 排查必查：本App的无障碍服务是否仍在启用列表（被系统/其他工具复位时 745 完全无响应）
adb shell settings get secure enabled_accessibility_services
adb shell dumpsys accessibility | grep -i -A3 batteryanalyzer
```
