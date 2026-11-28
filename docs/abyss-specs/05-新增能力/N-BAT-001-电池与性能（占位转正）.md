# N-BAT-001 · 电池与性能（占位转正）

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**已实现（v0.10.11）** ｜ 优先级：**P2** ｜ 里程碑：**M2** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.10.8 / versionCode 54** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-BAT-001` |
| 所属域 | 新增能力 |
| 承载形态 | 新增能力 |
| 当前状态 | 已实现（v0.10.11） |
| 优先级 / 里程碑 | P2 / M2 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | 占位转正 · 电池 · feature:battery 模块（v0.10.11 转正） |

## 1. 目标与范围

把 ToolCatalog 中 battery-doctor（FRAMEWORK）落地：耗电排行 / 后台收编 / 内存清理，dumpsys 数据图表化。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/core/common/.../ToolCatalog.kt`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 耗电数据来自 dumpsys batterystats / battery，口径标注为「尽力而为」。 |
| FR-002 | 后台收编动作需二次确认与可撤销，禁止静默强停系统应用。 |
| FR-003 | 内存清理不得使用未公开的杀进程接口。 |
| FR-004 | 落地后 ToolStatus 由 FRAMEWORK 改为 BUILT_IN 并同步 NavHub 路由。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

本单元为规划新增，具体接口在实现评审时定稿；与既有系统的边界必须沿用：

- `PluginContract.HOST_API_VERSION = 1`（只增不减）与 `PluginManifest` schema。
- `AbyssChannels` 渠道常量 + `ChannelPolicy` / `FetchHostPolicy` 运行时白名单。
- `SemVer` 版本比较、`UiState` 三态、`Result.toUiState()` 统一出口。
- 资产一律 SHA-256 校验 + 备份 → 应用 → 失败回滚（`abyss-patch-v1` 纪律）。
- 纯 JVM 可测边界：指令编排 / 解析 / 排程数学 / 防护逻辑零 Android 依赖。

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | ToolCatalog 中 battery-doctor 状态变更且有对应 feature 模块。 |
| AC-002 | 纯 JVM 单测 `BatteryDoctorCommandsTest`：两代 batterystats 形态 / UID 反查 / 系统分区判定（fail-closed）/ meminfo / 命令注入门禁。 |
| AC-003 | 收编链路：pm path 判分区 → 系统应用拒绝；非系统应用二次确认后 force-stop；撤销 = monkey 拉回。 |

> 验收方法：纯 JVM 单测（`./gradlew test`）/ CI 门禁脚本 / 真机回归清单（Android 15 与 16 各一台）/ 通道清单校验，按单元性质择一或组合。

## 7. 依赖与风险

**依赖**

- FEAT-019

**风险**

- 无新增外部依赖；行为变更需回归既有单测。

## 8. 变更记录

| 版本 | 日期 | 说明 |
|---|---|---|
| 0.1 | 2026-11-21 | 基于 abyss-tool 组织 19 仓库克隆研究创建；对齐 v0.9.5 基线。 |
| 0.2 | 2026-11-29 | 落地（v0.10.11）：新增 `feature:battery`（FR-001 batterystats 尽力而为口径；FR-002 收编二次确认 + 撤销 + 系统应用拒绝；FR-003 公开 am 通道；FR-004 转正 BUILT_IN + 路由接入）。 |

