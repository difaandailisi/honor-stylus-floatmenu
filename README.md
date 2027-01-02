# 手写笔电量分析 (Handwriting Pen Battery Analyzer)

一款面向 Android 14–17 的手写笔蓝牙电量监测、悬浮窗与输入键值分析应用（v3.1H）。

> **核心能力**：不仅监测手写笔电量，还把荣耀磁吸键盘的 `745` 语音键变成**软键盘开关**——在带输入框的应用里按一次弹出软键盘、再按一次收起，无需串流软件或网关。


## 功能特性

### 🔍 蓝牙设备识别
- BLE (低功耗蓝牙) 扫描与配对
- 经典蓝牙设备兼容识别
- 自动识别手写笔设备（荣耀Magic-Pencil 3、华为M-Pencil、S Pen 等）
- 通过 Battery Service (0x180F) 读取实时电量

### 📊 电量监控与分析
- **实时电量显示** - 当前电量百分比，充电/放电状态
- **电量曲线图** - 时间维度上的电量变化趋势
- **充电记录** - 智能识别充电会话（支持随用随充）
- **耗电记录** - 连续放电周期追踪
- **周期统计** - 日报/月报/年报对比分析

### 🏥 电池健康度评估
- 基于实际充入容量 vs 标称容量对比
- 充电习惯分析建议
- 健康度等级：优秀/良好/一般/较差/需要更换
- 长期趋势对比

### 🔔 智能提醒
- 充电到指定阈值提醒（默认85%）
- 低电量提醒（默认20%）
- 充满提醒
- 充电状态变化通知

### 🪟 蓝牙电量悬浮窗
- **长按关闭（900ms 零位移）、轻触移动（2dp 阈值）**，拖动跟手不误触
- 动态读取 `WindowManager.currentWindowMetrics`，**横竖屏切换、应用内/桌面/V+ 前台均不产生假边界**；按相对比例重新落位，关闭系统 insets 自动重排
- 设备名统一脱敏：隐藏 HONOR / HUAWEI / Magic 品牌词，保留 `Pencil 3` 等型号
- 使用中 / 充电中 / 待机中状态与电量同步展示

### 🧩 桌面小组件
- 支持添加到主屏幕的电量卡片（单笔 / 多笔）
- 过滤无电量读数的输入设备，优先显示有 BLE 电量读数的手写笔
- 实时显示电量和充电状态，点击进入应用

### 🖊️ 华为手写笔悬浮菜单模拟
在荣耀/华为设备上，**无需连接任何真实手写笔**，也能把系统原生的悬浮菜单（快捷球）单独顶出来使用。

- **A 模式**：完整伪造"已连接笔"状态，体验与真笔一致
- **C 模式**：只驱动悬浮菜单弹出，不触碰笔身份，停止后不留假笔痕迹
- **环境检测面板**：实时显示 `connection_state`、`pstate`、`attach`、`atype` 等键值，以及悬浮菜单是否开启
- **一键停止 / 清除键值残留 / 彻底恢复原始状态**：清理前先等待模拟任务结束再写回中性值，并二次回读补清，防止系统笔服务重写导致假笔反复
- **真笔键值开关悬浮菜单**：监听真机实测的 `755` / evdev `240`（支持**双击 / 单击**，长按伪功能已删除），可在前台指定应用中屏蔽，避免与手写笔记等应用冲突；屏蔽名单从已安装应用列表选择并强制排除本应用自身

> 依赖 Shizuku 或 `WRITE_SECURE_SETTINGS` 权限。

### ⌨️ 745 语音键弹出软键盘（重点能力）

把荣耀磁吸键盘的 `745` 语音键（`KEYCODE_VOICE_INPUT` / evdev `230`）变成可用的**软键盘开关**：**按一次弹出，再按一次收起**，按一次开、按一次关的状态由系统真实输入法状态决定，不依赖串流软件、网关或特定输入法。

**怎么开启**
1. 首次引导页授予无障碍服务权限，并在「控制中心」打开键值映射总开关（总开关是唯一运行时门控，关闭时任何规则都不会触发）
2. 进入「键值映射」，点「⚡ 一键配置：745 语音键 → 弹出软键盘」，动作选择「弹出软键盘」
3. 老版本升级到 3.0B 及以上会自动迁移这条规则；若总开关处于关闭状态，只记录迁移标记，**不会擅自替用户启用**
4. 之后在任意带输入框的界面按 `745` 即可切换软键盘

**支持场景**
- 普通带输入框的应用（备忘录、浏览器、设置、文件管理等）
- 多窗口 / 分屏：以 `isFocused` 绝对优先，只作用于当前聚焦窗口，绝不点到旧窗口
- 纸飞工作台 OpenWorkbench 等独立 `VirtualDisplay` 小窗：候选窗口与输入法可见性均限定在同一 display
- YOYO 智能体浮窗大屏与全屏：系统 `mInputShown` 与 IMM 可见高度交叉校验，避开被输入法/浮层遮挡的输入框

**为什么能稳定工作**
- 不硬调系统 `toggleSoftInput`、也不自建输入框替前台 App 持有 `InputConnection`（第三方无障碍服务做不到这一点），而是对聚焦窗口里**可见、可用、未被遮挡、可点击**的输入节点派发真实触摸/点击，让**前台 App 自己发起 `SHOW_SOFT_INPUT`**——与 `745` 原本触发语音输入的分发链路同源
- 状态判定依次交叉校验系统 `mInputShown`、IMM 可见高度、无障碍窗口树；**所有探测都失败时直接 NO_OP，绝不把「未知」猜成「隐藏」而继续点击打断已显示的输入法**
- 不把输入法常驻辅助窗当作软键盘显示依据，避免反复触发 SHOW 把系统刚显示的键盘取消掉

**能力边界**
- 桌面、全屏 `SurfaceView` 串流界面等没有可编辑节点时直接跳过，不误改系统开关
- 未授予无障碍服务、或控制中心总开关关闭时不会触发

详见 [荣耀键值全表与软键盘链路](docs/honor-keycodes-complete.md) 与 [实战 Bug 与修复档案](docs/field-bugs-and-fixes.md)。

### ⌨️ 键值映射
- 独立于悬浮菜单的键值层能力：读写系统全局键值，进行模拟、改写与还原
- **多设备全局生效**：运行时事实源是全设备已启用规则，不随当前打开的设备切换而失效；设置页「控制中心」提供多设备映射概览（逐台显示已启用/总规则数与生效状态）
- 升级或重启后已保存的设备与规则不丢失，进程级幂等初始化，不依赖是否进入映射页
- Shizuku 瞬时命令统一执行，不访问远程 `Process` 状态 API；按源键维度防抖，避免误吞与重复按键
- 支持一键清除与恢复原始值

## 技术架构

| 层级 | 技术选型 |
|------|----------|
| UI | Jetpack Compose + Material 3 |
| 图表 | 自定义 Canvas 绘制 |
| 数据库 | Room (SQLite) |
| 小部件 | Jetpack Glance |
| 后台任务 | Foreground Service + WorkManager |
| 架构 | MVVM (ViewModel + Repository + Flow) |
| 蓝牙 | Android BLE API |

## 项目结构

```
HandwritingPenBattery/
├── app/src/main/java/com/batteryanalyzer/
│   ├── MainActivity.kt              # 主入口 + 导航
│   ├── BatteryApp.kt                # Application 初始化
│   ├── ble/BleManager.kt            # BLE 扫描 / 连接 / 电量读取
│   ├── data/                        # Room 数据库、仓库层、偏好设置
│   ├── model/                       # 设备、电量记录、充放电会话、键值映射模型
│   ├── viewmodel/MainViewModel.kt   # 统一 ViewModel
│   ├── ui/
│   │   ├── theme/AppColors.kt
│   │   ├── components/              # 电量卡片、交互式曲线、时间曲线
│   │   └── screens/                 # 仪表盘 / 扫描 / 分析 / 功耗 / 键值映射 / 手写笔模拟 / 设置
│   ├── stylus/                      # 荣耀·华为手写笔识别、系统笔状态读写、悬浮菜单模拟
│   ├── keymap/                      # 输入设备扫描与系统键值映射
│   ├── service/                     # 电量监控前台服务、悬浮窗服务
│   ├── util/                        # 纯 JVM 状态机与工具：悬浮窗几何、设备名脱敏、屏蔽应用、IME 快照解析
│   ├── notification/                # 通知与设备图标
│   ├── widget/                      # Glance 桌面小组件（单笔 / 多笔）
│   ├── tile/                        # 快捷设置磁贴
│   └── crash/                       # 退出原因记录与崩溃监控
├── app/schemas/                     # Room 数据库 schema 导出
├── docs/                            # 开源研究文档与防回退规则（见下）
│   ├── README.md                    # 文档索引、证据来源与复现方法
│   ├── field-bugs-and-fixes.md      # 实战 Bug 与修复档案（v3.0–3.1H）
│   ├── honor-keycodes-complete.md   # 荣耀全量键值表与输入链路
│   ├── app-keycode-discovery-and-mapping.md # App 键值查找与拦截映射源码详解
│   ├── honor-magnetic-keyboard-right-click.md      # 磁吸键盘右键机制
│   ├── honor-magnetic-keyboard-adb-inventory.md    # ADB 全量硬件/手势/隐藏功能清单
│   └── rules/                       # 键码命名空间 / 状态机 / 持久化 / UI 体积规则
├── scripts/check-architecture.py    # 静态架构守卫（56 项 blocking 检查）
├── scripts/next-version.py          # 按版本规则递增 versionCode 并派生 versionName
├── AGENTS.md                        # 单一事实源与不可变设计不变量
├── 代码逆向/                         # 荣耀手写笔悬浮菜单的静态分析与实测记录
│   ├── README.md                    # 目录导航
│   └── AI-CONTEXT.md                # 给 AI 读的结构化事实表（状态机 / 键值 / 陷阱清单）
├── gradle/wrapper/                  # Gradle wrapper（已内置）
└── build.gradle.kts, settings.gradle.kts
```

## 📚 开源研究文档

真机（HONOR CGA-W00 / MagicOS）实测的输入栈研究、完整荣耀键值表、磁吸键盘右键与 ADB 全量功能清单，以及 v3.0–3.1H 真机使用过程中发现的实战 Bug 档案，全部以 MIT License 开放：

- [研究文档索引与复现方法](docs/README.md)
- [实战 Bug 与修复档案](docs/field-bugs-and-fixes.md) — 实战故障的「现象 → 根因 → 修复 → 防回退守卫」
- [荣耀键值全表与软键盘链路](docs/honor-keycodes-complete.md)
- [App 键值查找与拦截映射源码详解](docs/app-keycode-discovery-and-mapping.md) — 荣耀三层特殊格式、设备发现、自学习、命名空间隔离、运行时拦截与三层注入，逐段附真实代码
- [磁吸键盘右键机制](docs/honor-magnetic-keyboard-right-click.md)
- [ADB 全量功能清单（触摸板 / 未启用 / 隐藏功能）](docs/honor-magnetic-keyboard-adb-inventory.md)

这些文档由 `scripts/check-architecture.py` 的 `ARCH-34` 守卫检查，防止代码修复后文档仍停留在旧结论。

## ✅ 验证与质量门禁

每次改动前后均可离线快速自检（Shift Left，不依赖真机）：

```bash
python scripts/check-architecture.py
gradlew.bat -p <项目根> :app:testDebugUnitTest --tests <纯 JVM 单测类>
```

- 静态架构守卫：**56/56 blocking passed**（`ARCH-00` ~ `ARCH-54`，覆盖悬浮窗动态边界、多设备全局映射、745 软键盘转正与只读诊断、屏蔽应用选择器、自身过滤、并发可见性、日志落盘、版本命名规则、多窗口聚焦策略、745 规则升级迁移、总开关唯一运行时门控、全量复查七项防回退、虚拟 display 聚焦限域、YOYO 浮窗 IME 系统事实源交叉校验、YOYO 全屏 IMM 高度探测与遮挡安全选点等）
- 纯 JVM 单元测试：**23 个测试类 / 114 项，0 failures / 0 errors / 0 skipped**
- 完整单测清单与快速命令见 `AGENTS.md` 不变量 13

## 🏷️ 版本与命名规则

- `applicationId` 永久固定 `com.batteryanalyzer`：改包名会被系统视为新应用，导致无法覆盖升级、配置与无障碍/Shizuku 授权全部丢失。
- `versionCode` 为单调递增整数，是 Android 升级判定的唯一依据；`versionName` 由 `versionCode` 单一派生，格式 `3.<minor><A-Z>`：**A–Z 逐版推进，每 5 次发布 `minor +1`**。

| versionCode | versionName | APK 文件名 |
|---|---|---|
| 10（当前基线） | `3.0` | `BatteryAnalyzer-v3.0-debug.apk` |
| 11 | `3.0A` | `BatteryAnalyzer-v3.0A-debug.apk` |
| 12 | `3.0B` | `BatteryAnalyzer-v3.0B-debug.apk` |
| 13 | `3.0C` | `BatteryAnalyzer-v3.0C-debug.apk` |
| 14 | `3.0D` | `BatteryAnalyzer-v3.0D-debug.apk` |
| 15 | `3.0E` | `BatteryAnalyzer-v3.0E-debug.apk` |
| 16 | `3.1F` | `BatteryAnalyzer-v3.1F-debug.apk` |
| 17 | `3.1G` | `BatteryAnalyzer-v3.1G-debug.apk` |
| 18（当前） | `3.1H` | `BatteryAnalyzer-v3.1H-debug.apk` |
| 36 | `3.5Z` | `BatteryAnalyzer-v3.5Z-debug.apk` |
| 37 | `3.5A` | `BatteryAnalyzer-v3.5A-debug.apk` |

> 字母每 26 次回绕 A，而 `minor` 每 5 次发布进位，因此 `3.5Z` 之后是 `3.5A`；排序与升级判定始终以 `versionCode` 为准，不按 `versionName` 字符串比较。

以后发版只需运行 `python scripts/next-version.py`（`--dry-run` 可先预览），它会自动递增 `APP_VERSION_CODE` 并给出 `versionName` 与规范 APK 文件名；设置页版本显示取自 `BuildConfig.VERSION_NAME`，**禁止手写版本号或给 APK 附加 `-imefix` / `-audit` 等功能后缀**。对应 `ARCH-46` 与 `VersionNamingTest`。

> **配套研究仓库**：[difaandailisi/honor-pencil-keyboard-research](https://github.com/difaandailisi/honor-pencil-keyboard-research) — 收录 Magic-Pencil 3 协议与 Sunshine / Moonlight V+ Windows Ink 全链路实现、磁吸键盘触摸板失效归因、USB 断连反馈及手写笔系统行为研究。

## 构建要求

- JDK 21（直接使用 Android Studio 自带的 JBR 即可）
- Gradle 9.4.1（仓库已内置 wrapper，无需额外安装，执行 `./gradlew` 会自动下载）
- Android Gradle Plugin 9.2.1 / Kotlin 2.2.10
- Android SDK 35（`compileSdk = 35`）
- minSdk: 26 (Android 8.0) / targetSdk: 35

> 虽然在 Android 8.0 及以上都能安装，但本项目主要针对 **Android 14–17** 的 BLE、系统手写笔服务与输入栈行为做过适配与真机验证（HONOR CGA-W00 / MagicOS）。

## 使用说明

1. 用 Android Studio 打开项目目录
2. 等待 Gradle Sync 完成
3. 在 Android 14–17 设备上运行
4. 首次启动按引导页授予蓝牙、通知权限，并理解「无障碍 + Shizuku 双层保护」的用途
5. 点击「扫描设备」搜索附近的手写笔（已系统配对的设备也会合并显示）
6. 连接到设备后自动开始电量监控；开启电量悬浮窗后**轻触移动、长按关闭**
7. 如需用 `745` 语音键弹出/收起软键盘，确保无障碍服务与「控制中心」总开关已开启，在「键值映射」中一键配置「745 语音键 → 弹出软键盘」，然后在带输入框的应用中按 `745`
8. 如需按键替换，在「键值映射」中配置多设备规则，控制中心可查看各设备生效状态
9. 如需真笔悬浮菜单在特定应用不弹出，在「华为手写笔模拟」的屏蔽应用列表中选择该应用
10. 长按桌面添加电量小组件

## 支持设备

- 荣耀 Magic-Pencil 3 (82mAh) - 已优化
- 华为 M-Pencil 系列
- 三星 S Pen (BLE 版本)
- 其他支持 BLE Battery Service 的手写笔

## 权限说明

| 权限 | 用途 |
|------|------|
| BLUETOOTH_SCAN | 扫描蓝牙设备 |
| BLUETOOTH_CONNECT | 连接蓝牙设备 |
| ACCESS_FINE_LOCATION | BLE 设备发现 |
| POST_NOTIFICATIONS | 电量提醒通知 |
| FOREGROUND_SERVICE | 后台电量监控 |

## ⚠️ 免责声明

本项目仅供学习与研究使用。手写笔模拟功能通过修改系统全局设置实现，属于非官方途径，可能导致系统行为异常或与原厂服务冲突。请在充分理解风险的前提下自行承担使用后果，作者不对任何设备损坏、数据丢失或保修问题负责。请勿用于商业作弊、绕过授权或其他不当用途。

## 📄 开源协议

本项目基于 [MIT License](LICENSE) 开源。
