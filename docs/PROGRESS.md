# HyperIcon 开发进度与变更日志 (docs/PROGRESS.md)

> 严格遵循 `docs/SPEC.md` 的分阶段施工纪律：小步推进、每阶段通过 Gradle 编译验证后更新本日志并提交 Git。

---

## 阶段总览（V1）

- [x] **阶段 0**：文档固化、Git 初始化与 Android 工程骨架
- [x] **阶段 1**：数据层与 Root 同步底座（双通道应用列表、`config.json`、`libsu` 原子同步与 SELinux 修复、冷启动懒清理、兜底重启）
- [ ] **阶段 2**：极简白灰风 UI、Compose Canvas 手势裁剪器、设置/环境体检/SAF ZIP 备份还原/日志预览
- [ ] **阶段 3**：LSPosed Hook 与原地无感刷新（前置条件：补全 `docs/hook_targets.md`）
- [ ] **阶段 4**：真机联调与 `docs/ACCEPTANCE.md` 五线全项验收（通过后打 V1 Tag）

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
