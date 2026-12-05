# N-LANG-008 · 门禁、信任链与版本联动

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力 · 贯穿 M2–M4）  
> 状态：**实现中 · M2 Python 门禁部分已落地** ｜ 优先级：**P1** ｜ 里程碑：**M2 → M4** ｜ 承载形态：**工程规范** ｜ 基线：**v0.11.9 / versionCode 83** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-LANG-008` |
| 所属域 | 新增能力 / 工程规范 |
| 承载形态 | 工程规范 |
| 当前状态 | 实现中 · M2 Python 门禁部分已落地（native / 签名载荷部分随 M3 推进） |
| 优先级 / 里程碑 | P1 / M2–M4 |
| 组织与基线 | 上游 `N-LANG-001`；`N-ENG-001`、`N-ENG-008`、`N-SEC-001`、`N-CMP-003` |
| 标签 | 门禁 · 同源 · 信任链 · 16KB · 版本联动 |

## 1. 目标与范围

把语言边界从「文档纪律」变成「CI 事实」：本地与 CI 同源（`N-ENG-001`）、规格登记完整（`N-ENG-008`）、资产签名与 16KB 校验不因新增语言而漏（`N-SEC-001` / `N-CMP-003`）。

范围：`tools/**`、`.github/workflows/**`、`SPEC-INDEX.md`、`docs/release-notes/**`、发布仓 / 插件中心签名链。

## 2. 现状锚点

- `tools/local_gate.sh`：`--jvm` 原 5 步 Python 门禁（其中步骤号重复，本轮修正为 6 步）；`full` = Gradle 双变体 + 单测 + Python。
- `.github/workflows/ci.yml`：`manifests` 直接调用 `local_gate.sh --jvm`；`pr-guard` 调 `tools/pr_guard.py`；`build` 跑 `assembleDebug/Release` + `test`。
- `tools/spec_lint.py`：编号唯一 / 头字段 / 孤儿三项校验，正则 `N-[A-Z]+-\d{3}` 已覆盖 `N-LANG-*`。
- `SPEC-INDEX.md`：`05-新增能力` 63 份 → 本轮 71 份。

## 3. 门禁改造（已落地 / 待落地）

| 位置 | 改动 | 状态 |
| --- | --- | --- |
| `tools/lang_budget.py` + `tools/lang_budget_whitelist.txt` | 语言占比 + §3.1 目录白名单 + 例外登记（带 spec 编号）；`--json` / `--self-test` | 已落地 |
| `tools/validate_shell_templates.py` | 占位符 schema / 元字符 / `templates.json` / `shellcheck`；`--self-test` | 已落地 |
| `tools/validate_lua.py` | 块配对 + 禁用库静态扫描；`--self-test` | 已落地 |
| `tools/pr_guard.py` | 新增 **R5** 语言目录红线 + 路径级规则去重 + 自检扩到 23 例 | 已落地 |
| `tools/local_gate.sh` | `--jvm` 扩为 `[1/6]`~`[6/6]`，修正原「`[2/5]` 重复、缺 `[3/5]`」的编号缺陷；语言门禁先自检再实扫 | 已落地 |
| `.github/workflows/ci.yml` | `manifests` 注释同步 6 步与 R5；`pr-guard` 注释补 R5 与本地命令 | 已落地 |
| `SPEC-INDEX.md` | 登记 `N-LANG-001`~`008`，`05-新增能力` 63 → 71，总数 250 → 258 | 已落地 |
| `QA-008` | 增八组 FR → 门禁/用例 → AC 追溯 | 已落地 |
| `ci.yml` `build` | 增 `zipalign -P 16` / `readelf` 段对齐（M3，随 `N-LANG-005`） | 待落地 |
| `release.yml` / `auto-release.yml` / 插件仓 `plugin-release.yml` | 含 `.so` 产物发布前过 16KB；apksigner 指纹校验不变 | 待落地（M3） |
| 发布仓 / 插件中心 `*.minisig` | detached 签名覆盖新增 `.lua` / `.sh` 载荷摘要 | 待落地（M2 后续） |

## 4. 功能需求

| 编号 | 需求描述（原子、可验证） |
| --- | --- |
| FR-001 | `bash tools/local_gate.sh --jvm` 与 CI `manifests` 输出一致；fork PR 无 secrets 时 `--jvm` 仍可跑。 |
| FR-002 | 语言门禁三条各自带 `--self-test`，且自检失败即红 —— 不允许「空跑通过」被当成已校验。 |
| FR-003 | 新增 `N-LANG-*` 编号必须登记 `SPEC-INDEX.md`，`spec_lint.py` 零孤儿、零缺字段。 |
| FR-004 | PR Guard R5 与 `lang_budget` 目录校验必须给出**同一答案**（同一文件不能一个放行一个拒绝）。 |
| FR-005 | 失败退出码语义固定：0 通过 / 1 违规 / 2 环境错；禁止把环境错降级成 0。 |
| FR-006 | 归档仓审计 `audit_archived_repos.py` 零漂移；本组改动不得触碰 14 个 archived 仓。 |

## 5. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | 本地 `local_gate.sh --jvm` 六步全绿，且与 CI `manifests` 日志步骤一一对应。 |
| AC-002 | 三条语言门禁的 `--self-test` 在 CI 日志中均有输出（9 / 13 / 23 例口径）。 |
| AC-003 | `spec_lint.py` 报「258 个已登记规格 / 258 个文件，编号唯一，头字段齐全，无孤儿」。 |
| AC-004 | 构造违规样例（kotlin 源集内 `.java`、未声明 token 的模板、`os.execute` 的 Lua）三例均被拦，且改回后即绿（门禁双向验证）。 |
| AC-005 | 归档仓审计在 CI `manifests` 中原样通过。 |

## 6. 失败语义与边界

- 门禁脚本自身出错（找不到仓库根 / 解析失败）→ 退出码 2，CI 红，不静默跳步。
- 例外表缺 spec 编号 → 视为未登记，红；过期例外同样红（债务必须偿还）。
- 门禁改动必须同 PR 更新 `ci.yml` 注释，否则注释漂移即视为文档缺陷。

## 7. 依赖与风险

**依赖**：`N-ENG-001`、`N-ENG-008`、`N-SEC-001`、`N-CMP-003`、`QA-008`、Python 3.10+（stdlib，无第三方）。

**风险**：

- 「CI 绿本地红」→ 同源脚本（FR-001）；
- 门禁空跑 → `--self-test`（FR-002）；
- 阈值与 spec 漂移 → 阈值集中在 `lang_budget.py` 常量，spec §0 与 §9 同步留痕（D-1）。

## 8. 不做清单

不在门禁里做网络请求（除既有 `audit_archived_repos.py`）；不引入第三方 Python 依赖；不把语言门禁做成「警告不阻断」；不改归档仓。

## 9. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-05 | 从 `N-LANG-001 §4.7` 拆分；M2 Python 门禁部分随总纲 PR 落地（含 `local_gate.sh` 步骤号缺陷修正）；native / 签名载荷部分留 M3。 |