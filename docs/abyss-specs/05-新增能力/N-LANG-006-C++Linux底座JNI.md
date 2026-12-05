# N-LANG-006 · C++ Linux 底座 JNI（PRoot / QEMU 胶水）

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**规划中 · 待实现（M3，插件仓）** ｜ 优先级：**P1** ｜ 里程碑：**M3** ｜ 承载形态：**插件边界层（abyss-plugin-linux）** ｜ 基线：**v0.11.9 / versionCode 83** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-LANG-006` |
| 所属域 | 新增能力 |
| 承载形态 | 插件边界层（引擎级插件） |
| 当前状态 | 规划中 · 待实现 |
| 优先级 / 里程碑 | P1 / M3 |
| 组织与基线 | 上游 `N-LANG-001`；`abyss-plugin-linux`（41 Kotlin / 13 AIDL）；`LIN-001/002/003/005`、`DC-102` |
| 标签 | C++ · PRoot · QEMU · JNI · 资产通道 · 16KB |

## 1. 目标与范围

`LIN-001` 的 PRoot 用 `ptrace` 做用户态 chroot，`LIN-002` 的 QEMU TCG 是原生二进制，rootfs / qcow2 分卷校验与解包是 C/C++ 生态；linux 仓现有 `probe/` `session/` `domain-*/` 是 Kotlin 状态机，缺的正是**引擎托管与 JNI 胶水**。

范围：`abyss-plugin-linux/native/**` + 插件 APK 打包链。**预编译上游引擎二进制走 `assets/index.json`（`abyss-asset-v1`）分发，不进主壳 APK**。

## 2. 现状锚点

- `abyss-plugin-linux`：`probe/`（可用性探测降级链）、`session/`（会话状态机）、`domain-proot/`、`domain-qemu/`、`shizuku/`（全生态唯一授权点，`LIN-005`）。
- `DC-102`：`abyss-asset-v1` 大资产元数据契约与统一错误码表；分卷 sha256 + 整像校验。
- `SRS-103/104`：300MB 阈值口径；主壳与插件 APK 的体积分界。
- `plugin.json`：`provides / capabilities / shizuku.ownAuth` 已冻结，本 spec 不改契约。

## 3. 改动落点

| 落点 | 内容 |
| --- | --- |
| `abyss-plugin-linux/native/` | `linux_runtime_jni.cpp`（会话托管、流式 sha256、分卷解包、进程拉起）+ `CMakeLists.txt`；只编 `arm64-v8a` |
| 资产链 | 引擎二进制走 `assets/index.json`（`DC-102`），分卷 sha256 + 整像校验 + 失败回滚（`LIN-003`） |
| 插件打包 | `plugin-release.yml` / `ENG-100` 增 `zipalign -P 16`；`abiFilters` 与 `arch: [arm64]` 对齐 |
| 许可 | `LICENSES.md` 登记 PRoot / QEMU / musl / Alpine，与 `UGRL v1.0` 再分发限制逐项核对（`N-ENG-004` SBOM） |

## 4. 功能需求

| 编号 | 需求描述（原子、可验证） |
| --- | --- |
| FR-001 | 引擎二进制经资产通道：分卷 sha256 + 整像校验 + 失败回滚（`LIN-003` / `DC-102`）。 |
| FR-002 | 探测降级链不变：Shizuku uid 2000 → 纯 PRoot → DEGRADED/UNAVAILABLE + 已知 ROM 清单，如实提示。 |
| FR-003 | native 侧不读写宿主私有数据；会话限额沿用 `maxOutputBytes=1048576` / `maxExecTimeoutSec=1800`。 |
| FR-004 | 插件 APK 过 16KB 校验（`N-CMP-003` FR-002）；CI 增 `zipalign -P 16` 步骤。 |
| FR-005 | 归档仓零改动（`N-ENG-009` 漂移治理）；`abyss-plugin-virtual-machine` 保持 archived。 |
| FR-006 | JNI 层只做托管与胶水，会话状态机仍在 Kotlin（`SessionEngine.kt`）；异常一律转结构化错误码，不 crash 宿主。 |

## 5. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | PRoot 冷启动满足 `LIN-001` 基线；QEMU TCG 启动链路可跑。 |
| AC-002 | 资产篡改（改一个字节）触发回滚，目标目录零残留。 |
| AC-003 | linux 仓 CI 与 `zipalign -P 16` 校验全绿；`readelf` 段对齐通过。 |
| AC-004 | 降级链在无 Shizuku 环境复现 DEGRADED，提示文案人话且不假装可用。 |
| AC-005 | `LICENSES.md` 与 SBOM 覆盖全部新增二进制；`UGRL v1.0` 冲突项为零或已裁定。 |

## 6. 失败语义与边界

- 资产校验失败 / 解包失败 → 回滚 + 结构化错误码，不半装可用。
- Shizuku 不可用 → 纯 PRoot 或 DEGRADED，明确告知能力缺口（`LIN-004`）。
- native crash → 插件进程隔离，宿主不连带崩溃；崩溃日志入诊断中心（`N-EXP-003`）。

## 7. 依赖与风险

**依赖**：`LIN-001/002/003/005`、`DC-102`、`N-CMP-003`、`N-ENG-004`、`ENG-100`。

**风险**：

- 二进制撞 300MB 阈值 → 走资产通道而非塞 APK（`SRS-103/104`）；
- 许可冲突 → `LICENSES.md` + SBOM 前置核对，未核对不引二进制；
- ptrace 在部分 ROM 被 SELinux 拦 → 降级链 + 已知 ROM 清单，不承诺「全机型可用」。

## 8. 不做清单

不改 `plugin.json` 契约；不把 Shizuku 授权拆到多插件（`LIN-005` 唯一持有方）；不动归档仓；不在主壳放 PRoot / QEMU；不默认实现 `N-LANG-007` 条件触发项。

## 9. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-05 | 从 `N-LANG-001 §4.5` 拆分；补 FR-006（JNI 只做托管）与 AC-004/AC-005。 |