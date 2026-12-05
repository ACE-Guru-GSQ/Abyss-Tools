# SHL-004 · ShizukuVariants 与状态扇出

> 深渊工具 Abyss Tools · 软件规格说明书（核心）  
> 状态：**基线已实现** ｜ 优先级：**P1** ｜ 里程碑：**M0** ｜ 承载形态：**Android 库** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `SHL-004` |
| 所属域 | 核心 |
| 承载形态 | Android 库 |
| 当前状态 | 基线已实现 + v0.10.2 扩展 |
| 优先级 / 里程碑 | P1 / M0 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | Shizuku · 状态管理 · per-app 授权 |

## 1. 目标与范围

识别 Shizuku / Sui 等变体与授权状态；ShizukuMonitor 扇出，Compose 侧唯一桥接点 rememberShizukuStatus。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/core/shell/src/main/kotlin/com/abyss/tools/core/shell/ShizukuVariants.kt`
- `Abyss-Tools/app/src/main/kotlin/com/abyss/tools/ui/RememberShizuku.kt`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 变体识别失败时保守标记为不可用，不猜测。 |
| FR-002 | 授权状态变化需实时通知所有功能页。 |
| FR-003 | 重启后状态需重新探测（Shizuku 通常需重新激活）。 |
| FR-004 | 独立 APK 插件的 ownAuth 状态与宿主状态分别维护，禁止继承假设。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

沿用宿主既有契约（`PluginContract.HOST_API_VERSION = 1`、`SemVer`、`UiState` 三态），本单元不新增跨模块接口。

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | 撤销 Shizuku 授权后全部功能页在 1 次重组内切换为引导态。 |

> 验收方法：纯 JVM 单测（`./gradlew test`）/ CI 门禁脚本 / 真机回归清单（Android 15 与 16 各一台）/ 通道清单校验，按单元性质择一或组合。

## 7. 依赖与风险

**依赖**

- `core:common`（SemVer / UiState / 渠道常量）

**风险**

- 无新增外部依赖；行为变更需回归既有单测。

## 8. 变更记录

| 版本 | 日期 | 说明 |
|---|---|---|
| 0.1 | 2026-11-21 | 基于 abyss-tool 组织 19 仓库克隆研究创建；对齐 v0.9.5 基线。 |
| 0.2 | 2026-11-28 | v0.10.2 扩展：`ShizukuStatus.Running` 扇出 `serverUid`（`Shizuku.getUid()`）/ `suiAvailable` / `installedVariants` / `variantHint`（仅展示，措辞「疑似」）；`ShizukuVariants.DEVICE_OWNER_PROVIDERS` 提供 Dhizuku 提供端白名单。**不做**「活跃变体」硬判定。关联 `ARC-011`。 |
| 0.3 | 2026-12-05 | v0.11.14 扩展（关联 `SHL-006`）：变体注册表增 `STELLAR`（roro.stellar.manager）与 `AXMANAGER`（frb.axeron.manager）；`ShizukuVariant` 增 `providerId` 映射；`Running` 扇出 `followStartupVariants`（仍只作 hint）。 |

