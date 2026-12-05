# SHL-006 · PrivilegedProvider 抽象与 Provider 探测

> 深渊工具 Abyss Tools · 软件规格说明书（核心）  
> 状态：**已实现（v0.11.14）** ｜ 优先级：**P1** ｜ 里程碑：**M1** ｜ 承载形态：**Android 库（core:shell 纯 JVM 内核 + app 侧装配）** ｜ 基线：**v0.11.13 / versionCode 87** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `SHL-006` |
| 所属域 | 核心 |
| 承载形态 | Android 库 |
| 当前状态 | 已实现（v0.11.14 · `PrivilegedProvider.kt` + `ShizukuVariant` 增补） |
| 优先级 / 里程碑 | P1 / M1 |
| 组织与基线 | abyss-tool 组织 + 6 外部仓库克隆研究（2026-12-05）；v0.11.13 / versionCode 87 |
| 标签 | Provider · 变体注册表 · follow-startup |

## 1. 目标与范围

把「Shizuku 之外还有 Stellar / Shevery / AxManager / Shizuku+ / Sui 等兼容服务端」从注册表展示升级为能力面抽象：`ProviderId` / `ProviderCapability` / `ProviderState` / `ProviderRegistry`（静态能力面）+ `ProviderDetector`（纯 JVM 探测内核），支撑能力探测页与 P2 Stellar 重放引导。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/core/shell/src/main/kotlin/com/abyss/tools/core/shell/PrivilegedProvider.kt`
- `Abyss-Tools/core/shell/src/main/kotlin/com/abyss/tools/core/shell/ShizukuVariants.kt`（`STELLAR` / `AXMANAGER` 增补 + `providerId` 映射）
- 外部核实：Stellar = `roro.stellar.manager`（MPL-2.0，INTEGRATION_GUIDE Q8 声明与 Shizuku 可共存，follow_stellar_startup 权限）；AxManager = `frb.axeron.manager`（Apache-2.0，v3.0 按签名证书 + per-uid 授权 + AX-Stealth）。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 探测失败保守标记（NOT_INSTALLED / DEGRADED），不猜测活跃 Provider（延续 SHL-004 v0.2 纪律）。 |
| FR-002 | 静态能力面注册表逐变体带来源注释；Stellar 独有 FOLLOW_STARTUP / PERSISTENT_CONFIG，其余不虚标。 |
| FR-003 | 能力放行公式不变：`PrivilegeSnapshot.allows(required)`；ProviderState 全部字段仅展示 hint。 |
| FR-004 | 排序语义：AVAILABLE 优先 → Stellar → Shevery → AxManager → 官方兜底；只影响展示与引导。 |
| FR-005 | 纯 JVM 可测：探测输入显式（installedPackage / binderAlive / authorized / uid），不直连 PackageManager。 |

## 4. 契约与接口

- `ShizukuVariant` 增 `providerId`（既有构造调用点零破坏：新参带默认值行为等价——实为必填字段，全表六项登记）。
- `ShizukuStatus.Running` / `ShizukuFacet` 增 `followStartupVariants`（带默认值，既有构造零改动）。
- `app/AndroidManifest.xml` queries 增 `roro.stellar.manager` / `frb.axeron.manager`。

## 5. 失败语义与边界

- 坏输入 / 探测异常一律 fail-closed 标不可用，绝不猜「当可用」。
- 不做「活跃变体」硬判定：binder 在时装了哪个变体都可能是服务端，`note` 措辞用「疑似」。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | 纯 JVM 单测 `PrivilegedProviderTest`：探测矩阵（5 态）/ 能力面（6 变体）/ 排序 / follow-startup 过滤 / 包名锚点全绿。 |
| AC-002 | 既有 `ShizukuCommandsTest` 等核心单测回归零破坏（新字段带默认值）。 |

## 7. 依赖与风险

**依赖**

- SHL-004（变体注册表 / 状态扇出）；ARC-011（能力集合放行公式）。

**风险**

- 静态能力面随外部版本演进需人工复核（注册表注释已写来源，改值须带出处）。

## 8. 变更记录

| 版本 | 日期 | 说明 |
|---|---|---|
| 0.1 | 2026-12-05 | 创建（v0.11.14）：`PrivilegedProvider.kt`（ProviderId / ProviderCapability / ProviderState / ProviderRegistry / ProviderDetector）；`ShizukuVariant` 增 STELLAR / AXMANAGER + providerId；`Running.followStartupVariants` 扇出；queries 增两包名；单测 14 例。 |
