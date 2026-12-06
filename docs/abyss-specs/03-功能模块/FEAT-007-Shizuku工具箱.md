# FEAT-007 · Shizuku 工具箱

> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**基线已实现** ｜ 优先级：**P1** ｜ 里程碑：**M0** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-007` |
| 所属域 | 功能 |
| 承载形态 | 主壳内置 |
| 当前状态 | 基线已实现 |
| 优先级 / 里程碑 | P1 / M0 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | ShizukuKit · appops · 控制台界面 |

## 1. 目标与范围

appops 查改 / settings 读写 / dumpsys 白名单摘要面板 / 指令历史 50 条；2026-12-05 迭代重做页面骨架（通道状态带 / 图标导航 / 结果抽屉），与系统控制中心的表单视觉区分开。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/feature/shizukukit/src/main/kotlin/com/abyss/tools/feature/shizukukit/KitCommands.kt`
- `Abyss-Tools/feature/shizukukit/src/main/kotlin/com/abyss/tools/feature/shizukukit/AppOpsPanel.kt`
- `Abyss-Tools/feature/shizukukit/src/main/kotlin/com/abyss/tools/feature/shizukukit/SettingsPanel.kt`
- `Abyss-Tools/feature/shizukukit/src/main/kotlin/com/abyss/tools/feature/shizukukit/HistoryPanel.kt`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 指令模板统一经 KitCommands（纯 JVM 可单测），禁止 UI 拼命令。 |
| FR-002 | dumpsys 只输出白名单摘要，禁止无限制透传全量输出。 |
| FR-003 | 历史 50 条上限，支持复制与清空。 |
| FR-004 | 每个动作记录到会话日志并可撤销（若系统支持逆操作）。 |
| FR-005 | 页面信息架构固定为「通道状态带 → 四分区（授权 / 设置 / 诊断 / 历史）→ 当前分区内容 → 结果抽屉」；就绪时状态带压成一行，不得常驻整卡门禁。未就绪时不渲染状态带，复用全站同一行 `ShizukuGateNotice`（授权动作收口到「仪表盘 · 权限中心」，页面内不放「启动 / 去授权」按钮）。 |
| FR-006 | 原始 stdout / stderr 默认折叠为一行结论（状态 + exit + 耗时），点开后才能看到命令原文与输出；禁止让终端文本占据首屏。 |
| FR-007 | 写操作（appops set / settings put）必须先弹确认，成功后回读真实状态；回读不一致时如实提示，不得把命令成功当成已生效。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

沿用宿主既有契约（`PluginContract.HOST_API_VERSION = 1`、`SemVer`、`UiState` 三态），本单元不新增跨模块接口。

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | KitCommandsTest 覆盖 appops / settings / dumpsys 三类命令构造与转义。 |
| AC-002 | 页面骨架：四分区导航可切换且不丢输入态（历史回填跨分区存活）；状态带在就绪 / 未授权 / 未运行三态下均给出可点击的下一步动作。 |
| AC-003 | 结果抽屉：默认折叠仅一行；展开后含命令原文、stdout、stderr 与复制；四个面板共用同一抽屉组件。 |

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
| 0.4 | 2026-12-05 | 合入权限中心纪律：未就绪改用全站一行 `ShizukuGateNotice`（中性底，无就地启动 / 授权按钮），`KitConsoleStrip` 只在就绪时渲染状态带（变体 × 执行次数 × 最近耗时）；底色一律中性，OK / WARN 只落在徽章上。 |
| 0.3 | 2026-12-05 | 页面重做：FR-005 ~ FR-007 / AC-002 ~ AC-003；门禁卡改通道状态带（变体 × 执行次数 × 最近耗时），TabRow 改图标导航，新增 `KitResultDock` 结果抽屉，AppOps 改选择器 + 大字状态卡，设置给「旧值 → 新值」对照，诊断加类别过滤，历史改点列时间轴。命令层与白名单零改动。 |
| 0.2 | 2026-11-27 | B-14 收口：`KitCommands.requireSafeToken` 从元字符黑名单收敛为复用 `ShizukuCommands.requireSafeToken` 白名单（`^[A-Za-z0-9._:-]+$`）—— 黑名单漏拦 `/` 路径穿越与 `-` 开头选项形态（`--help` 可被当 appops op 解析）。putSetting 的 shellQuote 值域与 dumpsys 精确白名单不变。回归用例：`KitCommandsTest` B-14 两例。 |

