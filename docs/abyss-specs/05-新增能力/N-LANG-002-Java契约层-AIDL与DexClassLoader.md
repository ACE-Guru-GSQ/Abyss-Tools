# N-LANG-002 · Java 契约层（AIDL 双向桥 · DexClassLoader · Shizuku 薄桥）

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**部分落地（v0.11.19 · Java 契约 + ABI 快照；`:core:bridge` / AIDL 待 M2）** ｜ 优先级：**P1** ｜ 里程碑：**M2** ｜ 承载形态：**新增能力** ｜ 基线：**v0.11.9 / versionCode 83** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-LANG-002` |
| 所属域 | 新增能力 |
| 承载形态 | 新增能力（边界层） |
| 当前状态 | 部分落地（v0.11.19 · Java 契约 + ABI 快照） |
| 优先级 / 里程碑 | P1 / M2 |
| 组织与基线 | 上游 `N-LANG-001`；`abyss-plugin-linux` 13 份 AIDL；`HOST_API_VERSION = 2` |
| 标签 | Java · AIDL · DexClassLoader · Shizuku · ABI 快照 |

## 1. 目标与范围

给插件生态一条**跨类加载器稳定**的契约层：AIDL 编译器产出的是 Java 接口；`DexClassLoader` 加载的插件 DEX 若依赖 Kotlin metadata / 默认参数 / 协程，就等于把编译期细节绑进 ABI。本 spec 只新增纯 Java 边界层，Kotlin 常量对象仍是单一事实源。

范围：`plugin-sdk/plugin-api/src/main/java/**`、新建 `:core:bridge`、宿主侧 `IAbyssPlugin` / `IAbyssPluginHost` AIDL。不含 UI / ViewModel / 引擎翻译。

## 2. 现状锚点

- `abyss-plugin-linux/runtime-api/src/main/aidl/`：13 份 AIDL（`ILinuxRuntime` / `ILinuxSession` / `SessionSpecData` 等），`HOST_API v2` + `minHost` 已存在，`LIN-005` 规定其为全生态唯一 Shizuku 持有方。
- `plugin-sdk/plugin-api`（本仓）：Kotlin 契约（`PluginContract` / `PluginManifest`），`SDK-001` 已声明「ABI 桥未落地」。
- `N-PLG-001`（DexClassLoader 进程内加载）/ `N-PLG-002`（AIDL 双向桥）为 M3 规划，本 spec 是其 ABI 前置。

## 3. 改动落点

| 落点 | 内容 |
| --- | --- |
| `plugin-sdk/plugin-api/src/main/java/com/abyss/tools/plugin/api/spi/` | `AbyssPlugin.java`（`onInstalled / onEnabled / onDisabled` 生命周期）、`AbyssPluginHost.java`（受限宿主能力：配置读写、`ShellGateway` 代理）、`HostApiConstants.java`（与 `PluginContract.HOST_API_VERSION` 单一事实源对齐，禁止硬拷贝数值） |
| `core/bridge/`（新建 Android library） | Shizuku AAR 的 `ShizukuBinderWrapper` / `SystemServiceHelper` 薄封装、`AppOps` / `DevicePolicyManager` hidden API wrapper；**只放 Android 侧实现** |
| 宿主 AIDL | `IAbyssPlugin` / `IAbyssPluginHost`，与 linux 仓既有 AIDL 同纪律：`onBind` 校验调用方 + `SessionGrant`，`HostCallerGuard` 不得绕过 |
| `settings.gradle.kts` / `ARC-002` | `:core:bridge` 必须同步登记模块地图与依赖方向；不得反向依赖 `app` / `feature` |

### 3.1 已落地切片（v0.11.19）

| 落点 | 状态 | 说明 |
| --- | --- | --- |
| `plugin-sdk/plugin-api/src/main/java/**/api/spi/`（5 个纯 Java 契约） | ✅ | `AbyssPlugin` / `AbyssPluginHost` / `ShellGateway` / `ShellResult` / `HostApiConstants` |
| ABI 快照 | ✅ | `plugin-sdk/plugin-api/abi/plugin-api.txt`（20 条签名）+ `PluginAbiSnapshotTest`，`./gradlew test` 零漂移 |
| `:core:bridge`（Shizuku 薄桥 / hidden API） | ⏳ M2 后续 | 需 Android 依赖与 `docs/SECURITY.md` 反射调用面登记 |
| 宿主 AIDL `IAbyssPlugin` / `IAbyssPluginHost` | ⏳ M2 后续 | 与 `:core:bridge` 同批；linux 仓 AIDL 纪律对齐后再开 |

> `HostApiConstants.hostApiVersion()` 直接读 Kotlin `PluginContract.HOST_API_VERSION`，
> Java 侧不复制数值（FR-004 / §6）。

## 4. 功能需求

| 编号 | 需求描述（原子、可验证） |
| --- | --- |
| FR-001 | Java 接口不含 Kotlin 特有类型（无默认参数 / 无 `suspend` / 无 `@Serializable`），`javac` 与 Kotlin 双向编译通过。 |
| FR-002 | AIDL 接口版本化：新增方法保持 v1 语义，删除 / 改语义必须新开 `*-v2` 并提升 `HOST_API`（`SDK-001` FR-001/005）。 |
| FR-003 | `DexClassLoader` 加载的 entry 类实现纯 Java 接口；加载前校验 `minHost` + DEX sha256 + 来源签名（`N-PLG-001` FR-001/006）。 |
| FR-004 | service 发现只接受同签名 + 白名单包名；跨进程调用带超时与 `DeathRecipient`（`N-PLG-002` FR-002/004）。 |
| FR-005 | 生成 ABI 快照（方法签名列表）入 `src/test/resources`，CI 比对，漂移即红。 |
| FR-006 | `core:bridge` 不含业务逻辑，不依赖 `feature:*`；`N-LANG-001 §3.1` 目录白名单校验通过。 |

## 5. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | ABI 快照单测通过：`./gradlew test` 中 `PluginAbiSnapshotTest` 比对 `abi/plugin-api.txt` 零漂移（快照 20 条）。 |
| AC-002 | 纯 Java entry DEX 在宿主内加载 / 卸载成功且宿主不重启（`N-PLG-001` 联动用例）。 |
| AC-003 | `python3 tools/lang_budget.py` 报 Java ≤ 8% 且零越界文件（Java 只出现在白名单目录）。 |
| AC-004 | AIDL 生成物与 linux 仓 `plugin.json` 的 `provides: linux-runtime-v1` 一致；`HOST_API` 数值与 `PluginContract` 单一事实源相等。 |
| AC-005 | 异签名 / 非白名单包名的 service 发现被拒，错误信息为人话（fail-closed）。 |

## 6. 失败语义与边界

- 类加载失败 / `minHost` 不满足 / 签名不符 → 拒绝加载并给人话错误，不降级成「拿旧类凑合用」。
- Binder 死亡 → `DeathRecipient` 触发清理，不留半死会话；超时按 `SHL-005` 语义回报。
- 不在 Java 侧复制 Kotlin 常量：`HostApiConstants` 必须引用同一事实源或由构建期校验相等。

## 7. 依赖与风险

**依赖**：`plugin-sdk:plugin-api`（已有）、Shizuku AAR（`core:shell` 网关已引）、`N-PLG-001/002`、`SDK-001`、`ARC-002`、`ARC-008`。

**风险**：

- Kotlin metadata 与 `DexClassLoader` 冲突 → 契约层保持纯 Java（本 spec 的核心目的）；
- `:core:bridge` 引入 hidden API 反射 → 需在 `docs/SECURITY.md` 登记调用面与降级行为；
- AIDL 变更破坏插件兼容 → ABI 快照 + `HOST_API` 递增双保险。

## 8. 不做清单

不改 UI / ViewModel / 引擎为 Java；不整体翻译 `PluginContract.kt`（Kotlin 常量对象保留为单一事实源）；不在 `core:common` / `core:update` / `core:plugin` 放 Java 桥；不为 Java 引入注解处理器 / KSP。

## 9. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-05 | 从 `N-LANG-001 §4.1` 拆分为独立 spec；FR / AC 原文保留，补 FR-006 与模块登记要求。 |
| 0.3 | 2026-12-05 | Java 契约落到 `api.spi` 子包：与 Kotlin 进程内占位接口 `AbyssPlugin` 同名不同包，避免 `Redeclaration`；两者受众不同（进程内实例化 vs DexClassLoader SPI）。 |
| 0.2 | 2026-12-05 | 落地第一切片：5 个纯 Java 契约 + ABI 快照（`PluginAbiSnapshotTest`）；`HOST_API` 由 Kotlin 单一事实源直读，不复制数值。`:core:bridge` 与 AIDL 留待 M2。 |