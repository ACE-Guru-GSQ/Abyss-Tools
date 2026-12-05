# N-LANG-004 · Lua 策略沙箱与签名规则包

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**规划中 · 静态门禁已落地，沙箱待实现** ｜ 优先级：**P1** ｜ 里程碑：**M2** ｜ 承载形态：**新增能力（边界层）** ｜ 基线：**v0.11.9 / versionCode 83** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-LANG-004` |
| 所属域 | 新增能力 |
| 承载形态 | 新增能力（边界层） |
| 当前状态 | 规划中 · `tools/validate_lua.py` 已落地；LuaJ 沙箱与规则包未实现 |
| 优先级 / 里程碑 | P1 / M2 |
| 组织与基线 | 上游 `N-LANG-001`；`N-BP-001/002`、`N-VIR-002/003`、`DC-007`、`UPD-008`、`N-SEC-001` |
| 标签 | Lua · 沙箱 · 签名规则包 · 热更新 · fail-closed |

## 1. 目标与范围

现有 `BlueprintEngine` 的 IF / GOTO / REPEAT / CALL 是**纯数据比较**（`N-BP-001` FR-002 明确「不执行任意代码」）；`N-BP-002` 触发器总线需要事件→守卫→参数的表达式逻辑；`N-VIR-002/003` 的判定融合与规则需要「不发版即可更新」。Lua 作为**受限策略脚本**，经 `abyss-patch-v1` + detached 签名下发，复用 `PatchEngine` 的备份→应用→回滚 —— 这是四种语言里唯一能「热更新且不改 APK」的。

范围：`core/script/src/main/resources/lua/**`（内置沙箱模板）、`feature/blueprint/**/policy/**`、virus-guard 仓 `rules/**`、`feature/scriptlab/**`（仅语言注册）。

## 2. 现状锚点

- `N-BP-001`（已实现，27 例单测）：步骤链纯数据，`BlueprintEngine` 不改写。
- `N-BP-002`（已实现，20 例单测）：7 类事件 + 阈值 / 包名 / 冷却；守卫表达式尚无脚本能力。
- `N-VIR-003`（已实现 · 纯 JVM 内核）：ClamAV 级本地签名库与差量更新，规则更新通道成熟。
- `DC-007` / `UPD-008`：`patch-manifest.json` + `replace/add/delete` + 路径穿越拒绝 + 整体回滚。
- `N-SEC-001`：清单 detached 签名（Ed25519 / minisign），验签失败整页 Error。
- `feature/scriptlab`：`ScriptLang` 枚举现有 Python 等语言注册，遵循「运行时缺失诚实标注、不假装可跑」（`FEAT-014` FR-002）。

## 3. 改动落点

| 落点 | 内容 |
| --- | --- |
| `:core:script`（新建，纯 JVM） | LuaJ（版本进 `gradle/libs.versions.toml`），`LuaSandbox.kt` 负责加载 / 沙箱 / 超时；M2 **不引入 `.so`**，主壳「无 native 库」声明保持 |
| `feature/blueprint` | `DC-008` 增加可选 `policy` 字段（`LUA` 步骤 / 触发器守卫），旧 JSON（仅 `steps + schedule`）100% 向前兼容（`N-BP-001` FR-004） |
| virus-guard 仓 `rules/*.lua` | 判定策略 / 融合权重 / 白名单规则，作为 `HUB-008 make_patch.py` 的增量载荷；`N-SEC-001` 的 detached 签名覆盖规则包摘要 |
| `feature/scriptlab` | `ScriptLang` 枚举增 `LUA("Lua", "lua")`，与 Python 同款「运行时缺失诚实标注」 |
| 门禁 | `tools/validate_lua.py`（已落地）：块关键字配对 + 禁用库静态扫描，入 `local_gate.sh [6/6]` |

### 3.1 沙箱红线（fail-closed）

- 禁用 `os.execute` / `io.*` / `package.loadlib` / `debug` / `require` 任意路径 / `load` `loadstring` `dofile` `loadfile`；只注入白名单宿主 API：`abyss.getVar/setVar`、`abyss.shell(token, params)`（**token 化命令，不给原始 shell**）、`abyss.log`、`abyss.emit`。
- 指令数 / 内存 / 执行时间三重上限，超限即终止并记失败；脚本来源仅限「签名补丁通道」或「用户在 ScriptLab 手写并二次确认」。
- 验签失败 / 语法错 / 沙箱逃逸尝试 → 整包拒绝并给人话错误，绝不降级成「无签名也放行」。

## 4. 功能需求

| 编号 | 需求描述（原子、可验证） |
| --- | --- |
| FR-001 | Lua 只做策略与规则，不承载 UI / 不替代 Kotlin 编排；`BlueprintEngine` 执行主链保持 Kotlin。 |
| FR-002 | 规则包经 `PatchEngine` 应用，坏包 / 写失败整体回滚（`DC-007` FR-004）。 |
| FR-003 | `.lua` 载荷摘要纳入 minisign 签名链（`N-SEC-001` FR-001/004 扩展），域白名单不变。 |
| FR-004 | 沙箱逃逸用例集入 `QA-006`；Lua 占比 ≤ 4%。 |
| FR-005 | M3 若落地 C++ native runtime，再评估 Lua 5.4 JNI 统一 runtime；本期禁止预置 `.so`。 |
| FR-006 | 静态门禁必须先于运行时：禁用库 / 块结构错误在 CI 阶段即红，不把问题留给沙箱兜底。 |

## 5. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | 端到端演练：「`make_patch.py` 打规则包 → minisign 验签 → `PatchEngine` 应用 → 篡改一个字节后整包拒 → 回滚目标零残留」留档。 |
| AC-002 | 旧蓝图 JSON 全量回归通过（`N-BP-001` 既有 27 例 + `N-BP-002` 20 例零回归）。 |
| AC-003 | Lua 沙箱禁用库用例 100% 被拒；`validate_lua.py --self-test` 13 例全绿。 |
| AC-004 | 指令数 / 内存 / 超时三重上限各有一条超限用例，且失败不吞异常。 |
| AC-005 | `python3 tools/lang_budget.py` 报 Lua ≤ 4%，且 `.lua` 只出现在白名单目录。 |

## 6. 失败语义与边界

- 验签失败 / 语法错 / 沙箱逃逸 → 整包拒绝，人话错误，不解析、不执行半包。
- 规则包写失败 → 回滚到上一版本，`PatchEngine` 备份目录零残留。
- ScriptLab 侧运行时缺失 → 枚举标注「不可用」，不伪造可跑状态。

## 7. 依赖与风险

**依赖**：LuaJ（纯 JVM，无 native）、`DC-007/008`、`UPD-008`、`HUB-008`、`N-SEC-001`、`ARC-008`、`tools/validate_lua.py`。

**风险**：

- LuaJ 与 Lua 5.4 语义差异 → 规则包只用交集子集（无 goto、无位运算），版本进 `libs.versions.toml` 钉死；
- 沙箱逃逸 → 静态禁用库 + 三重上限 + `QA-006` 用例集，缺一不可；
- 规则包体积膨胀 → 走增量载荷与 `N-SEC-001` 摘要校验，不整包重发。

## 8. 不做清单

Lua 写业务 UI；Lua 替代 `DC-008` JSON 步骤链；未签名来源的 Lua 自动执行；在 `core:*` 放 `.so`；把 `BlueprintEngine` 改写为脚本解释器。

## 9. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-05 | 从 `N-LANG-001 §4.3` 拆分；静态门禁 `validate_lua.py` 随总纲 PR 落地，补 FR-006 与 AC-003/AC-004 可验证口径。 |