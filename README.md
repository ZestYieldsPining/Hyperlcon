# HyperIcon

面向 **Xiaomi HyperOS 4** 的单应用自定义图标工具（纯 KernelSU Root + 原生主题覆写，**零 LSPosed/Hook 依赖**、**零后台功耗**）。

A lightweight, zero-hook custom app icon manager for **Xiaomi HyperOS 4** powered by KernelSU Root and MIUI/HyperOS native theme override.

---

## 为什么不需要 LSPosed？

在真机实测 `HyperOS 4`（`com.miui.home` `8.01.02.7654` / `OS4.0.0.20.XAFCNXM`）时确认：HyperOS 4 系统桌面已迁移至 `android:hasCode="false"` 的 **纯 Rust + Flutter AOT** 原生架构，进程内不再加载 `libart.so`。

因此 `HyperIcon` 采用实机验证通过的 **零 Hook 原生主题覆写方案（路线 A）**：
1. 在应用私有仓库 `files/hypericon_vault/` 持久化保存全部 `512×512` 裁剪图标与 `config.json`；
2. 通过 KernelSU Root（`libsu`）原子写入 `/data/system/theme_magic/customized_icons/{packageName}.png`，并修正权限（`644`）与 SELinux 上下文（`u:object_r:theme_data_file:s0`）；
3. 定向发送 `miui.intent.action.ACTION_THEME_CHANGED` 至 `com.miui.home`，触发系统桌面约 200ms 快速重载并全链路生效（主屏、文件夹、应用抽屉、最近任务顶部图标、深色模式自动压暗）。

---

## 核心特性

- **极简白灰风 UI（Material 3 / Compose）**：纯白画布、浅灰卡片、搜索与 4 项快速筛选（`全部` / `已替换` / `含双开` / `系统`）、原小图 → 新大图对比与一键恢复默认。
- **Compose Canvas 原生手势裁剪器**：
  - 系统相册选图（`PickVisualMedia`），双指缩放 + 单指拖拽定位；
  - 实时叠加 HyperOS 4 超椭圆（Squircle）遮罩，提供「铺满画布 / 85% 安全留白」预设与圆角曲率微调滑块；
  - `512×512` 32bpp ARGB PNG 抗锯齿圆角烘焙（`PorterDuff.Mode.DST_IN`），彻底杜绝白边与锯齿；
  - 5 种透明底填色：纯白 / 浅灰 / 深灰 / 深黑 / **自动提取图片边缘主色**（防止白色线条 Logo 隐身）。
- **全局总开关与切主题一键恢复**：
  - 全局「启用 / 暂停」开关：暂停时保留私有仓库所有图片，仅清理生效目录即可临时切回原生图标；
  - 切换小米主题后，点击「重新应用全部图标」即可 1 秒从私有仓库恢复全部自定义图标。
- **SAF 一键 ZIP 备份与还原**：导出/导入全量 PNG 与 `config.json`，内置 Zip Slip 路径校验、Zip Bomb 限制与 PNG 结构校验。
- **严格零后台功耗**：无后台 `Service`、无 `WorkManager`、无静态广播、不申请电池优化豁免；冷启动时惰性清理已卸载应用残留；默认关闭详细诊断日志，零高频磁盘写入。

---

## 环境要求与已知边界

- **系统要求**：Xiaomi HyperOS 4（`minSdk = 34`，已在 `OS4.0.0.20.XAFCNXM` / `com.miui.home` `801027654` 真机验证）。
- **Root 权限**：KernelSU（无需安装 LSPosed）。
- **已知边界**：
  1. **双开分身**：系统原生主题目录按 `{packageName}.png` 匹配，主空间与双开分身将同步使用同一个自定义图标，且无法在无 Native Hook 的情况下隐藏双开右下角角标（界面会识别并提示「含双开」）。
  2. **原生动态图标**：日历、时钟、天气等动态图标替换后会显示为静态图，点击「恢复默认」即可还原动态效果。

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
- [HyperOS 4 桌面真机勘测与路线 A 协议 (docs/hook_targets.md)](docs/hook_targets.md)
- [V1 五线真机验收清单 (docs/ACCEPTANCE.md)](docs/ACCEPTANCE.md)
- [开发进度与变更日志 (docs/PROGRESS.md)](docs/PROGRESS.md)

## License

本项目基于 [MIT License](LICENSE) 开源。
