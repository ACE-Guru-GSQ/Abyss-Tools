# N-ENG-010 · 发布说明质量门禁

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**已实现（v0.9.19–v0.9.20 · B-05 收口）** ｜ 优先级：**P2** ｜ 里程碑：**M1** ｜ 承载形态：**新增能力** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-ENG-010` |
| 所属域 | 新增能力 |
| 承载形态 | 新增能力 |
| 当前状态 | 已实现（v0.9.19–v0.9.20 · B-05 收口） |
| 优先级 / 里程碑 | P2 / M1 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | 发布说明 · 质量门禁 |

## 1. 目标与范围

当前 v0.9.5 的 notes 仅「Merge PR #4: Fix security and functional bugs」，信息量不足；建立发布要点质量门禁。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/docs/release-notes/v0.9.0.md`
- `Abyss-Tools-Release/changelog.json`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 每个版本的 release-notes 至少 3 条要点，含用户可见变化与风险提示。 |
| FR-002 | auto-release 在 PR 标题不适合作发布要点时，要求 dispatch 输入或回退到 release-notes 文件。 |
| FR-003 | changelog.json 的 notes 与 markdown 必须语义一致且非空模板。 |
| FR-004 | breaking 变更必须在要点首条显著标注。 |
| FR-005 | CI 校验要点条数与空模板，失败阻断发布。 |
| FR-006 | notes 任一条目（含列表项与非首行）不得以 GitHub 自动生成的合并消息开头（`Merge pull request #N …` / `Merge branch …` / `auto-merge …`）；正文里的功能描述（如「自动合并（auto-merge）开关」）不受限。 |
| FR-007 | auto-release 发布前若缺 `docs/release-notes/vX.md`，须就地生成一份 N-ENG-010 合规说明并并入版本推进提交（缺口不再随自动发布扩大）；生成器 `tools/gen_release_note.py` 自带 `--self-test`，产出前经发布侧同一门禁自校验，不合格拒写（fail-closed）。 |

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
| AC-001 | 提交仅含「fix bugs」的发布要点时 CI 拒绝发布。 |
| AC-002 | 以 `- Merge pull request #12 …` 作首条要点，或把 `Merge branch …` 放在第二条，门禁均拒绝并指到具体行号。 |
| AC-003 | 缺说明版本自动发布后，主仓出现 `docs/release-notes/vX.md` 且通过 N-ENG-010；`gen_release_note.py --self-test` 覆盖「坏输入（合并消息 / 占位符）必被滤除」「产出必过门禁」双侧夹具。 |

> 验收方法：纯 JVM 单测（`./gradlew test`）/ CI 门禁脚本 / 真机回归清单（Android 15 与 16 各一台）/ 通道清单校验，按单元性质择一或组合。

## 7. 依赖与风险

**依赖**

- SRS-003

**风险**

- 无新增外部依赖；行为变更需回归既有单测。

## 8. 变更记录

| 版本 | 日期 | 说明 |
|---|---|---|
| 0.1 | 2026-11-21 | 基于 abyss-tool 组织 19 仓库克隆研究创建；对齐 v0.9.5 基线。 |
| 0.2 | 2026-11-27 | 状态同步：v0.9.19–v0.9.20 B-05 闭环（validate_release_notes.py 逐文件门禁入 CI + publish_release.py 发布侧 fail-closed 共用 notes_gate）；规格状态由「规划中」更正为「已实现」。 |
| 0.3 | 2026-12-05 | 结构性收口 issue #116：新增 `tools/gen_release_note.py`（缺说明就地生成 + 产出前过门禁自校验 + `--self-test`），接进 auto-release 版本推进提交；缺口随自动发布不再扩大（FR-007 / AC-003）。 |

