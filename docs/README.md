# 研究文档索引（Open Research Notes）

本目录以 **MIT License** 随主项目开源，记录 HONOR CGA-W00（MagicOS / Android 11+）搭配 `HONOR Smart Touch Keyboard` 与 `HONOR Magic-Pencil 3` 的实测输入栈与工程踩坑结论。所有结论均标注**【实测】/【推断】/【未证实】**，不把猜测写成事实。

## 主文档

| 文档 | 回答什么问题 |
|---|---|
| [`field-bugs-and-fixes.md`](./field-bugs-and-fixes.md) | **实战 Bug 与修复档案**：v3.0 使用过程中发现的 18 类故障，逐条给出「现象 → 根因 → 修复 → 防回退守卫」 |
| [`honor-keycodes-complete.md`](./honor-keycodes-complete.md) | **荣耀键值全表**：三个键值空间（HID Usage / evdev / Android KeyEvent）的隔离、289–765 OEM 常量、捕获/监听/映射/软键盘完整链路、真笔手势入口 |
| [`app-keycode-discovery-and-mapping.md`](./app-keycode-discovery-and-mapping.md) | **App 键值查找与拦截映射源码详解**：荣耀三层特殊格式（`getevent -t` / `.kl` / framework OEM 常量）、设备发现、自学习、命名空间隔离、Room 门控、三层注入与真笔 755 独立通道，逐段附真实代码 |
| [`honor-magnetic-keyboard-right-click.md`](./honor-magnetic-keyboard-right-click.md) | **磁吸键盘右键机制**：`BTN_RIGHT(273)` → `MotionEvent.BUTTON_SECONDARY` / `ACTION_CONTEXT_CLICK`，为什么无障碍 `onKeyEvent` 收不到 |
| [`honor-magnetic-keyboard-adb-inventory.md`](./honor-magnetic-keyboard-adb-inventory.md) | **ADB 全量功能清单**：4 个 HID 子节点、`.idc` 22 行、`.kl` 102 key + 11 LED、Consumer Control 148 能力位、触控板 220 项手势参数（15 启用 / 28 禁用）、隐藏与未启用功能成因分类 |

## 规则文档（`rules/`）

把踩坑结论前置为改动前核对清单，与 [`AGENTS.md`](../AGENTS.md) 和 [`scripts/check-architecture.py`](../scripts/check-architecture.py) 配套：

| 规则 | 约束范围 |
|---|---|
| [`rules/keymap-namespaces.md`](./rules/keymap-namespaces.md) | 键码命名空间隔离、自学习与 `EVIOCGRAB` 互斥 |
| [`rules/stylus-state-machine.md`](./rules/stylus-state-machine.md) | 真笔判定、悬浮菜单状态机单一所有权、禁止盲目 `flipAttach` |
| [`rules/config-persistence.md`](./rules/config-persistence.md) | 卸载保留配置、全量备份与 schema 版本迁移 |
| [`rules/ui-and-size.md`](./rules/ui-and-size.md) | 视觉 token 单一入口、体积护栏、真机观察周期 |

## 最强约束：三个键值空间绝不能混用

```text
HID Usage（MSC_SCAN，如 000c02c7）
  → Linux evdev（如 608）
  →（/system/usr/keylayout/*.kl）
  → Android KeyEvent.keyCode（如 760 KEYCODE_HONOR_SEARCH）
```

同一个物理按键在三层有不同编号；`getevent` 只看前两层，Android 应用与无障碍只认第三层。而 MagicOS 又在 `InputDispatcher` 消费了 755–765 等 OEM 键，因此「无障碍能收到什么」与「硬件上报了什么」是两个不同问题。理解这条链路，就能解释为什么 745 能做软键盘 toggle、760 不能、755 只能走 evdev 240 且没有长按。

## 证据来源与复现

- 只读 ADB：`dumpsys input`、`getevent -il`、`getevent -t`、`settings list secure/system`、`cat /system/usr/keylayout/Vendor_09c6_Product_0511.kl`、`cat /system/usr/idc/Vendor_09c6_Product_0511.idc`；
- 真机 `framework.jar` 的 `android.view.KeyEvent` 常量反射（422 个常量，其中 289–765 为 OEM 扩展区）；
- 荣耀官方支持文档与 AOSP 输入系统公开文档（各主文末附链接）。

原始大体积转储（`_key_monitor.log` 12,936 行、`_kbd_dump/` 等）保存在作者本地工作区，**不随仓库发布**；可按各文档的「复核命令」在同类设备上重新采集。

## 文档与代码同源守卫

为避免代码修完后文档仍停留在旧结论，仓库的静态守卫 `ARCH-34` 会检查：

- 文档不得复活已废弃的 `showFromAccessibility` 入口与 `imm.toggleSoftInput(SHOW_FORCED, 0)` 推荐写法；
- 文档不得宣称真笔支持「三手势 / 长按笔身」，也不得把 `331` 当作笔身触发键；
- 研究文档与 `AGENTS.md` 不得包含作者本机绝对路径。

验证方式：

```bash
python scripts/check-architecture.py
```

## 许可与边界

文档与代码同属 MIT License，仅供学习与研究。研究范围严格限定于**本项目代码、本机只读日志/配置与公开资料**：不包含第三方 APK 反编译产物，也不包含任何设备唯一标识、配对码或个人网络信息。修改系统全局设置的手写笔模拟能力属于非官方途径，使用前请自行评估风险。
