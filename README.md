# HyperIcon

面向 **Xiaomi HyperOS 4** 的单应用自定义图标与 **华容网格（多尺寸原生图标）** 工具（纯 KernelSU Root + 原生主题与大图标覆写，**零 LSPosed/Hook 依赖**、**零重复替身组件**、**零后台功耗**）。

A lightweight, zero-hook custom app icon & native multi-span (`1x1 / 2x1 / 1x2 / 2x2`) in-place resizer for **Xiaomi HyperOS 4** powered by KernelSU Root and MIUI/HyperOS native theme pipelines.

---

## 为什么不需要 LSPosed？

在真机实测 `HyperOS 4`（`com.miui.home` `8.01.02.7654` / `OS4.0.0.20.XAFCNXM`）时确认：HyperOS 4 系统桌面已迁移至 `android:hasCode="false"` 的 **纯 Rust + Flutter AOT** 原生架构，进程内不再加载 `libart.so`。

因此 `HyperIcon` v2.0 采用经真机探针实证的 **双轨原生架构**：
1. **轨道 A（1×1 全局换标，v1.0.0 基线）**：本地私有仓库持久化 + KernelSU Root 原子写入 `/data/system/theme_magic/customized_icons/{packageName}.png`（`644` + `u:object_r:theme_data_file:s0`）+ `ACTION_THEME_CHANGED` 定向广播，~200ms 完成全链路无感刷新。
2. **轨道 B（2×1 / 1×2 / 2×2 真·原生本体大图标，v2.0 新增）**：KernelSU Root 写入 `/data/system/theme/large_icons/0/apps/{mode}/` 贴图与 `runtime_largeicon.config`（合并写入、不覆盖第三方），并调用 `com.miui.home` 原生 `changeLargeIcon` 与 `convertIconSize`——**直接将桌面上的应用本体原地变为大图标并自动挤开周围格子，绝不留重复本体，完整保留系统开合动画与角标**。

---

## 核心特性

- **极简白灰风 UI（Material 3 / Compose）**：纯白画布、浅灰卡片、搜索与 4 项快速筛选（`全部` / `已修改` / `含双开` / `系统`）；**换图与华容改尺寸双功能独立解耦**——每行应用常驻 `1×1 / 2×1 / 1×2 / 2×2` 尺寸胶囊，**无需先换图即可一键原地切换大小**，右侧独立提供「换图 / 还原」按钮（带自定义贴图的尺寸旁显示小绿点）。
- **无边框自适应大图标引擎（告别画中框）**：
  - 自动对齐 HyperOS 4 官方 `icon_mask` 2× 比例（`880×320` / `372×880` / `880×880`）与系统原生 `enableIconMask` 裁剪；
  - `2×2` 全尺寸满铺并智能补全四角；`2×1` / `1×2` 支持 `AdaptiveIconDrawable` 分层全铺、渐变/纯色图标逐行/列边缘无缝延展，以及复杂图全铺裁切，中心 Logo 绝不拉伸。
- **四画幅原生手势裁剪器**：
  - 顶部一键切换 **`1:1` / `2:1` / `1:2` / `2:2`** 画幅，分别导出 `512×512`、`880×320`、`372×880`、`880×880` 32bpp ARGB PNG；
  - 实时叠加 HyperOS 4 超椭圆 / 原生大图标遮罩预览，支持双指缩放、单指拖拽、「铺满画布 / 85% 安全留白」预设与 `1:1` 圆角曲率微调；
  - 5 种透明底填色：纯白 / 浅灰 / 深灰 / 深黑 / **自动提取图片边缘主色**（防止白色线条 Logo 隐身）。
- **全局总开关与切主题一键恢复**：
  - 全局「启用 / 暂停」开关同步控制 `1×1` 原生覆写与全部 `2×1/1×2/2×2` 大图标；
  - 切换小米主题后，点击「重新应用全部图标」即可一键从私有仓库恢复全部尺寸的自定义图标。
- **SAF 一键 ZIP 备份与还原**：导出/导入全量多画幅 PNG 与 `config.json`，还原后双轨同步生效。
- **严格零后台功耗**：清单内仅 1 个 Activity，无后台 `Service`、无 `<receiver>`、无 `WorkManager`、不申请电池优化豁免；冷启动惰性清理残留；默认关闭详细诊断日志。

---

## 环境要求与已知边界

- **系统要求**：Xiaomi HyperOS 4（`minSdk = 34`，已在 `OS4.0.0.20.XAFCNXM` / `com.miui.home` `801027654` 真机验证）。
- **Root 权限**：KernelSU（无需安装 LSPosed）。
- **已知边界**：
  1. **双开分身**：系统原生主题目录按 `{packageName}.png` 匹配，主空间与双开分身同步使用 `1×1` 自定义图标（界面标识「含双开」）；`2×1 / 1×2 / 2×2` 原生大图标应用于主空间桌面本体。
  2. **原生动态图标**：日历、时钟、天气等动态图标替换后会显示为静态图，点击「恢复默认」即可还原动态效果。
  3. **桌面位置限制**：大图标原地变形要求目标应用位于桌面主屏（不能在文件夹或底栏 Dock）且周围存在相应空位。

---

## 本地编译

```bash
# 运行全部 JVM 单元测试并构建 Debug APK
./gradlew testDebugUnitTest assembleDebug
```

> **关于调试签名**：`app/signing/hypericon-debug.jks` 为本地公开调试签名，仅用于防止开发者重复编译安装时重置 KernelSU 授权。如分发正式 Release 包，请替换为您私密保管的自有签名。

---

## 项目文档

- [架构与需求规格书 (docs/SPEC.md)](docs/SPEC.md)
- [HyperOS 4 桌面真机勘测与双轨原生协议 (docs/hook_targets.md)](docs/hook_targets.md)
- [五线真机验收清单 (docs/ACCEPTANCE.md)](docs/ACCEPTANCE.md)
- [开发进度与变更日志 (docs/PROGRESS.md)](docs/PROGRESS.md)

## License

本项目基于 [MIT License](LICENSE) 开源。
