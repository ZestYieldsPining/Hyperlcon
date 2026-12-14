# HyperIcon 开发进度与变更日志 (docs/PROGRESS.md)

> 严格遵循 `docs/SPEC.md` 的分阶段施工纪律：小步推进、每阶段通过 Gradle 编译验证后更新本日志并提交 Git。

---

## 阶段总览（V1）

- [x] **阶段 0**：文档固化、Git 初始化与 Android 工程骨架
- [x] **阶段 1**：数据层与 Root 同步底座（双通道应用列表、`config.json`、`libsu` 原子同步与 SELinux 修复、冷启动懒清理、兜底重启）
- [x] **阶段 2**：极简白灰风 UI、Compose Canvas 手势裁剪器、设置/环境体检/SAF ZIP 备份还原/日志预览
- [x] **阶段 3**：架构勘测与路线 A 落地（纯 KernelSU Root + 原生主题覆写目录 + `ACTION_THEME_CHANGED` 无感重载 + 本地私有仓库）
- [x] **阶段 4**：真机联调与 `docs/ACCEPTANCE.md` 五线全项验收（通过并打 `v1.0.0` Tag）

## 阶段总览（V2 真·原生华容网格大图标）

- [x] **V2-1**：反编译 `MIUIThemeManager.apk` 并完成真机 `com.example.refsnap` `2x1` 原地变形探针实测（淘汰会产生重复图标与无开合动画的 `AppWidget` 替身方案）
- [x] **V2-2**：数据与协议落地（Schema v3、私有仓库 `1x1` 与多画幅分离、`LargeIconBridgeCli` + `LargeIconSync` 读写 `runtime_largeicon.config` 与 `transform_config.xml` 并触发桌面原地重排）
- [x] **V2-3**：极简白灰风 UI 升级（移除全部微件冗余代码、裁剪页四画幅切换器、列表页可点击尺寸胶囊一键原地变身、设置页原生大图标引擎体检）
- [x] **V2-4**：JVM 单元测试全绿、文档同步与 `v2.0.0` APK 构建签名校验完成（待真机全量实测签收）

---

## 变更记录

### 阶段 0（2026-12-13）— 文档固化与工程骨架
- **已完成**：
  - 初始化 Git 仓库（`main` 分支）与 `.gitignore`。
  - 固化 `docs/SPEC.md`、`docs/ACCEPTANCE.md`、`docs/PROGRESS.md` 以及 `docs/hook_targets.md`（PENDING 模板）。
  - 生成固定本地调试签名 `app/signing/hypericon-debug.jks`（PKCS12，alias=`hypericon-debug`），确保重新安装不重置 KernelSU 与 LSPosed 授权。
  - 搭建 Gradle 9.6.0 + AGP 9.5.0（内置 Kotlin 2.2.10）+ KSP 2.3.15 工程骨架：
    - `com.hypericon.app`，`minSdk = 34`，`targetSdk = 35`，`compileSdk = 37`。
    - 接入 Jetpack Compose BOM `2026.02.01`（Material 3）、`kotlinx-serialization-json:1.8.1`、YukiHookAPI `1.3.1`（`api` + `ksp-xposed` + `de.robv.android.xposed:api:82`）、DexKit `2.3.1`、`libsu:core:6.0.0`。
  - 创建基础清单与资源：`xposedscope` 严格限定为 `com.miui.home`，零后台服务、零 `WorkManager`、零静态系统广播、零电池优化豁免申请。
  - 建立 `HyperIconApp`、`MainActivity`（极简白灰风阶段 0 占位界面）、`HookEntry`（默认关闭 `debugLog`，仅挂载 `com.miui.home` 空壳）及目录占位 `data/`、`root/`、`backup/`。
  - 生成基础入口元数据：`app/src/main/assets/xposed_init`（`com.hypericon.app.hook.HookEntry_YukiHookXposedInit`）与 `app/src/main/resources/META-INF/yukihookapi_init`（`com.hypericon.app.hook.HookEntry`），已纳入 Git 跟踪以确保全新检出首次构建即可打入 APK。
- **验证结果**：
  - `.\gradlew.bat assembleDebug --no-daemon` 构建成功（`BUILD SUCCESSFUL`），产物为 `app/build/outputs/apk/debug/app-debug.apk`。
  - `apksigner verify --print-certs` 校验通过：签名主体 `CN=HyperIcon Debug, OU=Dev, O=HyperIcon, L=Local, ST=Local, C=CN`，SHA-256 `814f8c8c68756be2bf389cf19af57cf266ecb06a5b059e4330be3c8d882ea21d`。
  - APK 包内确认包含 `assets/xposed_init`（`com.hypericon.app.hook.HookEntry_YukiHookXposedInit`）与 `META-INF/yukihookapi_init`（`com.hypericon.app.hook.HookEntry`）。

### 阶段 1（2026-12-13）— 数据层与 Root 同步底座
- **已完成**：
  - 依赖与清单：接入 `kotlinx-coroutines-android:1.10.2` 与 `junit:4.13.2`；在 `AndroidManifest.xml` 中声明 `QUERY_ALL_PACKAGES`（保持零后台服务、零 `WorkManager`、零静态广播、零电池优化豁免）。
  - 协议与序列化（`data/`）：
    - `HyperIconProtocol.kt`：统一私有目录常量、`{pkg}_{userId}_{spanX}x{spanY}.png` 前向兼容命名与从右向左安全解析、包名防注入校验、定向广播 Action/Extra 协议。
    - `HyperIconConfig.kt`：`HyperIconConfig`、`CustomIconEntry`、`CircuitBreakerState`、`DexKitCacheSummary` 及安全容错编解码器 `HyperIconJson`。
    - `InstalledAppInfo.kt`：`InstalledAppInfo`、`DynamicIconPackages`、`DualChannelLoadResult`。
  - 双通道应用读取与冷启动懒清理（`data/`）：
    - `AppListRepository.kt`：主空间（`userId=0`，`LauncherApps`）+ 双开空间（`userId=999`，`pm list packages --user 999`）并复用主空间标签与属性。
    - `OrphanCleanupManager.kt`：仅在冷启动手动比对时清理已卸载应用的孤儿 PNG 与配置；主列表为空时自动跳过，双开通道失败时保护 `userId=999` 条目，无孤儿时零 Root 写入。
  - Root 同步与刷新（`root/`）：
    - `PngValidator.kt`：PNG 魔数、`IHDR` 尺寸、chunk 结构至 `IEND` 完整性校验、4 MiB 上限及 `BitmapFactory` 解码复核。
    - `RootShellClient.kt`：`LibsuRootShellClient` 惰性初始化封装。
    - `MiuiHomeStorageSync.kt`：临时文件中转 + `mv -f` 原子写入至 `/data/user/0/com.miui.home/files/custom_icons/`，每次写删后自动执行 `chown -R`、`chmod 755/644`、`restorecon -R`；支持预览缓存二进制安全同步、熔断器状态读写与重置、DexKit 缓存摘要与模块日志读写。
    - `LauncherRefreshController.kt`：发送限定 `com.miui.home` 包名的定向刷新广播；提供兜底重启桌面（严格路径守卫仅清缓存目录并 `am force-stop com.miui.home`，严禁 `pm clear` 与触碰 `launcher*.db`）。
  - JVM 单元测试（`app/src/test/java/com/hypericon/app/`）：`HyperIconProtocolTest`、`HyperIconConfigTest`、`AppListMergeAndOrphanCleanupTest`、`PngValidatorTest`、`MiuiHomeStorageSyncAndRefreshTest`。
- **验证结果**：
  - `.\gradlew.bat testDebugUnitTest --no-daemon` 通过：5 个测试类共 21 项单元测试全部通过（0 失败 / 0 错误 / 0 跳过）。
  - `.\gradlew.bat assembleDebug --no-daemon` 构建成功（`BUILD SUCCESSFUL`）。
  - 已确认 `HookEntry.kt` 未修改，V2 功能未提前介入。

### 阶段 2（2026-12-13）— 极简白灰风 UI、原生手势裁剪器与 SAF 备份还原
- **已完成**：
  - 依赖扩展：接入 `androidx.compose.material:material-icons-core`（BOM 托管）与 `androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0`。
  - Root 批量备份/还原扩展（`root/MiuiHomeStorageSync.kt`）：新增 `exportAllToStagingDir` 与 `restoreFromStagingDir`，支持全量自定义图标及 `config.json` 原子导出与还原（含属主/权限/`restorecon -R` 修复）。
  - SAF ZIP 备份与还原（`backup/IconBackupManager.kt`）：`ZipBackupCodec` 与 `IconBackupManager`，内置 Zip Slip 路径校验、单文件与总解压体积上限（Zip Bomb 防护）、PNG 尺寸结构校验与 JSON 容错校验。
  - 原生 Compose Canvas 手势裁剪器（`ui/crop/`）：
    - `SquirclePath.kt`：澎湃 OS 4 超椭圆曲线数学建模（预览遮罩与导出烘焙共用同一 `Path`）。
    - `EdgeColorExtractor.kt`：自动提取图片边缘透明区域外圈主色（防白线 Logo 隐身）。
    - `IconCropRenderer.kt`：使用 `ImageDecoder`（`ALLOCATOR_SOFTWARE`）解码并基于 `PorterDuff.Mode.DST_IN` 抗锯齿烘焙 `512x512` 圆角透明四角 PNG。
    - `IconCropScreen.kt`：双指缩放/单指平移、「铺满画布 / 85% 安全留白」一键预设、圆角曲率微调滑块、5 种垫色切换（纯白/浅灰/深灰/深黑/自动边缘主色）、双开角标开关（默认开启）与原生动态图标轻提示条。
  - 主列表、设置排错与 ViewModel（`ui/`）：
    - `AppIconLoader.kt`：UI 进程内轻量缩略图缓存（原应用图标 + 已同步预览图标）。
    - `HyperIconViewModel.kt`：状态管理、冷启动懒清理单次触发、全局总开关切换、单应用替换/恢复、熔断重置、调试日志开关、SAF 导入导出与兜底重启。
    - `AppListScreen.kt`：苹果极简白灰风列表页（全局开关、搜索栏、4 筛选标签 `全部`/`已替换`/`双开`/`系统`、原小图→新大图对比、快捷恢复默认、熔断横幅与右上角兜底菜单）。
    - `SettingsScreen.kt`：环境体检卡（KernelSU / LSPosed / DexKit 缓存 / 熔断器）、SAF ZIP 备份还原、重启桌面兜底、详细调试日志开关（默认关闭）与日志刷新/一键复制/清空。
    - `MainActivity.kt` & `HyperIconTheme.kt`：串联 `PickVisualMedia`、`CreateDocument`/`OpenDocument` 与三页状态路由。
  - JVM 单元测试（`app/src/test/java/com/hypericon/app/`）：新增 `IconBackupManagerTest` 与 `CropMathAndEdgeColorTest`。
- **验证结果**：
  - `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` 通过：7 个测试类共 **27 项单元测试全部通过**（0 失败 / 0 错误 / 0 跳过），`app-debug.apk` 编译成功，自有源码零编译警告。
  - 已确认 `HookEntry.kt` 未修改，V2 多画幅 UI 未提前介入。

### 阶段 3（2026-12-13）— 真机勘测与路线 A（零 Hook 原生主题覆写）落地
- **真机勘测与探针验证**：
  - 反编译真机 `MiuiHome.apk`（`RELEASE-8.01.02.7654-260904-09111122-R`，`versionCode=801027654`）并检查运行进程内存映射：确认 `android:hasCode="false"`、无 `classes*.dex`、无 `libart.so`，桌面为纯 Rust + Flutter AOT 进程。
  - 通过 `com.example.refsnap` 完成三轮真机探针：验证 `/data/system/theme_magic/customized_icons/{packageName}.png`（`chmod 644` + `chcon u:object_r:theme_data_file:s0`）与 `am broadcast -a miui.intent.action.ACTION_THEME_CHANGED -p com.miui.home`（~200ms 内快速重载生效），实测替换后效果与圆角一致且清理还原成功。
- **已完成改造**：
  - 文档修订：更新 `docs/hook_targets.md`、`docs/SPEC.md`（V1.1 路线 A）与 `docs/ACCEPTANCE.md`。
  - 依赖瘦身：移除 KSP、YukiHookAPI、Xposed API、DexKit、Xposed 清单元数据、`HookEntry.kt`、`assets/xposed_init` 与 `META-INF/yukihookapi_init`。
  - 本地仓库与协议（`data/`）：新增 `IconVaultStore.kt`（`files/hypericon_vault/` 持久化全量自定义 PNG、v2 `config.json` 与诊断日志），更新 `HyperIconProtocol.kt`、`HyperIconConfig.kt`、`InstalledAppInfo.kt`、`AppListRepository.kt` 与 `OrphanCleanupManager.kt`。
  - 主题覆写与备份（`root/` & `backup/`）：新增 `ThemeIconSync.kt`（原子同步、精确删图、无 `chown` 与无通配符删除），更新 `LauncherRefreshController.kt`（`ACTION_THEME_CHANGED` + 兜底 `am force-stop`）与 `IconBackupManager.kt`（基于私有仓库导出/导入并兼容旧命名）。
  - UI 与测试（`ui/` & `test/`）：更新 `HyperIconViewModel.kt`、`AppListScreen.kt`、`IconCropScreen.kt`、`SettingsScreen.kt`、`MainActivity.kt`（新增切主题后一键「重新应用全部图标」、圆角曲率持久化、双开提示条与路线 A 体检卡）；更新 `ThemeIconSyncAndRefreshTest` 等单元测试。
- **验证结果**：
  - `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` 通过：7 个测试类共 **26 项单元测试全部通过**（0 失败 / 0 错误 / 0 跳过），`app-debug.apk` 构建成功，零编译警告。
  - `apksigner verify --print-certs` 校验通过（`CN=HyperIcon Debug`，SHA-256 `814f8c8c68756be2bf389cf19af57cf266ecb06a5b059e4330be3c8d882ea21d`）。
  - `adb install -r app\build\outputs\apk\debug\app-debug.apk` 已成功安装至测试真机（`Success`）。

### 阶段 4（2026-12-13）— 五线真机验收与 v1.0.0 封板
- **已完成**：
  - 版本号升至 `1.0.0`（`versionCode = 1`，保留固定调试签名）。
  - 完成 `2605EPN8EC`（`OS4.0.0.20.XAFCNXM` / Android 17 / `com.miui.home` `801027654` / KernelSU `3.3.0`）真机实测与 ADB 指标采集：
    - 验证生效文件 `/data/system/theme_magic/customized_icons/com.example.refsnap.png`（274,150 字节、`644`、`u:object_r:theme_data_file:s0`）与私有仓库字节级一致。
    - 验证 `NOT_IN_BATTERY_WHITELIST`、无后台 `Service`/`Job`/`Alarm`、`u0a312` 后台唤醒为 `0`、默认无 `diagnostic.log` 写入。
  - 签收 `docs/ACCEPTANCE.md` V1 五线全项验收清单。
- **验证结果**：
  - 最终发布构建 `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` 通过（7 个测试类共 26 项单元测试全部通过，零警告）。
  - `apksigner verify --print-certs` 通过，已 `adb install -r` 安装至真机并打附注 Git Tag `v1.0.0`。

### V2.0 架构重构（2026-12-14）— 真·原生本体大图标通路落地（移除 AppWidget 替身）
- **实机对比与破局**：
  - 此前微件 (`AppWidget`) 方案经真机实测存在两项体验短板：桌面保留重复应用本体、HyperOS 4 延迟/拦截小部件刷新且缺少原生开合动画与通知角标。
  - 通过拉取反编译真机 `MIUIThemeManager.apk`，提取 `ApplyLargeIconTask`、`LargeIconRuntimeManager` 与 `LargeIconsHelper` 完整协议，并以 `BigIconProbe` 对 `com.example.refsnap` 实测确认：`changeLargeIcon` + `convertIconSize` 可让真机桌面本体直接原地变为 `2x1` 自定义高清图标，无重复图标、保留原生动画与角标。
- **已完成改造**：
  - 彻底移除 `widget/` 包、`WidgetSpanResolverTest`、微件 XML/布局资源及清单元数据，恢复 **0 `<service>`、0 `<receiver>`、0 电池优化豁免**。
  - 协议与 Root 引擎（`data/` & `root/`）：Schema v3 清理微件绑定；新增 `LargeIconBridgeCli.java`（含 ProGuard keep 规则）与 `LargeIconSync.kt`，实现 `/data/system/theme/large_icons/0/apps/{mode}/` 分目录读写、`runtime_largeicon.config` 保留非 HyperIcon 条目增量合并、`enableIconMask=false` 配置、SELinux 上下文修复及原地变形/恢复调用。
  - UI 与单测（`ui/` & `test/`）：列表页改为可点击尺寸胶囊（`1×1`/`2×1`/`1×2`/`2×2`），已裁剪尺寸支持一键原地切换；新增 `LargeIconSyncTest.kt`，更新 `HyperIconConfigTest`、`IconBackupManagerTest` 与 `AppListMergeAndOrphanCleanupTest`。

### V2.0-r2 体验升级（2026-12-14）— 换图与华容解耦 + 官方比例自适应大图标
- **已完成**：
  - 协议与 Schema v4：将 `2×1` / `1×2` / `2×2` 导出分辨率对齐 `MIUIThemeManager` 官方 2× 比例（`880×320`、`372×880`、`880×880`），新增 `CustomIconEntry.customImageSpans` 区分用户自定义贴图与自动自适应大图标，无缝迁移旧版配置。
  - 自适应构图与原生遮罩：新增 `EdgeColorExtractor.analyzeBorderColor` 边缘均匀度分析与 `AdaptiveLargeIconGenerator`（支持 `AdaptiveIconDrawable` 前后分层扩展、纯色底柔和融边扩展、复杂底模糊氛围衬底，杜绝中心图标拉伸与生硬内框）；`transform_config.xml` 启用 `enableIconMask` 原生系统圆角贴合。
  - 交互解耦（`AppListScreen` & `HyperIconViewModel` & `IconCropScreen`）：每行应用直接常驻 `1×1 / 2×1 / 1×2 / 2×2` 华容切换胶囊与独立「换图 / 还原」按钮，支持零换图原地改尺寸与单尺寸独立换图。
