# N-LANG-005 · C++ 本地 PTY 内核（libabyss_pty.so）

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力）  
> 状态：**规划中 · 待实现（M3）** ｜ 优先级：**P1** ｜ 里程碑：**M3** ｜ 承载形态：**新增能力（native 边界层）** ｜ 基线：**v0.11.9 / versionCode 83** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-LANG-005` |
| 所属域 | 新增能力 |
| 承载形态 | 新增能力（native 边界层） |
| 当前状态 | 规划中 · 待实现 |
| 优先级 / 里程碑 | P1 / M3 |
| 组织与基线 | 上游 `N-LANG-001`；`N-TERM-001`（已实现 · 38 例单测）/ `N-TERM-002`（规划中） |
| 标签 | C++ · PTY · JNI · 16KB · arm64-v8a · W^X |

## 1. 目标与范围

`posix_openpt / grantpt / unlockpt / ptsname / fork / execve / ioctl(TIOCSWINSZ) / waitpid` 在 Kotlin 无等价物；`N-TERM-002` FR-001/002/005 要求 PTY 主从设备、窗口大小同步、退出码与信号如实回传。本 spec 只补「进程与 PTY」这一层，**`VtKernel.kt` 保持纯 Kotlin 不动**（`N-TERM-001` 已实现 38 例单测）。

范围：`native/pty/**`（主仓唯一 `.so`）。不含 linux 插件引擎（`N-LANG-006`）、不含条件触发项（`N-LANG-007`）。

## 2. 现状锚点

- `N-TERM-001`（已实现 · v0.10.24 起）：VT/ANSI 解析与渲染内核，纯 Kotlin，38 例单测；`N-TERM-002` 是其 PTY 前置。
- `app/build.gradle.kts`：当前声明「主壳无任何 native 库，自动满足 16KB」，`jniLibs.useLegacyPackaging = false`；`isMinifyEnabled = false`。
- `AGENTS.md`：工具链整组钉死，NDK / CMake / Ninja 必须与 AGP 8.13.2 的已验证组合一并写入矩阵。
- `ADR-003` / `SEC-007`：targetSdk 钉 28，`untrusted_app_29+` 的 W^X 会击杀 `execve`。

## 3. 改动落点

| 落点 | 内容 |
| --- | --- |
| `native/pty/` | `CMakeLists.txt`、`pty_session.cpp`、`pty_jni.cpp` → `libabyss_pty.so`；`-D_FILE_OFFSET_BITS=64`，只编 `arm64-v8a` |
| `app/build.gradle.kts` | `externalNativeBuild { cmake { path "native/pty/CMakeLists.txt" } }`、`abiFilters 'arm64-v8a'`；改写「无任何 native 库」注释；`proguard-rules.pro` 预置 `-keepclasseswithmembernames class * { native <methods>; }` |
| `feature/terminal` | `PtySession.kt`（JNI 门面 + 降级）；`TerminalScreen.kt` 在 PTY READY 后才移除「非交互式」提示（`N-TERM-001` FR-004） |
| `AGENTS.md` / `docs/ANDROID_COMPAT.md` | 新增 NDK / CMake / Ninja 版本身份，适配矩阵同步 16KB 与 arm64 |
| 门禁 | CI `build` 增 `zipalign -P 16` + `readelf` 段对齐检查；`local_gate.sh full` 增 native 产物校验 |

## 4. 功能需求

| 编号 | 需求描述（原子、可验证） |
| --- | --- |
| FR-001 | 支持主从 PTY、进程组、`TIOCSWINSZ`、Ctrl-C / Ctrl-D / Tab 透传；退出码与信号如实回传，不吞异常。 |
| FR-002 | `UnsatisfiedLinkError` / 加载失败 → 人话错误 + 回退现有非交互式终端，**不崩溃、不伪装成功**。 |
| FR-003 | `VtKernel.kt` 与 `core:*` 纯 JVM 模块零改动；C++ 只进 `native/pty/**`（`ARC-008`）。 |
| FR-004 | APK 过 `zipalign -P 16`；`useLegacyPackaging=false` 保持；不因 native 提升 targetSdk（`ADR-003`）。 |
| FR-005 | 原生执行仅限 App 私有目录；`execve` 目标与参数经宿主白名单，不接收未校验字符串。 |
| FR-006 | 会话输出守 1MB / 30s / `StreamGuards` 同款语义；JNI 层不缓存跨会话句柄（防 fd 泄漏）。 |

## 5. 验收标准

| 编号 | 验收条件 |
| --- | --- |
| AC-001 | Android 15 / 16 真机各跑交互式 `sh` 与一次窗口 resize，退出码与信号正确回传。 |
| AC-002 | JNI 单测替身 + native 集成用例；`UnsatisfiedLinkError` 降级路径有用例。 |
| AC-003 | `zipalign -P 16` 校验通过；`readelf -lW` 显示 PT_LOAD 段 16KB 对齐。 |
| AC-004 | `bash tools/local_gate.sh full` 与 CI 同源绿；`python3 tools/lang_budget.py` 报 C++ ≤ 6% 且只落在 `native/**`。 |
| AC-005 | fd / 进程泄漏检查：连续开关 100 次会话后 `/proc/self/fd` 无增长。 |

## 6. 失败语义与边界

- `.so` 加载失败 / ABI 不匹配 → 人话提示 + 降级非交互终端，禁用交互式入口，不静默。
- `execve` 目标非白名单 → 拒绝执行并记审计，不「先跑起来再说」。
- 16KB 对齐不达标 → 发布链阻断（`N-CMP-003`），不允许「先发后补」。

## 7. 依赖与风险

**依赖**：NDK / CMake（与 AGP 8.13.2 已验证组合）、`N-TERM-001/002`、`N-CMP-003`、`ADR-003`、`SEC-007`。

**风险**：

- 引入 `.so` 后「无 native 库」声明失效 → 同步改注释 / 文档 / 门禁（本 spec FR-004）；
- targetSdk 28 W^X → execve 只在 App 私有目录（FR-005）；
- NDK 版本单独升降 → 整组工具链红线，变更走 ADR + 全量 CI；
- `.so` 体积 → 只编 arm64-v8a，符号剥离，纳入 APK 体积基线（`SRS-104`）。

## 8. 不做清单

不改 `VtKernel.kt`；不把 PTY 塞进 `core:*`；不为 native 提升 targetSdk；不引入 x86 / armeabi-v7a 变体；不做「引擎级插件才该带的 native」（那是 `N-LANG-006`）。

## 9. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-05 | 从 `N-LANG-001 §4.4` 拆分；补 FR-006（输出护栏 / fd 生命周期）与 AC-005（泄漏检查）。 |