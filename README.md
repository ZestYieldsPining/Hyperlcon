# HyperIcon

面向 **Xiaomi HyperOS 4** 的单应用自定义图标与 **华容网格（多尺寸图标）** 工具（纯 KernelSU Root + 原生主题覆写 + 零后台静态微件，**零 LSPosed/Hook 依赖**、**零后台功耗**）。

A lightweight, zero-hook custom app icon & Huaron Grid (`1x1 / 2x1 / 1x2 / 2x2`) manager for **Xiaomi HyperOS 4** powered by KernelSU Root and zero-background static AppWidgets.

---

## 为什么不需要 LSPosed？

在真机实测 `HyperOS 4`（`com.miui.home` `8.01.02.7654` / `OS4.0.0.20.XAFCNXM`）时确认：HyperOS 4 系统桌面已迁移至 `android:hasCode="false"` 的 **纯 Rust + Flutter AOT** 原生架构，进程内不再加载 `libart.so`。

因此 `HyperIcon` v2.0 采用 **双轨互补架构**：
1. **轨道 A（1×1 全局换标，v1.0.0 基线）**：本地私有仓库持久化 + KernelSU Root 原子写入 `/data/system/theme_magic/customized_icons/{packageName}.png`（`644` + `u:object_r:theme_data_file:s0`）+ `ACTION_THEME_CHANGED` 定向广播，~200ms 完成全链路无感刷新（主屏、文件夹、抽屉、最近任务图标与深色模式压暗）。
2. **轨道 W（华容网格 1×1 / 2×1 / 1×2 / 2×2，v2.0 新增）**：基于零后台静态 `AppWidget`（`updatePeriodMillis="0"`）与 HyperOS 4 原生拖拽缩放框，裁剪后一键添加到桌面，长按拖动手柄即可在 4 种尺寸间自由变形并自动切换对应裁剪图，点击直接由系统拉起主空间应用（**零后台服务、零点击唤醒**）。

---

## 核心特性

- **极简白灰风 UI（Material 3 / Compose）**：纯白画布、浅灰卡片、搜索与 4 项快速筛选（`全部` / `已替换` / `含双开` / `系统`）、原小图 → 新大图对比、画幅徽章、「+ 华容上桌」与一键恢复默认。
- **四画幅原生手势裁剪器**：
  - 顶部一键切换 **`1:1` / `2:1` / `1:2` / `2:2`** 画幅，分别导出 `512×512`、`1024×512`、`512×1024`、`1024×1024` 32bpp ARGB PNG；
  - 实时叠加 HyperOS 4 等角超椭圆（Squircle）遮罩，支持双指缩放、单指拖拽、「铺满画布 / 85% 安全留白」预设与圆角曲率微调；
  - 5 种透明底填色：纯白 / 浅灰 / 深灰 / 深黑 / **自动提取图片边缘主色**（防止白色线条 Logo 隐身）。
- **零后台华容网格静态组件**：
  - 默认纯图标无字显示，支持按组件开启「显示应用名称」；
  - 支持在桌面长按拖动手柄自由切换 `1×1`、`2×1`、`1×2`、`2×2` 并热切换对应高清裁剪图；
  - 长按组件支持「重新配置」随时更换绑定应用或文字显示开关。
- **全局总开关与切主题一键恢复**：
  - 全局「启用 / 暂停」开关同步控制 `1×1` 原生覆写与全部华容组件；
  - 切换小米主题后，点击「重新应用全部图标」即可 1 秒从私有仓库恢复全部自定义图标。
- **SAF 一键 ZIP 备份与还原**：导出/导入全量多画幅 PNG 与 `config.json`，还原时保护本机桌面组件绑定不被覆盖，仅同步 `1×1` 至系统主题目录。
- **严格零后台功耗**：无后台 `Service`、无 `WorkManager`、无定时轮询、不申请电池优化豁免；冷启动惰性清理残留；默认关闭详细诊断日志。

---

## 环境要求与已知边界

- **系统要求**：Xiaomi HyperOS 4（`minSdk = 34`，已在 `OS4.0.0.20.XAFCNXM` / `com.miui.home` `801027654` 真机验证）。
- **Root 权限**：KernelSU（无需安装 LSPosed）。
- **已知边界**：
  1. **双开分身**：系统原生主题目录按 `{packageName}.png` 匹配，主空间与双开分身同步使用 `1×1` 自定义图标（界面标识「含双开」）；华容网格桌面组件专用于直启主空间应用。
  2. **原生动态图标**：日历、时钟、天气等动态图标替换 `1×1` 后会显示为静态图，点击「恢复默认」即可还原动态效果。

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
- [HyperOS 4 桌面真机勘测与路线 A / W 协议 (docs/hook_targets.md)](docs/hook_targets.md)
- [五线真机验收清单 (docs/ACCEPTANCE.md)](docs/ACCEPTANCE.md)
- [开发进度与变更日志 (docs/PROGRESS.md)](docs/PROGRESS.md)

## License

本项目基于 [MIT License](LICENSE) 开源。
