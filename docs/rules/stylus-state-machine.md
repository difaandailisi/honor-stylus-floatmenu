# 真笔判定与悬浮菜单状态机规则

改动 `stylus/`、`StylusSimScreen.kt` 或任何写 `Settings.Global` 的代码前必须核对。

- 真笔在线判定只有一个真相源：系统 `honor_bt_pencil_connection_state >= 1` 为主，App 自身 BLE GATT 为辅助信号；必须区分系统真值与模拟临时写入的 conn。
- `StylusSimScreen` 的 B 模式按钮与启动条件、引擎 `followRealPen`、真笔键值开关门控必须共用同一个判定，禁止 UI 只看 `bleConnected` 而引擎看 `bleConnected || hasRealPen`。
- `StylusSimulator` 是 `key_pencil_attach_state` / `attach_type` / `conn` 的唯一所有权人；其它模块不得绕过它直接写 Settings。
- 禁止周期性盲目 `flipAttach`（每 20 秒写反值 → delay(200) → 写回）。真笔在线时静置 48 秒实测未触发 45 秒超时，该跳变只会制造 200ms 空窗闪烁。改为事件驱动：只在观测到球消失时补一次最小跳变。
- 禁止在可见态制造隐藏空窗；禁止「先清零/瞬移，再启动另一段动画」。
- `performCleanup` / `clearPenSettings` / `forceMenu` 清理时，若 `forcedConnOriginal == -1`，不得把系统真值 `conn=2` 还原成 0。
- 真笔键值开关悬浮菜单（荣耀 755 `KEYCODE_STYLUS_DOUBLE_CLICK`）必须与 B 模式共享状态机所有权，避免两套代码抢写 Settings。
