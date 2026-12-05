# FEAT-028 · 电量伪装

> 深渊工具 Abyss Tools · 软件规格说明书（功能）  
> 状态：**基线已实现 + v0.11.0 修订（充电源控制 + 守护深化）** ｜ 优先级：**P2** ｜ 里程碑：**M0** ｜ 承载形态：**主壳内置** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `FEAT-028` |
| 所属域 | 功能 |
| 承载形态 | 主壳内置 |
| 当前状态 | 基线已实现 + v0.11.0 修订（充电源控制 + 守护深化） |
| 优先级 / 里程碑 | P2 / M0 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | dumpsys battery · 守护 · 充电源 · STICKY 恢复 |

## 1. 目标与范围

dumpsys battery set/unplug/reset 官方电池测试通道，全系统生效；v0.5 持续守护防 ROM 回写。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/feature/disguise/src/main/kotlin/com/abyss/tools/feature/disguise/BatterySpoofScreen.kt`
- `Abyss-Tools/feature/disguise/src/main/kotlin/com/abyss/tools/feature/disguise/BatteryGuardService.kt`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | 等级 / 充电状态 / 拔电可分别设置，取值范围校验。 |
| FR-002 | 守护服务前台保活，防 ROM 回写导致显示跳回真值。 |
| FR-003 | reset 一键恢复真实电池状态并停止守护。 |
| FR-004 | 充电源控制：`dumpsys battery set ac/usb` 显式双向写入（点亮配合「充电中」状态组成完整充电态，与拔电互斥 —— 拔电优先）。 |
| FR-005 | 守护 START_STICKY：进程死亡重启后从 DisguiseSettings 重读伪装配置再上岗（不恢复即拿默认值静默错伪装）。 |
| FR-006 | 守护连续读数核验：每轮重申后读回比对等级，连续 3 次偏离才判失效并如实停止；读不到不计数（核验缺失 ≠ 伪装失效），单次 ROM 回写不误报。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

沿用宿主既有契约（`PluginContract.HOST_API_VERSION = 1`、`SemVer`、`UiState` 三态），本单元不新增跨模块接口。

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | 设置 87% 后状态栏与 dumpsys battery 读数一致。 |
| AC-002 | 纯 JVM 单测：充电源命令形态（点亮 / 幂等归零双向）+ AC/USB powered 行解析与统一 powered 兜底（仅推 true，不猜 false）。 |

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
| 0.2 | 2026-11-29 | v0.11.0 修订（FR-004~FR-006）：充电源控制（`set ac/usb` 显式双向 + AC/USB powered 行解析）、守护 START_STICKY + null intent 重读配置、连续 3 次读数核验（偏离如实停止 / 读不到不计数）。自检加固：前台通知随 onStartCommand 对齐实际守护参数（STICKY 重启 / 再应用不再陈旧）。回归用例：`ShizukuCommandsTest` 充电源段。 |

