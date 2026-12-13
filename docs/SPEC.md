# HyperIcon 项目架构与需求规格书 (docs/SPEC.md)

> **文档状态**：V2.0（路线 A `1x1` 原生覆写 + 路线 W 零后台华容网格双轨架构）  
> **适用对象**：AI 编程代理（Antigravity）与项目维护者  
> **核心原则**：本文档与 `docs/hook_targets.md` 共同构成最高开发规范；任何实现均不得违背本文档的架构边界、功耗红线与施工纪律。

---

## 1. 项目定位与工程基线

- **产品定位**：面向 Xiaomi HyperOS 4 的单应用自定义图标与华容网格多尺寸图标工具，交互对标 vivo OriginOS 7（V1 实现 `1x1` 单应用独立换标、全局开关、切主题恢复与 ZIP 备份还原；V2 扩展 `1x1`/`2x1`/`1x2`/`2x2` 多画幅裁剪与原生可拖拽华容网格静态组件）。
- **工程形态**：纯配置、Root 同步与零后台静态桌面微件单 APK（**零 Xposed/LSPosed 依赖、零常驻 Hook、零后台常驻进程**）。
- **架构演进说明（经真机勘测确认）**：
  - 真机实测 HyperOS 4 系统桌面 `com.miui.home`（`8.01.02.7654`）已采用 `android:hasCode="false"` 的纯 Rust + Flutter AOT 原生架构，进程内不加载 `libart.so`。
  - **轨道 A（V1，1×1 主流程）**：本地私有仓库持久化 + KernelSU Root 原子写入 HyperOS 原生图标覆写目录 `/data/system/theme_magic/customized_icons/{packageName}.png` + 定向触发 `ACTION_THEME_CHANGED` 实现 ~200ms 无感刷新。
  - **轨道 W（V2，华容网格多尺寸组件）**：零后台静态 `AppWidget`（4 个预置初始尺寸的 Provider，支持长按原生拖拽手柄在 `1x1` / `2x1` / `1x2` / `2x2` 间变形并自动切换对应裁剪图）。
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

## 3. 核心架构与数据通路（双轨互补架构）

### 3.1 本地私有仓库（持久化与防主题冲刷底座）
- **仓库目录**：`{app.filesDir}/hypericon_vault/`
- **文件命名规范**（V1 + V2 统一）：
  - 主图文件：`{packageName}_{spanX}x{spanY}.png`
    - `1x1`：`512×512` PNG（轨道 A 主流程 + 轨道 W 适配）
    - `2x1`：`1024×512` PNG（轨道 W 华容网格）
    - `1x2`：`512×1024` PNG（轨道 W 华容网格）
    - `2x2`：`1024×1024` PNG（轨道 W 华容网格）
  - 配置文件：`config.json`（Schema V3，记录 `globalEnabled`、`verboseDiagnosticLog`、`defaultCurvature`、每个 `packageName` 的 `availableSpans` 与属性，以及每个本地 `appWidgetId` 的 `GridWidgetBinding`）
  - 诊断日志：`diagnostic.log`（仅在错误或显式开启详细诊断日志时记录）

### 3.2 桌面生效目录直写协议（轨道 A — 严格限定 1×1）
- **目标根目录**：`/data/system/theme_magic/customized_icons/`
- **生效命名**：`{packageName}.png`（严格仅同步 `{packageName}_1x1.png`，严禁将 `2x1`/`1x2`/`2x2` 贴图写入原生主题目录）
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

### 3.4 零后台静态 AppWidget 华容网格通路（轨道 W — V2）
- **四尺寸可变形静态 Provider**：注册 `1x1` / `2x1` / `1x2` / `2x2` 四个初始网格尺寸的 `AppWidgetProvider`，均设置 `android:updatePeriodMillis="0"`、`android:resizeMode="horizontal|vertical"` 与 `android:widgetFeatures="reconfigurable|configuration_optional"`。
- **拖拽自适应贴图**：桌面拖动原生缩放手柄改变组件网格占比时，`onAppWidgetOptionsChanged` 通过 `WidgetSpanResolver` 实时推断当前画幅并从私有仓库匹配最优 PNG（缺失时自动回退邻近画幅）。
- **Binder 安全传图与直启零唤醒**：通过 `Icon.createWithData`（`≤ 350 KB` 自动安全降采样阈值）更新静态 `ImageView`；点击事件直接绑定目标主空间应用（`userId=0`）的 `PendingIntent.getActivity(..., FLAG_IMMUTABLE)`，全程不经过中转 Activity、不调用 Root，不唤醒 `HyperIcon` 进程；默认纯图标无字模式，支持可选开启「显示应用名称」。

---

## 4. 功能与 UI 规格（极简白灰风）

### 4.1 视觉基调
- 苹果极简白灰风：纯白画布 (`#FFFFFF`)、极浅灰卡片与输入框 (`#F5F5F7`)、细腻分割线 (`#E5E5EA`)、无厚重投影、高对比度深灰排版 (`#1D1D1F` / `#6E6E73`)。

### 4.2 主界面（应用列表页）
- **顶部控制区**：
  - 全局「启用 / 暂停」总开关：暂停时保留私有仓库中所有图片与配置，从生效目录移除受控自定义 PNG、将已部署华容组件切换为默认图标回退态并触发刷新；重新启用后一并恢复。
  - 极简搜索栏 + 4 个轻筛选标签：`全部` / `已替换` / `含双开` / `系统`。
  - 右上角菜单：「重新应用全部图标（切主题后恢复）」、「设置、备份与排错」、「刷新桌面生效」、「强行重启桌面（兜底）」。
- **双通道应用检测**：
  - 主列表通过标准 `LauncherApps` 加载桌面可启动应用；若获取 Root 授权则顺手执行 `pm list packages --user 999` 标记哪些应用存在双开分身（「含双开」轻标签）。
- **防脸盲、多画幅标记与一键上桌**：
  - 已替换应用展示「原小图 → 新大图」对比、已裁剪画幅徽章（`1×1`、`2×1`、`1×2`、`2×2`）、「+ 华容上桌」快捷入口与「恢复默认」按钮。
  - **冷启动懒清理**：仅在用户手动打开 `HyperIcon` 时比对已安装列表与有效桌面组件列表，自动清理已卸载应用残留或已删除组件绑定；无残留时零 Root 写操作。

### 4.3 选图与多画幅裁剪页
- **四画幅实时切换**：顶部提供 `1:1` / `2:1` / `1:2` / `2:2` 分段切换条（带已保存圆点标识），分别导出 `512×512`、`1024×512`、`512×1024`、`1024×1024` 32bpp ARGB PNG。
- **等角超椭圆烘焙与对齐精修**：
  - 实时叠加澎湃 OS 4 等角超椭圆圆角遮罩预览（`2:1`/`1:2` 四角与 `1:1` 一致，`2:2` 采用黄金圆角比例），导出时抗锯齿 (`DST_IN`) 烘焙透明四角。
  - 手势支持双指缩放、单指拖拽定位；提供「铺满画布 / 85% 安全留白」一键预设、圆角曲率微调滑块与 5 种透明底填色（纯白 / 浅灰 / 深灰 / 深黑 / 自动边缘主色）。
- **场景专属交互**：
  - 大尺寸画幅保存后弹出极简确认弹窗，支持勾选「显示应用名称」（默认关闭）并一键钉选至桌面。
  - 双开分身应用保留 `1×1` 同步换标；华容网格组件专用于主空间直启（零后台）。
  - 原生动态图标在 `1:1` 下提示「替换 1×1 后将显示为静态图标，恢复默认即可恢复动态效果」。

### 4.4 设置、备份与排错页
- **环境体检卡**：实时展示 KernelSU Root 授权状态、`com.miui.home` 版本号、`/data/system/theme_magic/customized_icons` 目录及 SELinux 状态、私有仓库已保存应用数、**已部署华容网格组件数量（零后台静态模式）**。
- **切主题一键恢复**：「重新应用全部图标」一键将本地仓库全部启用 `1×1` 图标重新同步至生效目录并刷新全部桌面组件。
- **一键 ZIP 备份与还原**：导出/导入全量多画幅 PNG 与 `config.json`，还原时保护本机现有 `widgets` 绑定不被外机 ID 覆盖，且仅将 `1×1` 图标同步至原生主题目录。
- **诊断日志**：默认静默零写盘；仅在异常或开启详细诊断开关时记录，支持日志预览、一键复制与清空。

---

## 5. 性能、功耗与稳定性红线（最高优先级）

1. **绝对零后台**：严禁注册后台 `Service`、`WorkManager`、定时任务或静态常驻系统广播；**不申请「忽略电池优化」**。4 个 `AppWidgetProvider` 的 `updatePeriodMillis` 必须为 `0`，点击使用 `PendingIntent.getActivity` 直达目标应用，不唤醒 `HyperIcon` 进程。
2. **零 Hook 零运行时开销**：`com.miui.home` 原生读取静态 PNG 与桌面组件视图，日常滑屏、文件夹动画、深色模式压暗零额外 CPU/内存/GC 消耗。
3. **默认静默零日志写盘**：详细诊断日志默认关闭，仅异常时记录关键信息。
4. **安全与可逆操作**：
   - 任何写入前必须经过 `PngValidator` 校验；组件传图严格控制 `≤ 350 KB`。
   - 严禁将 `2x1`/`1x2`/`2x2` PNG 写入 `/data/system/theme_magic/customized_icons/`。
   - 严禁调用 `pm clear com.miui.home`，严禁修改 `launcher*.db`。
   - 严禁在 `/data/system/theme_magic/customized_icons/` 使用通配符删除。

---

## 6. 五线真机验收门槛（固化至 `docs/ACCEPTANCE.md`）

1. **视觉线**：无白底黑边与锯齿、等角超椭圆圆角与澎湃原图标严丝合缝、深色模式协同、四画幅导出比例清晰无拉伸。
2. **性能线**：连续替换 10+ 应用与多个华容网格组件后，桌面滑屏、开合文件夹与拖拽缩放动画帧率无劣化。
3. **刷新与网格交互线**：`1:1` ~200ms 快速重载；华容组件一键上桌、长按拖手柄在 `1x1/2x1/1x2/2x2` 间变形切换贴图、纯图标/显示名称切换正常、点击零延迟直启目标应用。
4. **耐久与容错线**：重启手机不丢图不掉组件、全局启用/暂停双轨联动正常、切主题后一键恢复、SAF `.zip` 多画幅备份还原不串坏本机组件绑定。
5. **功耗线**：`adb shell dumpsys batterystats` 验证 `HyperIcon` 后台耗电与唤醒次数严格为 0，无后台 `Service`/`Job`/`Alarm`。

---

## 7. 项目目录结构

    HyperIcon/
      docs/
        SPEC.md                # 本规格书（最高约束）
        hook_targets.md        # 真机 MiuiHome 勘测实证与路线 A / W 协议依据
        ACCEPTANCE.md          # 五线真机验收清单
        PROGRESS.md            # 阶段进度与变更日志
      app/src/main/java/com/hypericon/app/
        ui/                    # Compose 极简白灰风页面（列表、四画幅裁剪、设置、日志预览）
        data/                  # 双通道应用检测、私有仓库 IconVaultStore、config.json v3、懒清理
        root/                  # libsu 原子写入 /data/system/theme_magic/customized_icons/、PNG 校验、刷新控制
        backup/                # SAF ZIP 一键打包导出与还原（兼容多画幅与本地组件绑定保护）
        widget/                # V2 零后台静态华容网格 AppWidget 引擎（4 尺寸 Provider、Span 推断、Binder 安全传图、极简配置页）
