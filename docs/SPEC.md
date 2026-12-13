# HyperIcon 项目架构与需求规格书 (docs/SPEC.md)

> **文档状态**：V1.1（基于 HyperOS 4 真机实测修正的路线 A 基线）  
> **适用对象**：AI 编程代理（Antigravity）与项目维护者  
> **核心原则**：本文档与 `docs/hook_targets.md` 共同构成最高开发规范；任何实现均不得违背本文档的架构边界、功耗红线与施工纪律。

---

## 1. 项目定位与工程基线

- **产品定位**：面向 Xiaomi HyperOS 4 的单应用自定义图标工具，交互对标 vivo OriginOS 7（V1 实现单应用独立选图换标、一键全局启用/暂停、切主题后一键重应用与 SAF ZIP 备份还原）。
- **工程形态**：纯配置与 Root 同步单 APK（**零 Xposed/LSPosed 依赖、零常驻 Hook、零后台常驻进程**）。
- **架构演进说明（经真机勘测确认）**：
  - 真机实测 HyperOS 4 系统桌面 `com.miui.home`（`8.01.02.7654`）已采用 `android:hasCode="false"` 的纯 Rust + Flutter AOT 原生架构，进程内不加载 `libart.so`。
  - 经 `com.example.refsnap` 真机实证，`HyperIcon` 采用 **路线 A**：本地私有仓库持久化 + KernelSU Root 原子写入 HyperOS 原生图标覆写目录 `/data/system/theme_magic/customized_icons/{packageName}.png` + 定向触发 `ACTION_THEME_CHANGED` 实现 ~200ms 无感刷新。
- **应用信息与签名基线**：
  - 应用名称：`HyperIcon`
  - 应用包名：`com.hypericon.app`
  - 最低系统：`minSdk = 34`（Android 14，专攻澎湃 OS 4，不背老版本兼容包袱）
  - 签名策略：工程配置固定本地调试签名（`app/signing/hypericon-debug.jks`），防止每次重新编译安装后 KernelSU Root 授权被重置。

---

## 2. 技术栈约束

- **语言与界面**：Kotlin + Jetpack Compose（Material 3）
- **Root 通信**：`com.github.topjohnwu.libsu:core`
- **选图与裁剪**：系统 Photo Picker (`PickVisualMedia`) + Compose Canvas 原生手势裁剪器（禁止引入重型第三方裁剪库）
- **持久化与序列化**：`kotlinx.serialization` + App 私有仓库直读直写

---

## 3. 核心架构与数据通路（本地仓库 + 原生主题覆写）

### 3.1 本地私有仓库（持久化与防主题冲刷底座）
- **仓库目录**：`{app.filesDir}/hypericon_vault/`
- **文件命名规范**（前向兼容）：
  - 主图文件：`{packageName}_{spanX}x{spanY}.png`（V1 固定 `1x1`：`512×512` 32bpp ARGB PNG，已烘焙澎湃超椭圆透明四角）
  - V2 预留画幅：`2x1`（`1024×512`）、`1x2`（`512×1024`）、`2x2`（`1024×1024`）
  - 配置文件：`config.json`（记录 `globalEnabled`、`verboseDiagnosticLog`、`defaultCurvature` 及每个 `packageName` 的背景垫色、圆角曲率、启用尺寸、更新时间）
  - 诊断日志：`diagnostic.log`（仅在错误或显式开启详细诊断日志时记录）

### 3.2 桌面生效目录直写协议
- **目标根目录**：`/data/system/theme_magic/customized_icons/`
- **生效命名**：`{packageName}.png`（如 `com.tencent.mm.png`）
- **写入前校验与原子同步**：
  1. 写前通过 `PngValidator` 校验 PNG 魔数、IHDR 尺寸、`IEND` 完整性、`BitmapFactory` 解码可用性及 4 MiB 体积上限。
  2. 先写入本地私有仓库，再通过 `libsu` 原子拷贝至目标目录 `.tmp` 后 `mv -f` 替换正式文件。
  3. 同步设置权限与 SELinux 上下文：`chmod 644`、`chcon u:object_r:theme_data_file:s0`（不执行会被 SELinux Enforcing 拒绝的 `chown 6101:6101`）。
  4. **严格边界**：删除或暂停时仅按已验证的精确文件名删除，**严禁在系统主题目录使用通配符删除**。

### 3.3 桌面刷新通路
- **主刷新方案**：向 `com.miui.home` 发送定向主题变更广播：
  ```sh
  am broadcast -a miui.intent.action.ACTION_THEME_CHANGED -p com.miui.home
  ```
  触发桌面内建 `ThemeChangedReceiver` 在 ~200ms 内完成干净自重载与全链路图标刷新。
- **兜底强刷方案**：设置页与右上角菜单提供「强行重启桌面（兜底）」，仅执行 `am force-stop com.miui.home`，**严禁调用 `pm clear com.miui.home` 或触碰 `launcher*.db`**。

---

## 4. V1 功能与 UI 规格（极简白灰风）

### 4.1 视觉基调
- 苹果极简白灰风：纯白画布 (`#FFFFFF`)、极浅灰卡片与输入框 (`#F5F5F7`)、细腻分割线 (`#E5E5EA`)、无厚重投影、高对比度深灰排版 (`#1D1D1F` / `#6E6E73`)。

### 4.2 主界面（应用列表页）
- **顶部控制区**：
  - 全局「启用 / 暂停」总开关：暂停时保留私有仓库中所有图片与配置，从生效目录移除受控自定义 PNG 并触发刷新，桌面即时切回系统/主题原生图标。
  - 极简搜索栏 + 4 个轻筛选标签：`全部` / `已替换` / `含双开` / `系统`。
  - 右上角菜单：「重新应用全部图标（切主题后恢复）」、「设置、备份与排错」、「刷新桌面生效」、「强行重启桌面（兜底）」。
- **双通道应用检测**：
  - 主列表通过标准 `LauncherApps` 加载桌面可启动应用；若获取 Root 授权则顺手执行 `pm list packages --user 999` 标记哪些应用存在双开分身（「含双开」轻标签）。
- **防脸盲与懒清理**：
  - 已替换应用在列表中同时展示「原小图 → 新大图」对比，提供快捷「恢复默认」按钮。
  - **冷启动懒清理**：仅在用户手动打开 `HyperIcon` 时比对已安装列表，自动清理已卸载应用残留的仓库 PNG、配置项与生效目录残留文件；无残留时零 Root 写操作。

### 4.3 选图与裁剪页
- **选图**：点击应用直接拉起系统相册 (`PickVisualMedia`) 选择图片。
- **圆角烘焙与对齐精修**：
  - 实时叠加澎湃 OS 4 超椭圆圆角遮罩预览，导出时直接将圆角透明四角抗锯齿 (`DST_IN`) 烘焙进 `512×512` PNG。
  - 手势支持双指缩放、单指拖拽定位。
  - 提供「铺满画布 / 85% 安全留白」一键切换按钮。
  - 提供极简「圆角曲率微调滑块」，确保与澎湃 4 系统原图标肉眼一致。
- **透明底填色策略**：
  - 默认纯白 (`#FFFFFF`) 垫底，下方提供 5 个极简色块一键切换：**纯白 / 浅灰 / 深灰 / 深黑 / 自动提取图片边缘主色**（防止白色线条 Logo 隐身）。
- **场景专属提示**：
  - **存在双开分身的应用**：底部显示轻提示条——「检测到该应用存在双开分身，更换后主空间与双开将同步使用此图标」。
  - **原生动态图标**（日历、时钟、天气等）：顶部显示轻提示条——「替换后将显示为静态图标，恢复默认即可恢复动态效果」。

### 4.4 设置、备份与排错页
- **环境体检卡**：实时展示 KernelSU Root 授权状态、`com.miui.home` 版本号、`/data/system/theme_magic/customized_icons` 目录及 SELinux 状态、私有仓库已替换数量。
- **切主题一键恢复**：「重新应用全部图标」一键将本地仓库全部启用图标重新同步至生效目录并刷新桌面。
- **一键 ZIP 备份与还原**：通过系统 SAF 从私有仓库导出全部自定义 PNG 与 `config.json` 为 `.zip`；导入 `.zip` 时经 Zip Slip / Zip Bomb / PNG 校验还原至私有仓库，若全局开关开启则同步写入生效目录并刷新桌面。
- **诊断日志**：默认静默零写盘；仅在异常或开启详细诊断开关时记录，支持日志预览、一键复制与清空。

---

## 5. 性能、功耗与稳定性红线（最高优先级）

1. **绝对零后台**：严禁注册后台 `Service`、`WorkManager`、定时任务或静态常驻系统广播；**不申请「忽略电池优化」**，完全放任澎湃墓碑机制冻结与查杀。卸载残留清理仅在冷启动 App 时懒执行。
2. **零 Hook 零运行时开销**：`com.miui.home` 原生读取静态 PNG，日常滑屏、文件夹动画、深色模式压暗零额外 CPU/内存/GC 消耗。
3. **默认静默零日志写盘**：详细诊断日志默认关闭，仅异常时记录关键信息。
4. **安全与可逆操作**：
   - 任何写入前必须经过 `PngValidator` 校验。
   - 严禁调用 `pm clear com.miui.home`，严禁修改 `launcher*.db`。
   - 严禁在 `/data/system/theme_magic/customized_icons/` 使用通配符删除（避免误删用户通过小米主题自带机制设置的图标）。

---

## 6. 五线真机验收门槛（固化至 `docs/ACCEPTANCE.md`）

1. **视觉线**：无白底黑边与锯齿、超椭圆圆角与澎湃原图标肉眼严丝合缝、深色模式下图标同步柔和压暗、主屏/文件夹/抽屉/最近任务顶部小图标一致替换。
2. **性能线**：连续替换 10+ 应用图标后，桌面滑屏与打开文件夹帧率无任何劣化。
3. **刷新与主题恢复线**：应用或恢复后通过 `ACTION_THEME_CHANGED` ~200ms 内完成重载刷新；切换小米主题后一键「重新应用全部图标」完整恢复。
4. **耐久与容错线**：重启手机不丢图、全局启用/暂停切换正常、冷启动懒清理生效、SAF `.zip` 备份与还原完整恢复。
5. **功耗线**：通过系统电池统计与 `adb shell dumpsys batterystats` 验证——`HyperIcon` 后台耗电与唤醒次数严格为 0。

---

## 7. 项目目录结构

    HyperIcon/
      docs/
        SPEC.md                # 本规格书（最高约束）
        hook_targets.md        # 真机 MiuiHome 勘测实证与路线 A 协议依据
        ACCEPTANCE.md          # 五线真机验收清单
        PROGRESS.md            # 阶段进度与变更日志
      app/src/main/java/com/hypericon/app/
        ui/                    # Compose 极简白灰风页面（列表、裁剪、设置、日志预览）
        data/                  # 双通道应用检测、私有仓库 IconVaultStore、config.json、懒清理
        root/                  # libsu 原子写入 /data/system/theme_magic/customized_icons/、PNG 校验、刷新控制
        backup/                # SAF ZIP 一键打包导出与还原
