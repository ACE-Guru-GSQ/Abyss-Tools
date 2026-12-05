# SHL-008 · Provider 能力探测页与 L1 阈值重放

> 深渊工具 Abyss Tools · 软件规格说明书（核心）  
> 状态：**已实现（v0.11.14）** ｜ 优先级：**P2** ｜ 里程碑：**M1** ｜ 承载形态：**主壳内置（feature:disguise 工具页 + 重放决策内核）** ｜ 基线：**v0.11.13 / versionCode 87** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `SHL-008` |
| 所属域 | 核心 |
| 承载形态 | 主壳内置 |
| 当前状态 | 已实现（v0.11.14 · ProviderProbeScreen + ThresholdReplay + 显示层策略分段） |
| 优先级 / 里程碑 | P2 / M1 |
| 组织与基线 | 6 外部仓库克隆研究（2026-12-05）；v0.11.13 / versionCode 87 |
| 标签 | 能力探测 · follow-startup · 重放 |

## 1. 目标与范围

1. **Provider 能力探测页**（工具 id `provider-probe`）：一页诚实扇出 Shizuku 兼容生态全部事实 —— 每变体的安装态 × binder 态 × 授权态探测裁决、静态能力面、uid / 版本线、Stellar follow-startup 挂点提示。零授权可开（只读诊断）。
2. **L1 阈值重放**（SHL-007 的 P2 延伸）：`ThresholdReplayPolicy`（opt-in × applied 决策）+ `ThresholdReplayCoordinator`（写后回读校验内置）；开机恢复链并入 `REAPPLY_THRESHOLD` 动作（BOOT_COMPLETED 腿）；Stellar follow-startup 挂点提示与引导（伴随启动腿）。
3. **信号伪装页显示层策略分段**：L0 覆盖层（默认）/ L1 阈值覆盖（高级实验）/ L2 Hook（只说明不可用原因，不提供入口）—— 三者不再混称「信号增强」。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/feature/disguise/src/main/kotlin/com/abyss/tools/feature/disguise/ProviderProbeScreen.kt`
- `Abyss-Tools/feature/disguise/src/main/kotlin/com/abyss/tools/feature/disguise/ThresholdReplay.kt`
- `Abyss-Tools/feature/disguise/src/main/kotlin/com/abyss/tools/feature/disguise/DisguiseBootPolicy.kt`（`REAPPLY_THRESHOLD` 动作）
- 外部口径：Stellar INTEGRATION_GUIDE（follow_stellar_startup 权限 / Q8 共存声明）。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 探测页零授权可开（ToolAccess required=NONE），全部输出为展示性事实（hint 口径明示）。 |
| FR-002 | 探测页输入由 `ShizukuStatus` 快照驱动（授权 / 断连事件即重算），零缓存。 |
| FR-003 | 重放决策：opt-in（`threshold_replay_on_boot`）× applied（`threshold_applied`）缺一不重放（与 FEAT-027 同纪律）。 |
| FR-004 | 重放执行内置写后回读校验：未生效如实入诊断日志（DiagnosticsLog），绝不静默假装成功。 |
| FR-005 | 开机恢复链并入 `REAPPLY_THRESHOLD`（既有递增间隔重试链复用，零新链路）。 |
| FR-006 | 显示层策略三段互斥明示：L0 默认 / L1 高级实验 / L2 不可用原因说明（无入口、不注入）。 |

## 4. 契约与接口

- `ToolCatalog.ID_PROVIDER_PROBE`（`provider-probe`，SYSTEM 分类，零授权 modes 双档）；`AbyssRoot` 路由接 `ProviderProbeScreen`。
- `DisguiseBootPolicy.decide` 增 `thresholdOptIn` / `thresholdApplied`（带默认值，既有调用零破坏）。
- `DisguiseSettings` 增 `threshold_replay_on_boot` opt-in 位（默认关）。

## 5. 失败语义与边界

- 探测失败保守标（SHL-004 FR-001）；重放未生效如实记录（fail-closed）。
- 诚实边界：不做活跃 Provider 硬判定；Stellar 挂点只提示「已装 + 形态支持」，不声称「必然唤醒」。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | 纯 JVM 单测：`ThresholdReplayTest`（shouldReplay 矩阵 / 协调器写后回读三态）+ `DisguiseBootPolicyTest` 扩展（门限重放三例 + 兼容性锚点）全绿。 |
| AC-002 | 探测页零授权打开：`ToolCatalogTest` 的零权限工具集含 `provider-probe`（28 条全目录矩阵同步）。 |

## 7. 依赖与风险

**依赖**

- SHL-006（Provider 抽象 / 注册表）；SHL-007（L1 门限命令）；FEAT-027（开机恢复链）。

**风险**

- Stellar follow-startup 行为随外部版本演进（提示文案不承诺必然唤醒）；重放链已双护栏（写后回读 + 诊断留痕）。

## 8. 变更记录

| 版本 | 日期 | 说明 |
|---|---|---|
| 0.1 | 2026-12-05 | 创建（v0.11.14）：`ProviderProbeScreen`（只读诊断工具页）+ `ThresholdReplayPolicy` / `ThresholdReplayCoordinator` + `DisguiseBootPolicy` 增 `REAPPLY_THRESHOLD` + `ThresholdBoostCard` 增重放 opt-in 与 Stellar 挂点提示 + 信号伪装页显示层策略三段（L0 默认 / L1 高级实验 / L2 不可用说明）；单测 7 例 + 既有 3 例扩展。 |
