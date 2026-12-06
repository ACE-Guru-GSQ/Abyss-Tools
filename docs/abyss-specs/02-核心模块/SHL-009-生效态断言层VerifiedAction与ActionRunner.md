# SHL-009 · 生效态断言层（VerifiedAction / ActionRunner / EffectScope）

> 深渊工具 Abyss Tools · 软件规格说明书（核心）  
> 状态：**已实现（P0）** ｜ 优先级：**P0** ｜ 里程碑：**M1** ｜ 承载形态：**纯 JVM** ｜ 基线：**v0.11.27** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `SHL-009` |
| 所属域 | 核心（core:shell 之上 / 功能页之下） |
| 承载形态 | 纯 JVM（零 Android 依赖，可单测） |
| 当前状态 | 已实现（P0：断言层 + 伪装四件套接线 + 静态门禁） |
| 优先级 / 里程碑 | P0 / M1 |
| 组织与基线 | 《Abyss-Tools 功能实现调研与重写方案》附录 A（从授权态到生效态） |
| 标签 | 生效态断言 · 读回验证 · 诚实边界 · fail-closed |

## 1. 目标与范围

把「命令下发成功」升级为「系统真的接受了」：每条系统动作 apply → wait → verify（读回断言）→ 失败自动 rollback，并把「改了什么 / 谁看得见 / 何时失效」建模为 [EffectScope] 显式声明。三层状态模型（方案 A.1）：

| 层 | 含义 | 承载 |
|---|---|---|
| L1 授权态 | Shizuku 运行 / 授权 / overlay 允许 | 既有 `PrivilegeSnapshot.allows`（不重建） |
| L2 下发态 | 命令发出、拿到退出码 | 既有 `gateway.exec()`（不重建） |
| L3 生效态 | 读回一致且 30 秒后仍成立、生效范围已知 | **本规格**（新增） |

## 2. 现状锚点

- `core/shell/src/main/kotlin/com/abyss/tools/core/shell/VerifiedAction.kt`（EffectScope / EffectState / VerifiedAction / ActionError 契约）
- `core/shell/src/main/kotlin/com/abyss/tools/core/shell/ActionRunner.kt`（执行器 + ActionSink 诊断出口）
- `core/shell/src/main/kotlin/com/abyss/tools/core/shell/VerifiedShellActions.kt`（A.4 断言表代码化：电量 / 设备名 / 蓝牙名 / 连接性）
- 消费方：`feature/disguise` 三屏（电量 / 机型 / 信号）+ `core/designsystem` 的 `EffectBadge` / `EffectScopeCard`
- 静态门禁：`tools/verified_action_guard.py`（local_gate 第 9 步，含 15 例自测）

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 每条 `VerifiedAction` 必须显式提供 `verify`（读回）与 `rollback`（回滚），构造缺参即被 `verified_action_guard.py` V1 拦截。 |
| FR-002 | `verify = { true }` 恒真假动作被静态门禁拒绝（方案 A.5.5 退出判据）。 |
| FR-003 | 读回两次（300ms / 1200ms）均不一致 → 自动 rollback 并返回 `Reverted`，绝不静默当成功。 |
| FR-004 | `EffectState` 四态中只有 `Applied` 允许绿色「已生效」语气；`ProfileOnly`（仅档案无消费方）独立成态。 |
| FR-005 | `EffectScope.invalidatedBy` 非空（声称「永不失效」= 撒谎，构造即拒）。 |
| FR-006 | 调用方协程取消（CancellationException）穿透执行器，不得吞成 Blocked / Reverted。 |
| FR-007 | 断言事件（APPLY / VERIFY / ROLLBACK + 成败 + 细节）经 `ActionSink` 桥接既有 `DiagnosticsLog`（Kind.EFFECT_VERIFY），不新建诊断中心。 |
| FR-008 | 伪装四件套接线：电量（四项全等 + UPDATES STOPPED 标记）、设备名 / 蓝牙名（读回逐字相等，回滚恢复原值）、连接性三开关（settings get 读回，回滚发反向命令）。 |
| FR-009 | UI 生效范围声明：`EffectBadge`（状态词 + 诚实标注 + 断言时刻）与 `EffectScopeCard`（改了什么 / 谁看得见 / 何时失效 / 是否需守护）上屏；「仅导出」「仅屏幕像素」「锁屏与下拉面板不显示」不再藏在注释里。 |
| FR-010 | 生效态层纯 Kotlin 零 Android 依赖（core:shell 不依赖 core:common；designsystem 不依赖 core:shell）。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。

## 4. 契约与接口

```kotlin
data class EffectScope(target, visibleTo, invalidatedBy: Set<String>, needsGuard, honestLabel)
sealed interface EffectState<out T> { Applied<T>; Reverted; Blocked; ProfileOnly }
data class VerifiedAction<T>(id, scope, apply, verify: suspend () -> T?, rollback, expect: (T) -> Boolean = { true })

class ActionRunner(sink: ActionSink, clock, verifyDelaysMs = [300, 1200]) {
    suspend fun <T> run(action: VerifiedAction<T>): EffectState<T>
}
```

verify 返回 null 只表示「读不到」（命令失败 / 网关异常，重试）；「settings 未设」用原始字面量 `"null"` 表达，绝不折成 null —— 否则删除类动作的成功态会被误判为读失败而回滚。

## 5. 失败语义与边界

- apply 抛异常 / 命令非零退出 → `Blocked(E_APPLY)`，人话 + 技术详情进诊断；
- 读回 null 或 expect 不过 → 重试一次 → 仍失败 → rollback → `Reverted`（含失效条件人话）；
- rollback 失败也如实记录，但不掩盖读回失败本身；
- 电量断言：level / status 严格全等；电源行老内核缺失（null）不参与断言，可读时必须全等（unplug = 任何可读电源行不得在供）；
- 机型档案 L2/L3 导出无系统消费方（N-SBX-001 未落地）→ `ProfileOnly`，UI 不出现绿色「已生效」。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | `ActionRunnerTest` + `VerifiedShellActionsTest` + `VerifiedEffectUiTest` 共 39 例纯 JVM 单测全绿（含假网关回放 / 取消穿透 / 回滚语义）。 |
| AC-002 | `tools/verified_action_guard.py --self-test` 15 例坏夹具全部被拒；`local_gate.sh --jvm` 第 9 步对全仓扫描零误报。 |
| AC-003 | 伪装三屏的「应用 / 恢复 / 开关」反馈只在读回一致后出现「已生效（读回一致）」；Reverted / Blocked 分别人话 + 回滚动作可见。 |
| AC-004 | `NavHubScreen` 的 `FRAMEWORK` 死分支与 `ToolStatus.FRAMEWORK` 词汇位一并删除（FEAT-041 清零后的收尾），`ToolCatalogTest` 同步更新。 |

> 验收方法：纯 JVM 单测（`./gradlew test`）/ local_gate（与 CI 同源）/ 真机回归（三 ROM 各一台，A.5 录屏判据属后续里程碑）。

## 7. 依赖与风险

**依赖**

- `core:shell` 既有 `*Commands`（BatteryCommands / DeviceIdentityCommands / SignalCommands）与 `ShellGateway`；
- 既有 `DiagnosticsLog`（仅新增 Kind.EFFECT_VERIFY 枚举项，经 ActionSink 桥接）。

**风险**

- OEM 读回语义漂移（`svc data` 后 settings key 仍为旧值）→ fail-closed 回滚并提示，不猜；
- 300ms / 1200ms 双读回对慢 ROM 可能不够 → 真机矩阵实测后调 `verifyDelaysMs`（构造可注入）；
- 静态门禁为词法级（非 AST），跨行空体等极限形态不在逐行范围 —— 与 pr_guard R1 同边界，自测夹具覆盖主流形态。

## 8. 变更记录

| 版本 | 日期 | 说明 |
|---|---|---|
| 0.1 | 2026-12-05 | P0 落地：断言层 + 伪装四件套接线 + 静态门禁 + FRAMEWORK 死分支清理（《Abyss-Tools 功能实现调研与重写方案》附录 A / 第十七章 P0）。 |
