> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**已实现（v0.10.9）** ｜ 优先级：**P0** ｜ 里程碑：**M1** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.10.5 / versionCode 51** ｜ 编制日期：**2026-11-28**

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-041` |
| 所属域 | 功能 |
| 承载形态 | 主壳内置 |
| 当前状态 | 已实现（v0.10.9） |
| 优先级 / 里程碑 | P0 / M1 |
| 标签 | 占位治理 · 能力映射 · 下线决策 |
| 关联规格 | `FEAT-002`、`ARC-010`、`SRS-004`、`深渊工具_整体增强方案.md`（转正计划修订）、外部审计报告「功能完善度盘点」 |
| 建议落盘路径 | `docs/abyss-specs/03-功能模块/FEAT-041-占位工具处置与能力映射.md` |

---

## 1. 目标与范围

外部审计（2026-11-28）将「4 个 `FRAMEWORK` 占位工具长期无主」列为 P0，要求**明确落地还是下线**。本规格给出处置决策并落地：**四个占位全部下线**，能力点映射到既有真实工具；`ToolStatus.FRAMEWORK` 枚举保留为词汇位（未来若引入真实能力按既有转正纪律走新 spec）。

### 处置决策与能力映射

| 占位（id） | 下线理由 | 能力归属（用户可达路径） |
| --- | --- | --- |
| `battery-doctor` 电池与性能 | 耗电排行 / 内存概览与 `syspower` 系统控制中心的电源域（Doze / 电池策略）重叠；batterystats 图表化属独立工程量，与其留一个不可进入的占位，不如删卡 | `设置 → 功能 → 系统控制中心（电源 / 显示域）` + 系统设置电池页 |
| `code-editor` 代码编辑器 | 与 `script-lab` 脚本实验室编辑器能力重叠；专业编辑器（Sora 级高亮/补全）需引入外部依赖，违背工具链冻结纪律 | `功能 → 终端与脚本 → 脚本实验室`（编辑 → 执行 → 历史一站直达） |
| `privacy-guard` 隐私守卫 | 敏感权限审计 / AppOps 改写 / 异常记录已被 `syspower` 隐私与管控域覆盖；FLAG_SECURE 自守属 `syspower` 后续小项 | `功能 → 系统控制中心 → 隐私与管控域`（授权总管 / 权限审计） |
| `time-shift` 临时时间修改 | `date -s` 写系统时间需要 root（Shizuku shell uid 2000 无权限），auto_time 关闭单独存在意义薄弱；「虚拟时钟」未实现且不可在客户端诚实落地 | `功能 → 内置终端`（root 环境手动 `date -s`）或系统设置 |

**范围内**：`ToolCatalog` 删除 4 条目 + 决策断言进 `ToolCatalogTest`；本规格与 `SPEC-INDEX` / `深渊工具_整体增强方案.md`（M2 转正计划修订为处置完成）同步。
**范围外（硬边界）**：`ToolStatus.FRAMEWORK` 枚举与渲染分支保留（词汇位，未来转正零成本）；不改任何真实工具页；不动发布链与版本契约（版本号由 auto-release 滚动）；外部审计其余项（R8 混淆需真机冒烟、10 个 UI 模块单测需 Robolectric 基建决策、归档仓治理、vcdiff/apex-hot-v1 引擎）均不在本规格范围，见 §5 边界。

---

## 3. 功能需求

| 编号 | 需求描述 |
| --- | --- |
| FR-001 | `ToolCatalog.tools` 中 `ToolStatus.FRAMEWORK` 条目数为 **0**；`battery-doctor` / `code-editor` / `privacy-guard` / `time-shift` 四个 id 不可再被 `byId` 命中。 |
| FR-002 | 功能页（NavHub）不再出现任何「路线图中」占位卡；分类数（10）与分类归属不变；工具总数 27 → 23 由数据驱动，禁止手写数字。 |
| FR-003 | 处置决策（下线理由 + 能力映射）落在本规格 §1 表格并同步 `深渊工具_整体增强方案.md`（M2 转正计划条目修订），防「文档漂移」。 |
| FR-004 | `ToolCatalogTest` 新增决策断言（FRAMEWORK 清零 + 四 id 拒绝命中）；既有 11 分类 / id 唯一 / PLUGIN.pluginId 断言保持全绿。 |

## 5. 边界与后续（审计项台账）

| 审计项 | 本批处置 | 说明 |
| --- | --- | --- |
| 4 个 FRAMEWORK 占位（P0） | ✅ 本批下线 | 见 §1 |
| 10 个 UI 模块零单测（P0） | ⏳ 部分 | `feature:settings` 补测试基建 + `SettingsSectionsTest`（纯 JVM 起步）；`app`（AbyssBackStack 需 compose-runtime 测试语义）/ Compose UI 模块需 Robolectric 基建决策，列后续 spec |
| `CloudChecker` 抽象占位（P1） | ⏳ 保留 | 病毒拦截云查询需 API key 与服务端配额决策，属 `abyss-plugin-virus-guard` 仓范畴 |
| `abyss-plugin-linux` M0/M1 待办（P1） | ⏳ 不动 | 引擎级插件仓独立推进，主仓范围外 |
| 归档仓 plugin.json 旧 owner（P1） | ⏳ 不动 | 归档仓只读纪律（克隆纪律），治理决策待用户 |
| vcdiff / apex-hot-v1 / variants 分档（P2） | ⏳ 不动 | 引擎工程，独立 spec 排期 |
| R8 混淆（P2） | ⏳ 不动 | 启用即随流水线直发用户，无真机冒烟前不启（一坏全坏）；候选下批，启用前需 keep 规则评审 + 真机验证 |
| targetSdk 28（P2） | 🚫 不动 | 刻意工程决策（终端引擎 SELinux 红线），非缺陷 |

## 6. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | `ToolCatalogTest`（含新增 FRAMEWORK 清零断言）全绿；功能页无「路线图中」卡。 |
| AC-002 | 页头统计与引导页分类一览数据驱动一致（23 项工具 · 10 分类）。 |
| AC-003 | `SettingsSectionsTest` 在 `feature:settings` 测试基建上全绿（模块单测从 0 到 1）。 |
| AC-004 | CI 全绿（assembleDebug/Release + test + spec-lint + PR 标题门禁）。 |

## 8. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-11-28 | 外部审计 P0「落地还是下线」决策落库：四个占位全部下线并做能力映射；`feature:settings` 测试基建起步；审计其余项台账化。 |
