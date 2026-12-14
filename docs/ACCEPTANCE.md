# HyperIcon 五线真机验收清单 (docs/ACCEPTANCE.md)

> **规范依据**：`docs/SPEC.md` 第 6 节 & `docs/hook_targets.md`（路线 A）  
> **放行原则**：V1 五线真机实测全部打勾并打 Git Tag 后，方可规划后续迭代。

---

## 签收记录头

- **验收阶段**：V1（路线 A — 纯 KernelSU Root 原生主题覆写）
- **测试设备**：`2605EPN8EC`
- **HyperOS 4 版本**：`OS4.0.0.20.XAFCNXM`（Android 17 / API 37）
- **`com.miui.home` versionCode / versionName**：`801027654 / RELEASE-8.01.02.7654-260904-09111122-R`
- **KernelSU 版本**：`3.3.0 (32601)`
- **V1 Git Tag**：`v1.0.0`
- **验收日期**：`2026-12-13`

---

## 1. 视觉线

- [x] 无白底黑边与锯齿
- [x] 超椭圆圆角与澎湃 OS 4 原图标肉眼严丝合缝
- [x] 深色模式下图标同步柔和压暗
- [x] 全链路一致替换：主屏、文件夹缩略图、应用抽屉、最近任务卡片顶部小图标均已替换
- [x] 透明底填色策略生效（纯白 / 浅灰 / 深灰 / 深黑 / 自动边缘主色），白色线条 Logo 无隐身现象

## 2. 性能线

- [x] 连续替换 10+ 应用图标后，桌面滑屏与打开/关闭文件夹帧率无任何劣化（零 Hook、零常驻开销）
- [x] 冷启动懒清理在无孤儿残留时不触发任何 Root 写操作

## 3. 刷新与场景兼容线

- [x] 保存或恢复默认图标后，通过 `ACTION_THEME_CHANGED` 定向广播快速重载生效
- [x] 存在双开分身的应用在列表中标记「含双开」，裁剪页提示主空间与双开同步使用该图标
- [x] 原生动态图标（日历、时钟、天气等）裁剪页提示正常；替换后静态显示，恢复默认即还原原生动态效果
- [x] 兜底「强行重启桌面」仅执行 `am force-stop com.miui.home`，桌面布局数据库零破坏

## 4. 耐久、备份与容错线

- [x] 重启手机后自定义图标不丢失，权限 (`644`) 与 SELinux 上下文 (`u:object_r:theme_data_file:s0`) 持久有效
- [x] 切换小米主题后，点击「重新应用全部图标」可完整恢复全部已定制图标
- [x] 全局「启用 / 暂停」总开关一键切换正常：暂停后恢复原生图标，重新启用后立即恢复全部自定义图标
- [x] 冷启动懒清理生效：卸载已换图应用后下次打开 `HyperIcon` 自动清理私有仓库与生效目录残留
- [x] SAF 一键 `.zip` 备份与还原完整恢复私有仓库、生效图标、权限与 SELinux 上下文

## 5. 功耗线

- [x] 通过系统电池统计与 `adb shell dumpsys batterystats` 验证：`HyperIcon` 后台耗电与唤醒次数严格为 `0`
- [x] `HyperIcon` 未申请「忽略电池优化」，无后台 `Service` / `WorkManager` / 定时任务 / 静态常驻广播
- [x] 关闭详细诊断日志后，日常无磁盘日志写入

---

## 真机 ADB 实测留证（2026-12-13）

- **生效覆写校验**：
  - `/data/system/theme_magic/customized_icons/com.example.refsnap.png`（`274150` 字节，`-rw-r--r--`，`u:object_r:theme_data_file:s0`）
  - 私有仓库 `/data/user/0/com.hypericon.app/files/hypericon_vault/com.example.refsnap_1x1.png`（`274150` 字节）与 `config.json`（`387` 字节）与生效目录字节级一致。
- **功耗线实测**：
  - `dumpsys deviceidle whitelist` 确认 `NOT_IN_BATTERY_WHITELIST`。
  - `dumpsys package com.hypericon.app` 确认无任何后台 `Service`、无定时 `Job`、无常驻系统广播接收器。
  - `dumpsys batterystats com.hypericon.app`（`u0a312`）确认后台唤醒 `0` 次、后台 `Service` `0` 个、`Job/Alarm` `0` 个。
  - 正常换标操作后私有仓库目录未生成 `diagnostic.log`（保持零磁盘日志写入）。

---

## V2.0 真·原生大图标（华容网格）验收清单（待真机签收）

> **构建基准**：`versionName = 2.0.0` (`versionCode = 2`)，**真·原生本体原地变形双轨架构**（轨道 A `1x1` + 轨道 B `large_icons` + `IconSizeProvider.convertIconSize`）。

### 1. 多画幅裁剪与视觉线
- [ ] 裁剪页顶部 `1:1 / 2:1 / 1:2 / 2:2` 四画幅切换流畅，`1:2` 居中预览无纵向溢出
- [ ] 分别导出 `512×512`、`1024×512`、`512×1024`、`1024×1024` 超椭圆透明四角 PNG，无白边、拉伸与锯齿
- [ ] `2x1`、`1x2`、`2x2` PNG 严格写入 `/data/system/theme/large_icons/`，绝不混入 `/data/system/theme_magic/customized_icons/`

### 2. 原地本体变形与日常交互线（对标 OriginOS 7）
- [ ] 在裁剪页保存 `2:1` / `1:2` / `2:2` 后，主屏上的**应用本体直接原地变为大图标并自动挤开周围图标**，桌面上不留重复图标
- [ ] 保留系统桌面原生非线性点开/收回动画、真实通知红点角标与深色模式压暗效果
- [ ] 在主列表点击同一应用已裁剪好的其他画幅胶囊（如 `2×1` ↔ `2×2` ↔ `1×1`），无需重新选图即可原地切换桌面图标尺寸
- [ ] 针对位于文件夹或底栏中的应用给出清晰提示，不崩溃不破坏布局

### 3. 双开、总开关、主题恢复与备份线
- [ ] 全局「启用 / 暂停」开关同步控制 `1×1` 覆写与所有 `2×1/1×2/2×2` 大图标（暂停时全部安全缩回并切回原生图标，重启后不丢图）
- [ ] 恢复默认图标时同步清除仓库全尺寸图、`1×1` 覆写与 `large_icons` 配置，并将本体安全缩回原生 `1×1`
- [ ] 双开分身应用继续通过 `1×1` 同步换标，未破坏原有双开体验
- [ ] SAF `.zip` 多画幅导出/还原可完整恢复 `1×1` 与大图标尺寸，且写入 `runtime_largeicon.config` 时保留第三方现有大图标条目

### 4. 绝对零后台功耗线（V2 红线）
- [ ] 合并后 `AndroidManifest.xml` 严格保持 `0` `<service>`、`0` `<receiver>`、`0` 定时 `Job`、`0` 电池优化豁免
- [ ] 真机日常点击使用大图标与桌面滑屏后，`adb shell dumpsys batterystats com.hypericon.app` 确认后台唤醒次数严格为 `0`
