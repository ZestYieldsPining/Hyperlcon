# HyperIcon 项目架构与需求规格书 (docs/SPEC.md)

> **文档状态**：V2.0（路线 A `1x1` 原生覆写 + 路线 B 真·原生本体大图标 `large_icons` 双轨架构）  
> **适用对象**：AI 编程代理（Antigravity）与项目维护者  
> **核心原则**：本文档与 `docs/hook_targets.md` 共同构成最高开发规范；任何实现均不得违背本文档的架构边界、功耗红线与施工纪律。

---

## 1. 项目定位与工程基线

- **产品定位**：面向 Xiaomi HyperOS 4 的单应用自定义图标与华容网格多尺寸原生图标工具，交互体验对标 vivo OriginOS 7（V1 实现 `1x1` 单应用独立换标、全局开关、切主题恢复与 ZIP 备份还原；V2 扩展 `1x1`/`2x1`/`1x2`/`2x2` 多画幅裁剪与桌面应用本体原地无重复变形）。
- **工程形态**：纯配置与 Root 同步单 APK（**零 Xposed/LSPosed 依赖、零常驻 Hook、零微件替身、零后台常驻进程**）。
- **架构演进说明（经真机勘测与探针实证）**：
  - 真机实测 HyperOS 4 系统桌面 `com.miui.home`（`8.01.02.7654`）采用纯 Rust + Flutter AOT 原生架构。
  - **轨道 A（V1，1×1 主流程）**：本地私有仓库持久化 + KernelSU Root 原子写入 `/data/system/theme_magic/customized_icons/{packageName}.png` + `ACTION_THEME_CHANGED` ~200ms 刷新。
  - **轨道 B（V2，2×1 / 1×2 / 2×2 原生本体大图标）**：KernelSU Root 增量维护 `/data/system/theme/large_icons/0/apps/{mode}/runtime_largeicon.config` 与高分贴图，并通过 `LargeIconBridgeCli` 经 Binder 调用 `MamlProvider.changeLargeIcon` 与 `IconSizeProvider.convertIconSize`，由 `com.miui.home` 自身完成本体图标原地变形、格子自动挤占与布局持久化。
- **应用信息与签名基线**：
  - 应用名称：`HyperIcon`
  - 应用包名：`com.hypericon.app`
  - 最低系统：`minSdk = 34`（Android 14，专攻澎湃 OS 4）
  - 签名策略：固定本地调试签名（`app/signing/hypericon-debug.jks`），防止重新安装后 KernelSU Root 授权被重置。

---

## 2. 技术栈约束

- **语言与界面**：Kotlin + Jetpack Compose（Material 3）
- **Root 通信**：`com.github.topjohnwu.libsu:core`
- **选图与裁剪**：系统 Photo Picker (`PickVisualMedia`) + Compose Canvas 原生手势裁剪器（禁止引入重型第三方裁剪库）
- **持久化与序列化**：`kotlinx.serialization` + App 私有仓库直读直写

---

## 3. 核心架构与数据通路（双轨原生架构）

### 3.1 本地私有仓库（持久化与防主题冲刷底座）
- **仓库目录**：`{app.filesDir}/hypericon_vault/`
- **文件命名规范**（V1 + V2 统一）：
  - 主图文件：`{packageName}_{spanX}x{spanY}.png`
    - `1x1`：`512×512` PNG（轨道 A 主流程）
    - `2x1`：`880×320` PNG（轨道 B 原生大图标，对齐 HyperOS 4 `icon_mask_2x1` 官方 `440×160` 比例）
    - `1x2`：`372×880` PNG（轨道 B 原生大图标，对齐 `icon_mask_1x2` 官方 `186×440` 比例）
    - `2x2`：`880×880` PNG（轨道 B 原生大图标，对齐 `icon_mask_2x2` 官方 `440×440` 比例）
  - 配置文件：`config.json`（Schema V4，记录 `globalEnabled`、`verboseDiagnosticLog`、`defaultCurvature` 及每个 `packageName` 的 `activeSpan`、`availableSpans`、`customImageSpans`、背景垫色、曲率与更新时间）
  - 诊断日志：`diagnostic.log`（仅在错误或显式开启详细诊断日志时记录）

### 3.2 轨道 A：1×1 原生主题目录直写协议
- **目标根目录**：`/data/system/theme_magic/customized_icons/`
- **生效命名**：`{packageName}.png`（严格仅由 `resolveActive1x1ThemeFiles` 提供 `1x1` 贴图，严禁写入非方形大图）
- **权限与刷新**：`chmod 644` + `chcon u:object_r:theme_data_file:s0`（禁用 `chown` 与通配符 `rm`）；通过 `am broadcast -a miui.intent.action.ACTION_THEME_CHANGED -p com.miui.home` ~200ms 刷新；兜底仅支持 `am force-stop com.miui.home`。

### 3.3 轨道 B：V2 真·原生本体大图标 (`large_icons`) 通路
- **写入布局**（`mode = desktop | drawer`，通过 `supportLargeIcon` 免 Root 探测）：
  - `/data/system/theme/large_icons/0/apps/{mode}/{packageName}/{span}/res/drawable-xxhdpi/{packageName}.png`
  - `/data/system/theme/large_icons/0/apps/{mode}/{packageName}/transform_config.xml`（默认 `enableIconMask="true"` 由澎湃原生大图标遮罩裁剪，若需自控圆角可在 `LargeIconSync.ENABLE_SYSTEM_ICON_MASK` 切换）
  - `/data/system/theme/large_icons/0/apps/{mode}/runtime_largeicon.config`（只读改合并写入，严格保留非 HyperIcon 条目）
  - 权限与安全上下文：目录 `755`，文件 `644`，`chcon -R u:object_r:theme_data_file:s0`（禁止 `chown`）。
- **无图直接改尺寸（自适应大图标生成）**：
  - `AdaptiveLargeIconGenerator` 优先读取用户自定义 `1×1` 贴图或目标应用 `AdaptiveIconDrawable` 前景/背景分层渲染；对旧版单层图标分析边缘色彩纯度，纯色底自动羽化融边扩充，复杂多色底自动生成柔和氛围衬底，保持中心 Logo 零拉伸。
- **原地变形触发（`LargeIconBridgeCli`）**：
  - 以 KernelSU Root 运行 `CLASSPATH=<base.apk> app_process /system/bin com.hypericon.app.root.LargeIconBridgeCli` 调用 `maml_provider.changeLargeIcon` 与 `bigicon.iconsize.convertIconSize`（带 `relativePackageList`）。
  - 缩回 `1x1` 或恢复默认时，清理对应 `{packageName}` 子目录并从 `runtime_largeicon.config` 摘除该包后，调用 `convertIconSize(iconSize="1x1", isDefault=true, productId="default")`。

---

## 4. 功能与 UI 规格（极简白灰风）

- **视觉基调**：纯白画布 (`#FFFFFF`)、极浅灰卡片与输入框 (`#F5F5F7`)、细腻分割线 (`#E5E5EA`)、无厚重投影。
- **主界面（应用列表页）**：
  - 全局「启用 / 暂停」开关：联动控制 1×1 原生覆写与所有 2×1/1×2/2×2 大图标（暂停时缩回原生 1×1 并保留仓库全尺寸图片）。
  - 右上角菜单：切主题一键恢复（「重新应用全部图标」含大图标）、刷新桌面生效、设置/备份/排错、兜底强行重启桌面。
  - **换图与华容改尺寸双功能独立解耦**：
    - 每一个应用行常驻展示四联尺寸胶囊（`1×1`、`2×1`、`1×2`、`2×2`），**无需先换图即可一键将任意应用切换为对应华容尺寸**（自动从应用原图标或自定义 `1×1` 图标自适应构图）；带有用户独立上传图片的尺寸显示绿色圆点标记；
    - 右侧常驻独立「换图」按钮触发选图裁剪，已修改应用（换图或改尺寸）显示「还原」按钮。
- **四画幅手势裁剪页**：
  - 顶部 `1:1 / 2:1 / 1:2 / 2:2` 分段切换条（带已保存绿点提示）与居中限高多比例画布；
  - 等角矩形超椭圆预览与 `DST_IN` 抗锯齿透明四角烘焙，支持双指缩放、单指平移、「铺满 / 85% 留白」、曲率滑块及 5 种垫色（含自动边缘主色）；
  - 双开提示：1×1 主空间与双开同步换标；2×1/1×2/2×2 应用于主空间桌面本体图标。
- **设置、备份与排错页**：
  - 环境体检卡实时显示 KernelSU Root、`MiuiHome` 版本、`customized_icons` 目录与上下文、以及**原生大图标引擎状态（桌面/抽屉模式 + 生效数）**；
  - SAF `.zip` 一键导出/导入全尺寸 PNG 与 `config.json` 并双轨同步生效；默认静默零磁盘日志。

---

## 5. 性能、功耗与稳定性红线（最高优先级）

1. **绝对零后台**：`AndroidManifest.xml` 仅含单个 `MainActivity`，**0 `<service>`、0 `<receiver>`、0 `WorkManager`、0 定时唤醒、0 电池优化豁免**。
2. **零额外桌面渲染功耗**：所有图标（无论 `1×1` 还是 `2×1/1×2/2×2`）均由 `com.miui.home` 原生图标管线绘制，保留原生开合动画、深色压暗与角标，桌面滑屏零额外 CPU/GC 开销。
3. **严禁触碰 `launcher*.db` 或执行 `pm clear com.miui.home`**；严禁在系统目录使用通配符删除。

---

## 6. 项目目录结构

    HyperIcon/
      docs/
        SPEC.md                # 本规格书（最高约束）
        hook_targets.md        # 真机 MiuiHome / MIUIThemeManager 勘测与协议实证
        ACCEPTANCE.md          # 五线真机验收清单
        PROGRESS.md            # 阶段进度与变更日志
      app/src/main/java/com/hypericon/app/
        ui/                    # Compose 极简白灰风页面（列表、四画幅裁剪、设置、日志预览）
        data/                  # 双通道应用检测、私有仓库 IconVaultStore、config.json v3、懒清理
        root/                  # ThemeIconSync (1x1)、LargeIconSync & LargeIconBridgeCli (2x1/1x2/2x2)、PNG 校验、刷新控制
        backup/                # SAF ZIP 一键打包导出与还原（兼容多画幅与双轨恢复）
