# UI 视觉与包体积规则

改动任何 `ui/` 文件、`AppColors.kt` 或 `build.gradle.kts` 前必须核对。

- `ui/theme/AppColors.kt` 是唯一视觉 token 入口：主色低饱和（参照纸飞机 `#4C607A` 系）、中性背景 `#F3F4F6` 系、统一间距刻度 4/8/12/16/24dp、统一圆角常量、三级字号。
- 屏幕与组件禁止裸 `Color(0x...)`、裸 `dp` 间距与散落 `RoundedCornerShape`；状态色只用于电量/告警语义，不参与装饰。
- 克制配色、共享半透明材质＋细边框、图标不用统一白底；与纸飞机工作台保持同一种秩序感，而非照搬其全屏 Canvas 布局（两者形态不同）。
- 禁止引入 `androidx.compose.material:material-icons-extended`（35.7 MB AAR / 87.5 MB runtime jar，实际仅用 60 余图标）。使用 `material-icons-core` + 自定义 `VectorDrawable`。
- 新增依赖须先评估传递依赖与 dex 增量；改完用 debug/release 双包做体积 A/B，并跑体积守卫。
- 视觉/交互改动必须在真机连续观察至少 3 个周期，确认无闪烁、不吞手势、无回弹跳变。
