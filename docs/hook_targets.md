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
