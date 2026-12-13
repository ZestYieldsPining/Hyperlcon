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

## 4. V2 华容网格（多尺寸自定义图标）二进制勘测实证

在对 `MiuiHome.apk`（`libapp.so`、`libapp_launcher.so`、`libnative_widget_sdk.so`、`AndroidManifest.xml`）进行进一步核查后，得出以下实证结论：

### 4.1 为什么不直写原生大图标 (`data/system/theme/large_icons`)
1. **配置与数据库强校验**：`libapp.so` 中原生大图标依赖 `runtime_largeicon.config`、`MamlIconsHelper`（`LargeIconModeRuntimeManager`）及 `ValidAppIconSizeShortcutMenu`，启动时 Rust 层 `libapp_launcher.so` 会执行 `check_big_icon_in_db` 校验。
2. **无拖拽缩放手柄 & 数据库红线**：普通单图标在无 `.so` 注入下不开放桌面拖拽缩放框；修改 `launcher*.db` 的 `favorites.spanX/spanY` 既违背不碰桌面数据库红线，也会被 `mark remove item from db span_x or span_y is invalid` 回退或清除。
3. **结论**：`/data/system/theme_magic/customized_icons/` 仅承载 **`1x1`（`512×512`）**，严禁写入 `2x1`/`1x2`/`2x2` 非方形贴图。

### 4.2 零后台静态 AppWidget 通路（路线 W）原生能力实证
1. **原生拖拽缩放框**：`libnative_widget_sdk.so` 与 `libapp.so` 完整支持标准 `AppWidgetProviderInfo` 的 `resizeMode="horizontal|vertical"`、`minResizeWidth/Height`、`maxResizeWidth/Height` 与 `WidgetResizeFrameManager` / `ResizeFrameController`，长按即可拖出桌面缩放手柄自由变形（`1x1` ↔ `2x1` ↔ `1x2` ↔ `2x2`）并回调 `onAppWidgetOptionsChanged`。
2. **App 内一键钉选上桌**：`MiuiHome` 显式导出 `com.miui.home.launcher.AddItemActivity`（声明 `android.content.pm.action.CONFIRM_PIN_APPWIDGET`），支持 `AppWidgetManager.requestPinAppWidget()`（含 `EXTRA_APPWIDGET_PREVIEW` 实时预览）。
3. **Binder 安全传图 (`Icon.createWithData`)**：`libapp.so` 原生实现了 `RemoteViews.setImageViewIcon` 字节解码与深色模式重绘（`setImageIcon data: decoding image from bytes`）。通过 `WidgetImageEncoder` 将传输负载严格限制在 `≤ 350 KB` 以内，彻底规避 Android Binder 1 MB 事务上限与重启后 URI 授权失效问题。
