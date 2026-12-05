# FEAT-027 · 伪装四件套（总）

> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**基线已实现 + v0.10.2/v0.11.0 修订** ｜ 优先级：**P1** ｜ 里程碑：**M0** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-027` |
| 所属域 | 功能 |
| 承载形态 | 主壳内置 |
| 当前状态 | 基线已实现 + v0.10.2/v0.11.0 修订 |
| 优先级 / 里程碑 | P1 / M0 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | 伪装 · 诚实边界 · 开机恢复 |

## 1. 目标与范围

机型 / 电量 / 信号 / 定位四引擎共用 core:shell Shizuku 通道；全局开关与状态持久化、一键恢复。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/feature/disguise/src/main/kotlin/com/abyss/tools/feature/disguise/DisguiseShared.kt`
- `Abyss-Tools/feature/disguise/src/main/kotlin/com/abyss/tools/feature/disguise/DisguiseSettings.kt`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 四引擎状态统一持久化，重启后按用户选择恢复（电量 / 定位官方通道本身重启自恢复）。v0.11.0 落地：信号覆盖层 / 电量伪装经 BOOT_COMPLETED + opt-in（默认关）+ active 落盘位双条件恢复；Shizuku 未就绪递增间隔重试至多 3 次后放弃并如实记录；机型（本就持久）与定位（START_NOT_STICKY 语义 + mock_location 需交互）诚实不参与。 |
| FR-002 | 「一键恢复全部」必须逐项执行并如实报告每项结果。 |
| FR-003 | 无 Root 不改 ro.product.*、App 读 TelephonyManager/WifiManager 仍是真实值——诚实边界必须写在 UI。 |
| FR-004 | Shizuku 状态经 rememberShizukuStatus 单一桥接点。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

沿用宿主既有契约（`PluginContract.HOST_API_VERSION = 1`、`SemVer`、`UiState` 三态），本单元不新增跨模块接口。

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | 逐个启停四引擎后重启，状态与 UI 一致。 |
| AC-002 | 纯 JVM 单测 `DisguiseBootPolicyTest`：opt-in × active 双条件裁剪 / Shizuku 未就绪重试额度（3 次后放弃不续约）/ 递增间隔。 |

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
| 0.2 | 2026-11-28 | v0.10.2 修订：`DisguiseShared.ShizukuGuardBanner` 保留原签名并新增泛化 `CapabilityGuardBanner(required, snapshot, …)`（缺 Shizuku 走旧横幅、缺其它能力走 `CapabilityGuardCard`）；机型伪装页接入五级模式卡（`FEAT-040`）。 |
| 0.3 | 2026-11-29 | v0.11.0 修订（FR-001 落地）：`DisguiseBootPolicy` 纯 Kotlin 决策内核（opt-in × active × 重试额度）+ `DisguiseBootReceiver`（BOOT_COMPLETED → setAndAllowWhileIdle 延迟尝试 → goAsync 执行/续约/放弃入 DiagnosticsLog）；DisguiseSettings 落盘位 signalActive / batterySpoofActive + 两枚 opt-in 开关（默认关）。自检加固：整批命令 8s 总预算严格收进 goAsync 十秒窗口（官方广播指南红线，预算耗尽如实计失败）；signalActive 事实位单写者归位服务生命周期（通知栏停止 / 自停同样准确清位）。回归用例：`DisguiseBootPolicyTest`；真机重启恢复按 QA-003。 |

