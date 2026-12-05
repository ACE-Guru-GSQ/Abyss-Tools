> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**已实现（v0.10.24）** ｜ 优先级：**P1** ｜ 里程碑：**M1** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.10.24 / versionCode 70** ｜ 编制日期：**2026-12-04**

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-043` |
| 当前状态 | 已实现（v0.10.24） |
| 优先级 / 里程碑 | P1 / M1 |
| 标签 | 安全防护 · 锁机自救 · 应急处置 · 自保护 |
| 关联规格 | `FEAT-039`（功能级门禁与多模式矩阵）、`ARC-011`（权限能力与档位模型）、`FEAT-021`（隐私与管控四面板）、`HUB-012`（病毒拦截插件仓） |

---

## 1. 目标与范围

第三方「杀毒 / 工具箱」类应用（游龙等）在移动端的典型诉求是「装机后自动巡检 + 出问题时能自救」。既有的 `virus-guard` 是**引擎级插件**（`abyss-plugin-virus-guard`，特征比对 / 隔离卸载），依赖插件仓与联网更新；当用户已被恶意应用包裹（全屏遮罩、屏幕无法划动）时，插件链路本身也不可用。

本规格给出**主壳内置**的对位能力 —— `feature:guard`（深渊护盾）：本地前置巡检 + 音量键快捷触发 + 覆盖在病毒界面之上的应急拦截窗 + 两步处置，并把「残余进程清理」与「强制卸载」做成用户逐次确认的动作。

**范围内**：`feature:guard` 模块（配置 / 触发服务 / 覆盖层服务 / 开机接收器 / 指令编排 / 风险画像 / 面板 UI）+ `app` 侧清单与壳层接线 + `ToolCatalog` 第 27 条矩阵登记。
**范围外**：不做云端病毒库与联网特征比对（插件侧职责，见 `HUB-012`）、不申请与防护无关的高危权限、不承诺「系统级不可杀死」（见 §2）。

## 2. 威胁模型与自保护边界（如实声明）

护盾要对抗的对手是「能在后台强杀 / 卸载普通应用」的恶意应用，因此必须先把自保护的**能做到**与**做不到**写清，避免夸大宣传。

| 层次 | 手段 | 对抗效果 |
| --- | --- | --- |
| 前台常驻 | 触发服务 `startForeground`（常驻通知），`START_STICKY` 被回收后重建 | 掉出最近任务、被普通任务清理器扫掉可自动恢复 |
| 任务移除回拉 | `onTaskRemoved` 重新 `startForegroundService` | 上滑划掉最近任务后回到常驻 |
| 重启自愈 | `GuardBootReceiver` 监听 `BOOT_COMPLETED`，仅在**自动防护开关开启**时拉起 | 重启后恢复守护，不静默常驻 |
| 平台红线 | 系统级 `am force-stop <本应用>` 之后，Android 禁止该应用再次自启（免 Root 无解） | **不宣称**可对抗系统级强制停止；如实告知用户 |

## 3. 功能需求

| 编号 | 需求 |
| --- | --- |
| FR-001 | **自动检查与拦截总开关**（`GuardSettings.autoGuard`，缺省**关闭**）：开启后前台守护服务常驻并监听触发；关闭即停服，不后台常驻。 |
| FR-002 | **连击音量键触发**：在时间窗内连按音量键（上/下任一方向）达到阈值即唤出拦截窗；阈值默认 5 次、可调 2~10；窗口默认 3000ms、可调 1000~6000ms。 |
| FR-003 | **组合键触发**：电源键 + 音量键长按作为并列触发通道 —— Android 侧电源键事件优先被系统消费，本版**未开放**该通道（列入 M2，且不引入无障碍代点以免提权），界面如实标注。 |
| FR-004 | **双通道监听 + 去重**：`ContentObserver`（`Settings.System` 的 `volume_*` 键）+ `VOLUME_CHANGED_ACTION` 广播双通道命中，120ms 去重窗口合并同一物理按键。 |
| FR-005 | **应急拦截窗**：以 `TYPE_APPLICATION_OVERLAY` 前台服务弹面板，可在病毒前台界面**之上**渲染；缺省**不静默处置**，一律等用户点按。 |
| FR-006 | **第一步处置（强停 + 删进程）**：列出候选恶意应用，用户点「确定」执行强制停止；点「取消」不做任何处置。 |
| FR-007 | **第二步处置（强制卸载 + 清理残余）**：在第一步基础上继续卸载并清残余，序列固定为 `am force-stop` → `pm disable-user` → `pm uninstall` → `pm uninstall --user 0` → `pm clear`。 |
| FR-008 | **候选列表口径**：拦截窗与面板只列**最近安装的第三方应用**（按安装时间倒序，`FLAG_SYSTEM` 过滤），原因是被装入的病毒通常刚出现在列表里。 |
| FR-009 | **本地巡检与风险画像**：读取已装应用声明权限全集，按高危信号（无障碍 / 悬浮窗 / 设备管理器 / 静默安装 / 开机自启 / 权限过多）加权打分并给出等级；**纯函数**、可零 Android 依赖单测。 |
| FR-010 | **白名单与一键处置**：面板支持把应用加入 / 移出白名单；白名单应用不参与巡检风险榜，一键处置仍由用户显式触发。 |

## 4. 契约与接口

```kotlin
// feature:guard
class GuardSettings(context: Context) {            // prefs 域 "abyss_guard"
    var autoGuard: Boolean                          // FR-001 总开关（缺省 false）
    var triggerEnabled: Boolean                     // 快捷触发开关（缺省 true）
    var triggerClicks: Int                          // FR-002 连击阈值（2~10）
    var triggerWindowMs: Long                       // FR-002 时间窗（1000~6000）
    var overlayEnabled: Boolean                     // 是否弹拦截窗
    var lastScanAt: Long                            // 上次巡检时间
    fun addToWhitelist(pkg: String); fun removeFromWhitelist(pkg: String)
}

object GuardCommands {                              // 纯 Kotlin 指令编排（可单测）
    fun forceStop(pkg: String): String
    fun purgeSequence(pkg: String): String          // FR-007 五段序列
    fun uninstallForUser(pkg: String, userId: Int): String
    fun listThirdParty(): String                    // FR-008 候选来源
    fun parsePackageList(raw: String): List<String> // 输出解析 + 包名白名单过滤
}

object GuardRisk {                                  // FR-009 纯函数打分
    fun assess(packageName: String, requestedPermissions: Set<String>,
               hasAccessibilityService: Boolean = false): Assessment
}

// app 侧声明（app/src/main/AndroidManifest.xml）
// GuardTriggerService（前台守护）/ GuardOverlayService（TYPE_APPLICATION_OVERLAY 面板）/ GuardBootReceiver
// 权限：SYSTEM_ALERT_WINDOW · FOREGROUND_SERVICE · RECEIVE_BOOT_COMPLETED（QUERY_ALL_PACKAGES 既有）

// core:common（FEAT-039 矩阵第 27 条）
ToolDef(id = "abyss-guard", title = "深渊护盾", category = SYSTEM, status = BUILT_IN,
        iconKey = "shield",
        access = ToolAccess(required = emptySet(),      // 零权限查看：开关 / 巡检 / 引导
                            modes = listOf(自动防护 = ∅, 锁屏自救 = OVERLAY, 一键处置 = SHIZUKU_SHELL),
                            guide = ToolGuide.SHIZUKU))
```

## 5. 失败语义与边界

- **包名白名单（fail-closed）**：`GuardCommands` 只接受形如 `a.b.c` 的包名，含 shell 元字符者就地抛异常，绝不拼接进命令；
- **指令失败**：Shizuku 通道返回非 0 退出码 / 抛异常，一律记为「未成功」，界面如实展示 stderr 摘要，不谎报已处置；
- **读包失败**：`PackageManager` 读取声明权限失败时退化为 `SAFE`，**绝不误报**为高危；
- **权限缺失**：未授予 `SYSTEM_ALERT_WINDOW` → 不弹窗，改由面板明确提示去开启；未启动 Shizuku → 面板常驻横幅引导，巡检与开关仍可用；
- **处置对象**：仅「最近安装的第三方应用」，且每次处置由用户点按确认，不静默卸载任何应用。

## 6. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | 开启总开关后，滑动最近任务 / 长按清理后台，守护服务回到常驻（通知栏可见）。 |
| AC-002 | 关闭总开关后，服务停止、无通知、无后台常驻，且重启不再自启。 |
| AC-003 | 连按音量键达阈值（默认 5 次）后拦截窗唤出；不足阈值或超出时间窗不触发。 |
| AC-004 | 拦截窗「取消」不产生任何处置；「确定」执行强停；再点第二步执行卸载 + 清残余，界面如实回报结果。 |
| AC-005 | `GuardCommandsTest` / `GuardRiskTest` 全绿；`ToolCatalogTest` 第 27 条矩阵与零权限集合断言同步。 |
| AC-006 | CI 全绿：`assembleDebug` + `assembleRelease` + 单测 + `tools/local_gate.sh --jvm`（含 UI-001 文案预算）。 |

## 7. 依赖与风险

**依赖**：`core:common`（`ToolCatalog` / `Capability`）、`core:shell`（Shizuku 指令通道）、`core:designsystem`（`SectionHeader` / `StatusChip` / `InfoRow`）、Shizuku（处置动作，用户自备）。

**风险**

- 自保护受平台红线限制：系统级 `am force-stop` 后无法自启，宣传口径必须与 §2 一致，不得写成「无法被杀死」；
- 组合键（电源 + 音量）通道依赖系统事件分配策略，M2 前界面不得暗示已可用；
- 处置序列最后一步 `pm uninstall` 对系统应用 / 受管应用可能失败，以用户可见的错误摘要为准，不静默重试。

## 8. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-04 | 创建（v0.10.24）：`feature:guard` 内置模块立项并落地 —— 自动检查拦截开关 + 音量键快捷触发 + `TYPE_APPLICATION_OVERLAY` 应急拦截窗 + 两步处置（强停删进程 / 强制卸载清理残余）+ 开机重启自愈；`ToolCatalog` 矩阵 26 → 27 条（第四次计数对账），单测与文档同步。 |
| 0.2 | 2026-12-04 | 自保护极限化（FR-011~FR-014）：新增自保护档位（标准 / 极限）+ 周期自愈任务（JobScheduler `setPersisted`）+ 闹钟兜底（`setInexactRepeating`）+ 多广播自愈（`BOOT_COMPLETED` / `LOCKED_BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`）+ 跨进程守卫（`:shield` 进程）+ 销毁延迟回拉；新增 `GuardSelfProtectTest`；平台红线（`am force-stop` 后禁止自启）如实声明。 |
