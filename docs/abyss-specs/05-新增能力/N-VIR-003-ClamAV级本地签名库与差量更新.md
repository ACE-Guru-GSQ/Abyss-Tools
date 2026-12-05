# N-VIR-003 · ClamAV 级本地签名库与差量更新

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**已实现（v0.10.26 · 纯 JVM 内核）** ｜ 优先级：**P1** ｜ 里程碑：**M2** ｜ 承载形态：**新增能力** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-VIR-003` |
| 所属域 | 新增能力 |
| 承载形态 | 新增能力 |
| 当前状态 | 已实现（v0.10.26：core/common/virus 的 SignatureDatabase / SignatureShardStore / SignaturePatchPlanner / SignatureFreshness / HashBlacklistStore / SignatureDbChecker） |
| 优先级 / 里程碑 | P1 / M2 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | ClamAV · 差量 |

## 1. 目标与范围

本地签名库移植（全量约 300MB、每日差量 1–2MB），CDN 差量更新 + 按需分片加载 + 哈希黑名单。

本单元为**纯 JVM 内核**：分片存储、版本化、差量链规划、新鲜度判定与黑名单编辑全部零 Android 依赖；文件 / 网络 IO 由上层实现 `SignatureShardStore` 与下载器接管。

## 2. 现状锚点（克隆研究实测）

- `abyss-plugin-virus-guard/ROADMAP.md`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 签名库版本化，差量包必须带 sha256 与 from/to 版本链。 |
| FR-002 | 按需分片加载，扫描时不把全量库一次性载入内存。 |
| FR-003 | 差量应用复用 abyss-patch-v1 的备份/回滚纪律。 |
| FR-004 | 签名库过期超过阈值时显著提示「特征库已过期」而非静默继续。 |
| FR-005 | 哈希黑名单独立存储，支持用户自定义条目与导入导出。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

本单元纯 JVM 内核已落地（v0.10.26），对外契约如下：

```kotlin
// FR-001 / FR-002：版本化分片库
data class SignatureEntry(val sha256: String, val name: String, val severity: Verdict = Verdict.MALICIOUS)
interface SignatureShardStore {                       // 分片读 / 写 / 删（上层用文件 / SQLite 实现）
    fun shardPrefixes(): Set<String>
    fun readShard(prefix: String): List<SignatureEntry>
    fun writeShard(prefix: String, entries: List<SignatureEntry>)
    fun removeShard(prefix: String)
    fun removeAll()
}
class SignatureDatabase(val dbVersion: String, val updatedAtMs: Long, shardStore: SignatureShardStore) {
    fun lookup(sha256: String): SignatureEntry?       // 只加载命中分片（带缓存）
    fun freshness(nowMs: Long, policy: FreshnessPolicy): FreshnessAssessment
}

// FR-001 / FR-003 / FR-005：差量链规划（纯计算，应用由上层执行）
object SignaturePatchPlanner {
    const val MAX_PATCH_BYTES: Long
    const val MAX_TOTAL_BYTES: Long
    fun plan(currentVersion: String, patches: List<SignaturePatch>, ...): PatchPlan
}
sealed interface PatchPlan { data class Applicable(...) ; data class Rejected(val reason: PatchRejectReason, val message: String) }

// FR-004：新鲜度
enum class SignatureFreshness { FRESH, STALE, EXPIRED, UNKNOWN }
object SignatureFreshnessEvaluator { fun evaluate(updatedAtMs: Long, nowMs: Long, policy: FreshnessPolicy): FreshnessAssessment }

// FR-005：独立黑名单存储（内置 / 用户分离 + 导入导出）
class HashBlacklistStore { fun importFrom(text: String, mode: BlacklistImportMode): BlacklistImportResult ; fun exportToText(): String }

// 接入 N-VIR-002 判定管线
class SignatureDbChecker(database: SignatureDatabase, nowMsProvider: () -> Long, policy: FreshnessPolicy) : VerdictChecker  // priority=15
```

与既有系统的边界必须沿用：

- `PluginContract.HOST_API_VERSION = 1`（只增不减）与 `PluginManifest` schema。
- `AbyssChannels` 渠道常量 + `ChannelPolicy` / `FetchHostPolicy` 运行时白名单。
- `SemVer` 版本比较、`UiState` 三态、`Result.toUiState()` 统一出口。
- 资产一律 SHA-256 校验 + 备份 → 应用 → 失败回滚（`abyss-patch-v1` 纪律）。
- 纯 JVM 可测边界：指令编排 / 解析 / 排程数学 / 防护逻辑零 Android 依赖。

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 差量链任一校验点不过（无起点 / 链不连续 / 重复段 / 版本非递增 / 体积超限）即 `PatchPlan.Rejected`，上层必须回退整包而非静默继续。
- 特征库过期或从未更新时，判定管线额外给出 UNKNOWN 提示，绝不用过期库的"干净"结论冒充可信 CLEAN。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | 断网时使用最近一次成功更新的签名库并展示过期天数。 |
| AC-002 | 纯 JVM 单测覆盖 FR-001~FR-005：分片按需加载、差量链 fail-closed、四档新鲜度、黑名单导入导出与 STRICT 拒绝。 |

> 验收方法：纯 JVM 单测（`./gradlew test`）/ CI 门禁脚本 / 真机回归清单（Android 15 与 16 各一台）/ 通道清单校验，按单元性质择一或组合。

## 7. 依赖与风险

**依赖**

- N-VIR-002

**风险**

- 300MB 全量库对存储与首次下载是重负担。

## 8. 变更记录

| 版本 | 日期 | 说明 |
|---|---|---|
| 0.1 | 2026-11-21 | 基于 abyss-tool 组织 19 仓库克隆研究创建；对齐 v0.9.5 基线。 |
| 0.2 | 2026-12-05 | v0.10.26 落地纯 JVM 内核：SignatureDatabase（SemVer 版本 + 分片按需加载 + 命中缓存）/ SignatureShardStore（分片存储抽象 + 内存实现）/ SignatureEntry / SignaturePatchPlanner（from→to 链衔接 + 体积上限 fail-closed）/ SignatureFreshnessEvaluator（四档新鲜度 + 过期人话提示）/ HashBlacklistStore（内置与用户分离 + 导入导出）/ SignatureDbChecker（接入 N-VIR-002 管线，priority=15）。新增 47 例纯 JVM 单测。 |
