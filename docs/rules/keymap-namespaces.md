# 键码命名空间与自学习规则

改动 `keymap/`、`.kl` 解析、`getevent` 解析或特殊按键列表前必须核对。

- 三套坐标严格隔离：`AndroidKeyCode`（KeyEvent）、`EvdevCode`（Linux input）、`HidUsage`（MSC_SCAN）。数值相同不代表同一按键，禁止跨空间直接比较。
- 所有规则存储统一用 `KeyRef(space, code)`；匹配走 `matchesSourceKey`，禁止裸 `keyCode == code || scanCode == code`。
- `.kl` 中的符号名用 `KeyEvent.keyCodeFromString` 解析，不得用自定义稀疏表硬编码；荣耀 OEM 符号由运行时反射解析。
- `getevent -t` 的 type/code/value 一律按十六进制解析，不按 `getevent -il` 稀疏位序推算。
- 静态基线表只含 AOSP 标准常量：`STYLUS_BUTTON_PRIMARY/SECONDARY/TERTIARY/TAIL = 308/309/310/311`，`SCREENSHOT = 318`（120 是 `SYSRQ`）。OEM 扩展 >288 一律运行时反射生成。
- 荣耀特殊键语义以 `AGENTS.md` 表为准，不得复活「759 控制面板」「745 键盘背光+」等旧错标签。
- 自学习与 `honor_keymapd` 的 `EVIOCGRAB` 互斥：学习前暂停守护进程，学习后恢复；学习结果同时记录 Android 码与 evdev 码。
