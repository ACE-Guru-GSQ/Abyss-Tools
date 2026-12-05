# N-LANG-003 · Shell 命令资产与 bootstrap

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**规划中 · 静态门禁已落地，模板资产待迁移** ｜ 优先级：**P1** ｜ 里程碑：**M2** ｜ 承载形态：**新增能力（边界层）** ｜ 基线：**v0.11.9 / versionCode 83** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-LANG-003` |
| 所属域 | 新增能力 |
| 承载形态 | 新增能力（边界层） |
| 当前状态 | 规划中 · `tools/validate_shell_templates.py` 已落地；命令模板尚未资产化 |
| 优先级 / 里程碑 | P1 / M2 |
| 组织与基线 | 上游 `N-LANG-001`；`ShizukuCommands.kt` / `N-TERM-002` / `LIN-001` |
| 标签 | Shell · 命令模板 · bootstrap · shellcheck · 注入防护 |

## 1. 目标与范围

把散落在 `ShizukuCommands.kt` 里的命令串、以及 `N-TERM-002` / `LIN-001` 的 bootstrap 脚本，收成**受静态门禁约束的资产**：模板集中登记、占位符 schema 固定、危险元字符一律拒绝，执行路径仍然是 Kotlin → `ShellGateway` → Shizuku，**不新增执行入口**。

范围：`core/shell/src/main/resources/shell/**`、`app/src/main/assets/bootstrap/**`、`tools/**`。不含「让用户写 shell 直接跑」这类能力。

## 2. 现状锚点

- `core/shell/src/main/kotlin/.../ShizukuCommands.kt`：`dumpsys battery set ...` / `cmd connectivity` / `appops` / `pm` / `netpolicy` / `settings` 以 Kotlin 字符串拼接集中维护，`SHL-002` 规定指令模板集中维护 + `requireSafeToken` / `shellQuote`。
- `SEC-003`（Shizuku 注入防护）、`SHL-005`（1MB / 30s / StreamGuards）为既有硬约束。
- `N-TERM-002`（PTY 与 bootstrap，M3）要求 bootstrap 自包含在 App 私有目录、不依赖 Termux。
- 现有 Shell 文件仅 `tools/local_gate.sh`；模板资产为 0。

## 3. 改动落点

| 落点 | 内容 |
| --- | --- |
| `core/shell/src/main/resources/shell/commands/*.sh` + `templates.json` | 命令模板用 `{{token}}` 占位；`templates.json` 登记 `id` / `file` / `tokens`，与文件首行 `# tokens:` 声明一一对应 |
| `core/shell` Kotlin 侧（纯 JVM） | 新增 `ShellTemplateLoader`：加载模板 → `requireSafeToken` / `shellQuote` 填充 → 交 `ShellGateway.exec`；`ShizukuCommands.kt` 改为消费模板，**保持零 Android 依赖** |
| `app/src/main/assets/bootstrap/*.sh` | `N-TERM-002` 最小自包含工具集、PTY 会话启动、rootfs 解包（对齐 `LIN-001`「不依赖 Termux」） |
| 插件仓 `tools/` | `patch-release.yml` 的 inline shell 收敛为可复用脚本，四仓同构 |
| 门禁 | `tools/validate_shell_templates.py`（已落地）：占位符 schema / token 声明一致 / 未转义元字符 / `templates.json` 完整性 / `shellcheck -s sh -S warning` 零告警 / 禁止 `# shellcheck disable` |

## 4. 功能需求

| 编号 | 需求描述（原子、可验证） |
| --- | --- |
| FR-001 | 模板集中维护，业务页禁止拼 shell 字符串（`SHL-002` FR-004 / `SEC-003` FR-003）。 |
| FR-002 | 所有占位符经 `requireSafeToken` 白名单或 `shellQuote` 单引号转义；非法输入就地拒绝，不净化后执行。 |
| FR-003 | `ShizukuCommands.kt` / `ShizukuCommandsTest.kt` 保持纯 JVM 零 Android 依赖（`ARC-008`）。 |
| FR-004 | bootstrap 自包含在 App 私有目录，不依赖 Termux；命令输出守 1MB / 30s / `StreamGuards`。 |
| FR-005 | Shell 文件占比 ≤ 2%，且只落在 `N-LANG-001 §3.1` 白名单目录。 |
| FR-006 | 每个模板文件必须被 `templates.json` 登记（孤儿模板 = 红），且 `tokens` 声明集与使用集完全一致。 |

## 5. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | 注入用例（`; rm -rf /sdcard`、`$(id)`、反引号、未加引号管道）命令未构造且给出人话拒绝。 |
| AC-002 | 模板单测覆盖「伪装四件套」，`ShizukuCommandsTest` 既有用例零回归。 |
| AC-003 | Android 15 / 16 真机各跑一次 `dumpsys battery` 往返（`QA-003` 勾选）。 |
| AC-004 | `shellcheck -s sh -S warning` 零告警；`python3 tools/validate_shell_templates.py` 通过且 `--self-test` 9 例全绿。 |
| AC-005 | `python3 tools/lang_budget.py` 报 Shell ≤ 2%。 |

## 6. 失败语义与边界

- 占位符非法 / 未声明 / 元字符未转义 → 门禁红，模板不得进仓；运行期填充失败 → 人话拒绝，不执行半截命令。
- `shellcheck` 缺失视为失败（CI ubuntu-latest 自带，本地需安装）；不允许用 `# shellcheck disable` 静默豁免。
- bootstrap 失败 → 回退非交互式终端并如实说明，不伪装成功（与 `N-TERM-002` FR-002 一致）。

## 7. 依赖与风险

**依赖**：`SHL-002`、`SEC-003`、`SHL-005`、`N-TERM-002`、`LIN-001`、`tools/local_gate.sh [6/6]`。

**风险**：

- 模板化被误解为「放宽注入门禁」→ FR-002 与 `--self-test` 用例锁死；
- 把业务逻辑写进 shell → PR Guard R5 + `lang_budget` 目录白名单双拦；
- `shellcheck` 版本差异导致告警漂移 → CI 与本地同用发行版自带版本，规则集固定为 `-S warning`。

## 8. 不做清单

不把 Shell 当业务逻辑语言；不允许用户脚本绕过 `ShellGateway` 直接执行；不因模板化放宽注入门禁；不在 Kotlin 源集内放 `.sh`（R5 红线）。

## 9. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-05 | 从 `N-LANG-001 §4.2` 拆分；静态门禁 `validate_shell_templates.py` 随总纲 PR 落地，补 FR-006 与 AC-004 自检要求。 |