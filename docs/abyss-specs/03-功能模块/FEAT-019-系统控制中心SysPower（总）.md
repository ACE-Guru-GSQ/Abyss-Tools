# FEAT-019 · 系统控制中心 SysPower（总）

> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**基线已实现 + v0.11.0 修订 + 2026-12-05 页面重做（状态带 + 可横滑域签）** ｜ 优先级：**P0** ｜ 里程碑：**M0** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-019` |
| 所属域 | 功能 |
| 承载形态 | 主壳内置 |
| 当前状态 | 基线已实现 + v0.11.0 修订 + 2026-12-05 页面重做（状态带 + 可横滑域签） |
| 优先级 / 里程碑 | P0 / M0 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | SysPower · 五页签 · 性能域 |

## 1. 目标与范围

五域控制台：显示 / 电源 / 性能 / 授权总管 / 隐私与管控（v0.11.0 新增性能页签）；2026-12-05 重做页壳——域签由五段等宽 SegmentedButton 改为可横滑 FilterChip 行（窄屏不再挤成两行），页头下新增一行状态带（授权 / 可撤销条数 / 忙闲）承接原先常驻的整卡门禁；会话日志全页签常驻，逐动作可撤销。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/feature/syspower/src/main/kotlin/com/abyss/tools/feature/syspower/SysControlScreen.kt`
- `Abyss-Tools/feature/syspower/src/main/kotlin/com/abyss/tools/feature/syspower/SysControlCommands.kt`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 页签切换不丢失各页会话日志。 |
| FR-002 | 危险区（分辨率 / DPI 自定义 / 强制 Doze）需二次确认与一键 reset。 |
| FR-003 | SysControlCommands 纯 JVM 可单测，参数白名单 + 转义。 |
| FR-004 | 半程失败如实报错，不伪装成全部成功（尤其批量操作）。 |
| FR-005 | 性能页签（v0.11.0）：刷新率 peak/min_refresh_rate 链式写入 + 自适应（delete 回默认）；后台缓存进程上限走 device_config 单键白名单，取值域封顶（16-128，防 Android 14 极端值缺陷）；三档性能预设批量执行逐项入日志可撤销。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

沿用宿主既有契约（`PluginContract.HOST_API_VERSION = 1`、`SemVer`、`UiState` 三态），本单元不新增跨模块接口。

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | SysControlCommandsTest / SysPrivacyCommandsTest 通过。 |
| AC-002 | 纯 JVM 单测覆盖性能域：device_config 命令形态与极端值拒绝 / 刷新率链式命令与合法域门禁 / 预设展开与撤销语义（性能档带逆、均衡档诚实弃权）。 |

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
| 0.2 | 2026-11-29 | v0.11.0 修订（FR-005）：四页签扩为五页签，新增性能域（刷新率 / 后台缓存进程上限 / 性能预设三档 + 动画进阶档位）；device_config 单键白名单 + 取值域封顶 128；预设经 executeAll 逐项入日志可撤销。回归用例：`SysControlCommandsTest` 性能域段。 |
| 0.3 | 2026-12-05 | 页面重做：域签改可横滑 FilterChip（五段等宽窄屏拥挤）与页头状态带（授权 / 可撤销条数 / 忙闲）；整卡门禁不再常驻首屏，授权动作仍由仪表盘 · 权限中心统一承担；命令层与白名单零改动。 |
