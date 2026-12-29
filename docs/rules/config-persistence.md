# 配置持久化与备份规则

改动 `data/PreferencesManager.kt`、`data/BatteryRepository.kt` 或 `AndroidManifest.xml` 前必须核对。

- 用户配置分散在 DataStore `settings`、`key_mapping_prefs`、Room 数据库、`filesDir/logs`；Android 10+ 卸载默认静默清空私有目录，`AndroidManifest.xml` 必须声明 `android:hasFragileUserData="true"`。
- 全量备份必须同时覆盖：键值映射、偏好设置、手写笔设备、电量记录；带 schema 版本号，导入时校验版本与内容完整性，损坏文件不得覆盖现有配置。
- 禁止新增「只存私有目录、无导出通道」的用户配置；新增配置项时同步更新备份 codec 与迁移测试。
- `cleanStaleInputDevices()` 的 24 小时自动清理不得误删正在使用的真实输入设备记录。
