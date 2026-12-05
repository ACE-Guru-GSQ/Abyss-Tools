# CORE-002 · AppInfo 版本单一事实源

> 深渊工具 Abyss Tools · 软件规格说明书（核心）  
> 状态：**基线已实现** ｜ 优先级：**P0** ｜ 里程碑：**M0** ｜ 承载形态：**纯 JVM** ｜ 基线：**v0.9.5 / versionCode 28** ｜ 编制日期：**2026-11-21**

| 项 | 值 |
| --- | --- |
| 规格编号 | `CORE-002` |
| 所属域 | 核心 |
| 承载形态 | 纯 JVM |
| 当前状态 | 基线已实现 |
| 优先级 / 里程碑 | P0 / M0 |
| 组织与基线 | abyss-tool 组织 19 仓库克隆研究；v0.9.5 / versionCode 28 |
| 标签 | 单一事实源 · 版本 |

## 1. 目标与范围

版本号只住在 AppInfo.kt；build.gradle.kts 正则推导；publish_release.py 与校验脚本同源。

## 2. 现状锚点（克隆研究实测）

- `Abyss-Tools/core/common/src/main/kotlin/com/abyss/tools/core/common/AppInfo.kt`
- `Abyss-Tools/app/build.gradle.kts`
- `Abyss-Tools/tools/validate_manifests.py`

> 研究口径：2026-11-21 对 `github.com/abyss-tool` 组织下 19 个公开仓库（主仓 / 发布仓 / 插件中心 / 13 归档插件仓 / 3 引擎级插件仓）全量拉取，共 511 个文件；主仓 296 个文件、约 22 个 feature 模块。

## 3. 功能需求

| 编号 | 需求描述（原子、可验证） |
|---|---|
| FR-001 | VERSION_NAME 必须为合法 SemVer，否则 version getter 抛人话错误。 |
| FR-002 | VERSION_CODE 单调不减，且发布时严格大于通道现值。 |
| FR-003 | build.gradle.kts 不得出现版本字面量。 |
| FR-004 | validate_manifests.py 校验 AppInfo ↔ build.gradle.kts ↔ 夹具一致。 |
| FR-005 | AppInfo.MIN_SDK / TARGET_SDK 必须与 app/build.gradle.kts 的 minSdk / targetSdk 同值；README「当前版本」声明必须与 AppInfo 一致（`tools/validate_appinfo.py`，随 `local_gate.sh --jvm` 入 CI）。 |

> 纪律：每条 FR 必须至少被一条 AC 或一个自动化用例覆盖；下表 AC 为关键验收条件，完整覆盖关系由 `QA-008 需求追溯矩阵` 与 spec-lint 登记校验。需求变更需同步更新本文件与对应的测试夹具（`src/test/resources` 为通道契约镜像）。

## 4. 契约与接口

```kotlin
object AppInfo {
    const val VERSION_NAME: String = "0.9.5"
    const val VERSION_CODE: Int = 28
    val version: SemVer get() = requireNotNull(SemVer.parse(VERSION_NAME)) { ... }
}
```

## 5. 失败语义与边界

- 坏数据 / 非法版本 / 路径穿越 / 签名不符一律 fail-closed 拒绝并给人话错误，不猜测、不静默降级。
- 远端数据统一走 `UiState`（Loading / Error / Data），加载中禁止展示假数据。

## 6. 验收标准

| 编号 | 验收条件 |
|---|---|
| AC-001 | 修改 VERSION_NAME 后 CI 门禁通过且 version.json 同步。 |
| AC-002 | 单边改动 AppInfo 的 SDK 档位 / README 当前版本，`tools/local_gate.sh --jvm` 立即红并分别报出两处取值。 |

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

