> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**已实现（v0.9.14 三档 → v0.10.15 五档 → 角色款改原图直用（本次修订））** ｜ 优先级：**P1** ｜ 里程碑：**M1** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.10.14 / versionCode 60** ｜ 编制日期：**2026-11-22**（2026-11-29 扩档修订）

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-036` |
| 所属域 | 功能 |
| 承载形态 | 主壳内置 |
| 当前状态 | 已实现（五档；角色款白底原图直用，本次修订） |
| 优先级 / 里程碑 | P1 / M1 |
| 标签 | 应用图标 · activity-alias · 个性化 |
| 关联规格 | `FEAT-035`（界面分区承载入口）、`ARC-005`（昼夜背景共用）、`N-ENG-008` |
| 建议落盘路径 | `docs/abyss-specs/03-功能模块/FEAT-036-应用内图标切换.md` |

---

## 1. 目标与范围

启动器图标五档，用户可在 **设置 → 界面 → 应用图标** 内自由切换：角色款 **少女** girl（v0.10.15 起主图标 / 默认档）+ **少年** boy，以及像素风「深渊之眼」三档 **碧眼** cyan / **绯眼** red / **隐眼** blue。深渊之眼三款共用昼夜双背景（`@color/abyss_icon_background`）；角色款两档的素材本身即白底插画，**原图直用、白底承载**（`@color/abyss_icon_background_char` = `#FFFFFF`，夜间同为白底，不做反色）。

| 键 | 别名组件 | 前景资源 | adaptive icon | 默认 |
| --- | --- | --- | --- | --- |
| `girl` | `.LauncherGirl` | `ic_launcher_foreground_girl.png`（原图直用） | `mipmap-anydpi-v26/ic_launcher_girl.xml`（白底） | ✔ enabled（主图标） |
| `boy` | `.LauncherBoy` | `ic_launcher_foreground_boy.png`（原图直用） | `mipmap-anydpi-v26/ic_launcher_boy.xml`（白底） | disabled |
| `cyan` | `.LauncherCyan` | `ic_launcher_foreground.png`（碧眼） | `mipmap-anydpi-v26/ic_launcher.xml` | disabled |
| `red` | `.LauncherRed` | `ic_launcher_foreground_red.png` | `mipmap-anydpi-v26/ic_launcher_red.xml` | disabled |
| `blue` | `.LauncherBlue` | `ic_launcher_foreground_blue.png` | `mipmap-anydpi-v26/ic_launcher_blue.xml` | disabled |

**范围内**：adaptive icon 资源 ×5（共用昼夜背景色；`android:icon` 指向主图标 `ic_launcher_girl`）、`activity-alias` ×5（MainActivity 自身 LAUNCHER filter 移除，别名接管 —— 别名互斥启停，Activity 组件恒 enabled）、`LauncherIconGateway` 接口（core:common 纯 JVM）+ PackageManager 实现（:app ServiceRegistry 注入）、偏好键 `launcher_icon`、界面区切换 UI（五张前景预览卡，三列网格排布）。
**范围外（硬边界）**：不改前景绘制管线（复用 v0.9.11 贴纸化参数）；不改 MainActivity 代码逻辑；不新增权限。

---

## 3. 功能需求

| 编号 | 需求描述 |
| --- | --- |
| FR-001 | 桌面图标五档互斥：切换 = 目标别名 ENABLED + 其余（含当前）DISABLED（`DONT_KILL_APP`）；MainActivity 组件恒 enabled，永不禁用 Activity 本体。 |
| FR-002 | 偏好持久化 `abyss_settings` 键 `launcher_icon`（`"girl"/"boy"/"cyan"/"red"/"blue"` 字符串，未知值 fail-closed 回退默认档 `girl`）；**显示真值以 gateway 实际组件态为准**，偏好仅作 UI 缓存。 |
| FR-003 | `LauncherIconGateway`：`current(): LauncherIcon`（读组件态推导）+ `apply(icon): Result<Unit>`（互斥启停，失败人话错误）+ `reconcile(preferred): Boolean`（升级自愈，见 FR-006）；接口在 core:common（零 Android 依赖），实现经 ServiceRegistry 注入。 |
| FR-004 | 前景统一 512×512。深渊之眼三款：昼夜切换共用 `abyss_icon_background`，去白底 + 白贴纸描边 + 66dp 安全区（v0.9.11 管线）。角色款两款：**原图直用**——不抠图、不加描边、不裁边，整幅等比缩入 72dp 可见区（画布 341/512），白底（`abyss_icon_background_char`）承载。 |
| FR-005 | 切换后 Snackbar 人话回执（含「桌面图标刷新可能延迟数秒，部分设备会重启应用」预期管理）；失败不写偏好、不崩。 |
| FR-006 | 档位扩容的升级自愈：老用户若曾显式启停过 alias，升级后新增 alias 会按 manifest 默认真实生效，可能出现「桌面两枚图标」；`AbyssApplication.onCreate` 起后台线程调 `reconcile(preferred)`，仅在 enabled 数 ≠ 1 时按偏好收敛，恰好一枚时零动作，失败静默不阻断启动。 |

## 6. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | 五档互斥切换实测：任一时刻桌面只见一枚图标；切换后杀进程重启偏好保持；`adb shell dumpsys package` 中恰一个 alias enabled。 |
| AC-002 | 昼夜模式下深渊之眼三款背景随系统切换（night 档深底）；角色款两档保持素材白底（不随昼夜反色）。 |
| AC-003 | 纯 JVM：`LauncherIcon.from(null/"bogus"/"girl"/"boy"/"cyan"/"red"/"blue")` 回退与命中语义正确；`storageValue` / `aliasComponent` 两两唯一。 |
| AC-004 | CI 全绿；`Abyss-Tools` 桌面预览（AAPT）无资源冲突（同名 png/xml 不共存）。 |
| AC-005 | 从 v0.10.14（三档、任选档位）升级：桌面恒为一枚图标（`reconcile` 自愈），用户原档位不被打回默认。 |

## 8. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-11-22 | 创建；三款图标素材由用户提供（WeChat 原图），红/蓝前景按 v0.9.11 图标管线（去白底 + 白贴纸边 + 66dp 安全区）生成。 |
| 0.2 | 2026-11-29 | 扩至五档：新增角色款「少女」（默认 / 主图标）与「少年」，素材由用户提供（Q 版双人设原图）；默认档由 `cyan` 改为 `girl`，新增 `reconcile` 升级自愈（FR-006 / AC-005），设置页切换 UI 改三列网格（五张挤一行在窄屏溢出）。 |
| 0.3 | 2026-11-29 | 角色款素材口径修正：**原图直用 + 白底**，取消去白底 / 白贴纸描边 / 裁边（用户明确要求「不用裁剪，白底即可」）；新增 `abyss_icon_background_char` 白底色资源（昼夜同白），前景改为整幅等比缩入 72dp 可见区。 |
