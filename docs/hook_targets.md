# MiuiHome 真机架构勘测与图标覆写协议 (docs/hook_targets.md)

> **当前状态**：`VERIFIED (Route A Native Theme Override)`  
> **勘测依据**：对真机 `/product/priv-app/MiuiHome/MiuiHome.apk` 反编译（未启用 `--deobf`）+ 运行时进程内存映射 (`/proc/<pid>/maps`) + `logcat` 与真机 `com.example.refsnap` 三轮实证探针。

---

## 0. 目标 APK 与真机运行时实证

- **包名**：`com.miui.home`
- **`versionName`**：`RELEASE-8.01.02.7654-260904-09111122-R`
- **`versionCode`**：`801027654`
- **APK 路径**：`/product/priv-app/MiuiHome/MiuiHome.apk`
- **APK SHA-256**：`749E9C72E62171F19BB5DCEDE6F0F342D54770B22450556D76B6C08D5FE36D09`
- **SDK 级别**：`minSdk = 35`，`targetSdk = 36`
- **进程架构结论**：
  - `AndroidManifest.xml` 显式声明 `android:hasCode="false"`，`MiuiHome.apk` 内**无任何 `classes*.dex`**。
  - 声明共享库 `<uses-library android:name="hyperos.rustruntime.v5"/>`（`/system_ext/framework/hyperos.rustruntime.jar` 仅为 898 字节空壳）。
  - 实时 `/proc/<pid>/maps` 验证桌面进程由 `usap64` (`hyos_spawner`) 孵化，**未加载 `libart.so`**，完全运行于 Rust 系统运行时（`libhyper_os_*.dylib.so`、`libhyper_os_flutter.so`）+ Flutter AOT（`libapp.so` 29.3 MB）+ Rust Launcher 核心（`libapp_launcher.so` 16.2 MB）。
  - **结论**：LSPosed / YukiHookAPI / DexKit 无法挂载纯 Native/Flutter 的 `com.miui.home`；因此切换至经实机验证的 **路线 A（零 Hook 原生主题图标覆写通路）**。

---

## 1. 路线 A 原生图标覆写目录协议（实机验证通过）

- **生效根目录**：`/data/system/theme_magic/customized_icons/`
- **文件命名**：`{packageName}.png`（例如 `com.example.refsnap.png`）
- **文件规格**：`512×512` 32bpp ARGB PNG（透明四角，已烘焙澎湃超椭圆圆角）。
- **权限与 SELinux 上下文**（真机 KernelSU `u:r:ksu:s0` Enforcing 实测）：
  - 目录不存在时创建：`mkdir -p /data/system/theme_magic/customized_icons`、`chmod 775`、`chcon u:object_r:theme_data_file:s0`。
  - 文件写入流程：原子拷贝至同目录 `.tmp` 后 `mv -f` 覆盖目标文件名，随后执行：
    1. `chmod 644 /data/system/theme_magic/customized_icons/{packageName}.png`
    2. `chcon u:object_r:theme_data_file:s0 /data/system/theme_magic/customized_icons/{packageName}.png`
  - **禁止事项**：在 `u:r:ksu:s0` Enforcing 下 `chown 6101:6101` 会触发 `Permission denied`，且 `644` + `u:object_r:theme_data_file:s0` 已允许 `com.miui.home` 直接读取；严禁在目标目录执行通配符 `rm -f *.png`。

---

## 2. 桌面刷新与原生重载通路（实机三轮探针验证）

- **推荐主刷新通路**：
  ```sh
  am broadcast -a miui.intent.action.ACTION_THEME_CHANGED -p com.miui.home
  ```
  - **真机行为实证**：`com.miui.home` 内部的 `ThemeChangedReceiver` 收到该定向广播后，主动执行快速自重载（`logcat` 实测：`ThemeChangedReceiver: theme changed (action=miui.intent.action.ACTION_THEME_CHANGED), killing process to eliminate cross-isolate retaining chains`，系统约 200ms 自动拉起新桌面进程，图标即刻全链路刷新）。
- **已排除的备选广播**：
  - `android.intent.action.PACKAGE_CHANGED`：会触发 `ActivityManager` 强杀目标 App 进程，且未刷新 `customized_icons` 缓存。
  - `com.xiaomi.market.ACTION_HD_ICON_UPDATE`：仅被接收，未触发桌面重载图标。
- **兜底强刷通路**：
  - `am force-stop com.miui.home`（绝不调用 `pm clear com.miui.home`，绝不触碰 `/data/user_de/0/com.miui.home/databases/launcher*.db`）。

---

## 3. 路线 A 已知能力边界与持久化设计

1. **双开空间 (`userId = 999`)**：原生主题目录按 `{packageName}.png` 匹配，主空间与双开分身共享同一自定义图标，无法在不接入 Native Hook 的前提下隐藏双开角标。
2. **切主题恢复**：用户切换小米主题时，主题管理服务可能清理或覆盖 `/data/system/theme_magic/customized_icons/`。因此 `HyperIcon` 在自身私有目录 `files/hypericon_vault/` 持久化维护全量自定义 PNG 与 `config.json`，提供「重新应用全部图标」一键同步恢复。

---

## 4. V2 华容网格（真·原生本体大图标通路）二进制勘测与实机探针实证

通过拉取并反编译 `MIUIThemeManager.apk`（`ApplyLargeIconTask.java`、`LargeIconRuntimeManager.java`、`LargeIconsHelper.java`、`LargeIconConfigFile.java`、`ThemeDensityFallbackUtils.java`）并结合真机探针，完整破译了 HyperOS 4 系统桌面原生「超级图标 / 大图标」协议（**完全无需小部件替身、不修改 `launcher*.db`、无重复本体图标、保留原生非线性开合动画与真实通知角标**）：

### 4.1 目录与配置协议（`/data/system/theme/large_icons/`）
- **能力探测（免 Root）**：`ContentResolver.call(Uri.parse("content://com.miui.home.launcher.bigicon.iconsize"), "supportLargeIcon", null, null)` → `Bundle[{supportLargeIcon=true, launcherMode=desktop}]`（抽屉模式返回 `drawer`）。
- **根目录结构**（主用户 `0`、`mode = desktop | drawer`）：
  - 运行时索引：`/data/system/theme/large_icons/0/apps/{mode}/runtime_largeicon.config`（`packageName -> LargeIconElementRuntime` 紧凑 JSON 映射，读写时须先读再合并，严禁覆盖第三方或系统自带大图标条目）。
  - 遮罩控制：`/data/system/theme/large_icons/0/apps/{mode}/{packageName}/transform_config.xml`（`<TransformConfig><Config name="enableIconMask" value="false" /></TransformConfig>`）。
  - 高清贴图：`/data/system/theme/large_icons/0/apps/{mode}/{packageName}/{span}/res/drawable-xxhdpi/{packageName}.png`（其中 `{span}` 为 `2x1` / `1x2` / `2x2`）。
- **权限与 SELinux 上下文**：目录 `chmod 755`，文件 `chmod 644`，统一执行 `chcon -R u:object_r:theme_data_file:s0 /data/system/theme/large_icons`（不执行会被拒绝的 `chown`）。

### 4.2 原地无感变形与缓存刷新通路（真机 `com.example.refsnap` 实证通过）
- **双 Provider 协同调用**：通过 `LargeIconBridgeCli`（KernelSU Root 经 `app_process` 携带 `ArrayList<String>("relativePackageList")` 通过 AMS `getContentProviderExternal` 调用，规避 CLI `content call` 无法传 `ArrayList` 的限制）：
  1. `content://com.miui.home.launcher.bigicon.iconsize` → `getIconLocation`（校验目标不在文件夹或底栏、主屏有可放置位）；
  2. `content://com.miui.home.maml_provider` → `changeLargeIcon`（注入新鲜 `uuid`/`productId`，使 `BigIconCache` 即时失效重载新贴图）；
  3. `content://com.miui.home.launcher.bigicon.iconsize` → `convertIconSize`（`isDefault=false` 原地扩展为 `2x1`/`1x2`/`2x2`，恢复 `1x1` 时传 `iconSize="1x1", isDefault=true, productId="default"`）。
- **真机实测结果**：对 `com.example.refsnap` 写入 `2x1`（`1024×512`）探针图并调用上述协议后，`com.miui.home` 输出 `IconSizeProvider convert iconSize:2x1 result:Some(true)`，`refsnap` 本体在桌面直接原地变为 `2×1` 大图标且自动重排周围格子，无重复图标，重启/熄屏亮屏不回弹。
- **已知位置边界**：目标应用必须在桌面主屏（不在文件夹或底栏 Dock）且附近存在对应网格空位；若放置于文件夹或底栏，`getIconLocation` 将返回位置受限，界面会提示用户移出后重试。

### 4.3 已排除方案说明
- **桌面微件替身 (`AppWidget`) 方案已废弃并彻底移除**：静态 `AppWidget` 会在桌面留下重复本体、缺失原生非线性开合动画与角标，且 HyperOS 4 默认拦截 `MIUIOP(10017)`；经验证原生 `large_icons` 轨道体验与功耗全面优于微件方案。
