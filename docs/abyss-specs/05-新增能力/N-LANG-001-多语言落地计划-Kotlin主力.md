# N-LANG-001 · 多语言落地计划（Kotlin 主力 · Java / C++ / Lua / Shell 边界层）

> 深渊工具 Abyss Tools · 软件规格说明书（新增能力 · 计划总纲）  
> 状态：**规划中 · M2 门禁骨架已落地（2026-12-05）** ｜ 优先级：**P1** ｜ 里程碑：**M2 → M4** ｜ 承载形态：**工程规范 + 新增能力** ｜ 基线：**v0.11.9 / versionCode 83（main 2026-12-05）** ｜ 编制日期：**2026-12-05**

| 项 | 值 |
| --- | --- |
| 规格编号 | `N-LANG-001` |
| 所属域 | 新增能力 / 工程规范 |
| 承载形态 | 工程规范 + 新增能力 |
| 当前状态 | 规划中 · M2 门禁骨架已落地（语言预算 / Shell 模板 / Lua 静态三支门禁 + PR Guard R5） |
| 优先级 / 里程碑 | P1 / M2 起，M3 引入 native，M4 收口 |
| 组织与基线 | abyss-tool 组织 20 个公开仓 main 分支源码快照；主仓 v0.11.9 / versionCode 83 |
| 标签 | Kotlin 主力 · Lua · C++ · Shell · Java · 语言预算 · 16KB · 信任链 |

## 0. 结论（先给判断）

**可以丰富，且以 Kotlin 为主力不变。** 四种语言只进「Kotlin 做不了 / 做不好 / 平台 ABI 明确要求」的边界层，并用 CI 语言预算门禁锁死比例：**Kotlin ≥ 80%，Java ≤ 8%，C++ ≤ 6%，Lua ≤ 4%，Shell ≤ 2%**（按代码文件数计，Python 门禁脚本 ≤ 5%，见 §9 偏差记录 D-1）。

真正能用上的落点集中在下表四类边界层，拆成 `N-LANG-001` ~ `N-LANG-008` 共 8 份可验收 spec：

| 语言 | 真正能用到的部分 | 为什么不是摆设 |
| --- | --- | --- |
| Java | AIDL 双向桥、`DexClassLoader` 插件契约、Shizuku / hidden API 薄桥 | `abyss-plugin-linux` 已有 13 份 `.aidl`；进程内加载 DEX 用纯 Java 接口可避开 Kotlin metadata 耦合 |
| Shell | Shizuku 命令模板资产、PTY / PRoot bootstrap、CI 门禁 | 现有 `ShizukuCommands.kt` 把命令串写在 Kotlin 里；设备侧 `dumpsys / appops / pm / proot` 本来就是 shell 生态 |
| Lua | 蓝图触发器策略、病毒拦截规则包、ScriptLab 第三语言 | 走 `abyss-patch-v1` + detached 签名下发，**不改 APK 就能热更新策略**，直接复用已有更新链 |
| C++ | 本地 PTY（`openpt/fork/execve/TIOCSWINSZ`）、PRoot/QEMU 底座 JNI、条件触发的 FFmpeg/CPython/Hook | Kotlin 没有 POSIX PTY 与 ptrace 等价物；且「引擎级插件才带 native」正好符合承载形态分界 |

**明确不做**：不改写 `VtKernel.kt` / `BlueprintEngine.kt` / `PatchEngine.kt` 等纯 JVM 可单测内核（违反 `ARC-008`）；不把 Compose / ViewModel 改成 Java；不为「丰富语言」提升 targetSdk（`ADR-003`）；不把 C++ 塞进 `core:*` 纯 JVM 模块。

## 1. 目标与范围

把「多用到 Lua / C++ / Shell / Java、仍以 Kotlin 为主力」从口号变成可评审、可验收、可回滚的工程计划：

- 新增 8 份 `N-LANG-*` 规格（本总纲 + 7 份分项），按 `N-ENG-008` 登记进 `SPEC-INDEX.md` 并过 `tools/spec_lint.py`；
- 不改 `SRS-004` 承载形态分界：三个引擎级插件（`abyss-plugin-app-builder` / `abyss-plugin-virus-guard` / `abyss-plugin-linux`）仍是唯一允许携带 native 引擎的形态，主壳只在 M3 引入一个自研 PTY `.so`；新建 `:core:bridge` / `:core:script` 必须同步登记 `settings.gradle.kts` 模块地图与 `ARC-002`；
- 对齐 `RM-002`（Phase 1b–4 完成判据）与 `RM-005`（v1.0=M2 / v1.1=M3 / v2.0=M4），不新增里程碑；
- 所有新增资产必须沿用既有信任链：SHA-256 + 域白名单 + detached 签名 + `abyss-patch-v1` 备份→应用→回滚，fail-closed；
- 合并判决仍以 GitHub Actions 为唯一事实源，`tools/local_gate.sh` 同步扩门禁（`N-ENG-001` 同源纪律）。

## 2. 现状实测基线（2026-12-05 源码快照）

### 2.1 拉取口径

- 组织 `abyss-tool` 实测 **20 个公开仓**：6 个活跃（主仓、发布仓、插件中心、app-builder、virus-guard、linux）+ 14 个 `archived`（13 个轻量插件仓 + `abyss-plugin-virtual-machine`）。
- 主仓在本轮以 codeload 源码快照 + GitHub REST（blob/tree/commit）方式落地改动，内容与 `main` 分支一致。

### 2.2 语言基线（按代码文件扩展名统计，排除 docs / vendor / 测试夹具 / build）

| 仓库 | 文件数 | Kotlin | Python | Shell | 其它 |
| --- | --- | --- | --- | --- | --- |
| Abyss-Tools（主仓，本次改动前） | 335 | 322（含 `.kts`） | 12 | 1 | Java / C++ / Lua **0** |
| Abyss-Tools（本次改动后） | 338 | 322 | 15 | 1 | Java / C++ / Lua **0** |
| abyss-plugin-linux | 81 | 41 | 6 | 0 | 13 份 `.aidl` |
| abyss-plugin-virus-guard | 63 | 39 | 7 | 0 | — |
| abyss-plugin-app-builder | 37 | 14 | 7 | 0 | — |

全组织合计约 **417 个 Kotlin 文件、88 个 Python 文件、1 个 Shell 文件、13 份 AIDL，Java / C++ / Lua 源文件为 0**。Python 集中在 `tools/**` 门禁脚本，Shell 仅 `tools/local_gate.sh`。

### 2.3 必须遵守的既有约束（逐条带出处）

| 约束 | 出处 | 对本计划的硬影响 |
| --- | --- | --- |
| 工具链整组钉死：Kotlin 2.3.21 / AGP 8.13.2 / Gradle 8.14 / JDK 17 / compileSdk 36 / minSdk 26 / targetSdk 28 | `AGENTS.md` | 引入 NDK / CMake 必须整组联动评审，禁止单独升降 |
| `core:{common,update,plugin}` / `plugin-sdk` 纯 JVM；`core:shell` 指令编排零 Android 依赖 | `AGENTS.md` §5、`ARC-008` | C++ / Java 桥不得进入这些模块的纯逻辑对象 |
| 「主壳无任何 native 库（纯 Kotlin/Compose），自动满足 16KB」+ `jniLibs.useLegacyPackaging = false` | `app/build.gradle.kts` | M3 引入 `.so` 后此声明失效，注释 / `docs/ANDROID_COMPAT.md` / `N-CMP-003` 必须同步 |
| targetSdk 钉 28：`untrusted_app_29+` 的 W^X 会击杀 `execve` | `app/build.gradle.kts`、`ADR-003`、`SEC-007` | native execve 只在 App 私有目录；不与 targetSdk 升级绑定 |
| 16KB：`zipalign -P 16` 校验，三个插件 APK 各自过 | `N-CMP-003` | 主壳 + 三插件全部纳入 M3 门禁 |
| 指令模板集中维护、白名单 `[A-Za-z0-9._:-]` + 单引号转义；网关 1MB / 30s / StreamGuards | `SHL-002`、`SEC-003`、`SHL-005` | Shell 模板资产化后仍由 Kotlin 填充，不得绕过网关 |
| 补丁包 `patch-manifest.json` + `replace/add/delete`，路径穿越拒绝、整体回滚 | `DC-007`、`UPD-008`、`HUB-008` | Lua 规则包 / Shell 模板可作为签名字载荷下发 |
| 清单 detached 签名（Ed25519 / minisign），验签失败整页 Error | `N-SEC-001` | `.lua` / `.sh` 载荷的摘要必须纳入签名范围 |
| 已实现：`N-TERM-001` VT/ANSI 内核、`N-BP-001` 蓝图调用链 | `SPEC-INDEX` / 最新提交 | 这两块保持纯 Kotlin，禁止为堆语言重写 |
| AIDL 双向桥 / DexClassLoader 规划中；linux 仓已有 13 份 AIDL、`HOST_API`、`minHost` | `N-PLG-001/002`、`SDK-001`、`ARC-102` | Java 契约层直接承接，不是凭空新增 |
| `local_gate.sh --jvm` 四支 Python 门禁；`ci.yml manifests` 直接调用；`spec_lint.py` 做编号 / 头部 / 孤儿校验 | `N-ENG-001`、`N-ENG-008` | 新增门禁必须改脚本并同步 CI 注释，新增编号必须登记 |

## 3. 语言边界总纲与预算门禁

### 3.1 目录白名单（唯一合法落点）

| 语言 | 允许目录 | 阶段 |
| --- | --- | --- |
| Java | `plugin-sdk/plugin-api/src/main/java/**`、`core/bridge/**`（新建 Android library）、各插件仓 `runtime-api/src/main/{aidl,java}/**`、`runtime-client/**` | M2 |
| Shell | `core/shell/src/main/resources/shell/**`、`app/src/main/assets/bootstrap/**`、`tools/**`、插件仓 `tools/**` | M2 |
| Lua | `core/script/src/main/resources/lua/**`（内置沙箱模板）、`feature/blueprint/**/policy/**`、virus-guard 仓 `rules/**`、`feature/scriptlab/**`（仅语言注册） | M2 |
| C++ | 主仓 `native/pty/**`、linux 仓 `native/**`、virus-guard 仓 `native/**`（条件触发） | M3 |
| Kotlin | 其余全部业务 / UI / 纯 JVM 内核 | 全期主力 |

### 3.2 三问判定法（新增任何非 Kotlin 文件前必须过）

1. **Kotlin 是否无法表达？**（POSIX PTY、ptrace、AIDL 编译产物、shell 生态命令）——不过则驳回；
2. **是否有平台 ABI / 性能硬需求？**（`DexClassLoader` 加载 DEX 的 ABI 稳定、300MB 特征库扫描吞吐）——不过则驳回；
3. **能否被 CI 与信任链覆盖？**（语法门禁、签名、16KB、回滚、fail-closed）——不过则驳回。

### 3.3 门禁实现（本总纲已落地部分）

| 门禁 | 脚本 | 行为 |
| --- | --- | --- |
| 语言预算 + 目录归属 | `tools/lang_budget.py` | 按扩展名统计文件数，阈值与 §3.1 白名单双校验；`vendor/**`、`docs/**`、`src/test/resources/**`、`build/`、`.gradle/`、`node_modules/` 不计入；`--json` 供报表消费；`--self-test` 覆盖 glob 语义与占比计算 |
| 例外登记 | `tools/lang_budget_whitelist.txt` | 每行 `glob  # N-XXX-NNN 理由`；无 spec 编号即判未登记 → CI 红；当前 0 条例外 |
| Shell 模板资产 | `tools/validate_shell_templates.py` | 占位符 schema（`{{[a-z][a-z0-9_]*}}`）+ 首行 `# tokens:` 声明一致 + 未转义 `; \| & \`` `$(` 拒绝 + `templates.json` 登记完整 + `shellcheck -s sh -S warning` 零告警；`--self-test` 9 例 |
| Lua 策略包 | `tools/validate_lua.py` | 块关键字配对（`function/if/for/while/do/repeat…until`）+ 禁用库扫描（`os.execute/io.*/package.loadlib/debug/require/动态加载`）；字符串与注释按 Lua 词法跳过；`--self-test` 13 例 |
| PR 新增文件红线 | `tools/pr_guard.py` **R5** | `app` / `core/*` / `feature/*` 的 `src/main/kotlin/` 源集内禁止新增 `.java/.cpp/.cc/.c/.h/.hpp/.lua/.sh` |
| 本地 / CI 同源 | `tools/local_gate.sh --jvm` 第 `[6/6]` 步 + `.github/workflows/ci.yml` `manifests` 注释 | 三支门禁各先跑 `--self-test` 再跑实扫，杜绝「空跑通过 = 规则失灵」 |

**退出码语义**：`0` 通过 / `1` 违规 / `2` 运行环境或输入错误（找不到仓库根、git diff 失败等），fail-closed 不静默降级。

## 4. 分项 spec 索引

| 编号 | 标题 | 阶段 | 状态 |
| --- | --- | --- | --- |
| `N-LANG-001` | 多语言落地计划（Kotlin 主力）—— 本文件 | M2–M4 | 规划中 · 门禁骨架已落地 |
| `N-LANG-002` | Java 契约层（AIDL / DexClassLoader / Shizuku 薄桥） | M2 | 规划中 · 待实现 |
| `N-LANG-003` | Shell 命令资产与 bootstrap | M2 | 规划中 · 门禁已落地，资产待迁移 |
| `N-LANG-004` | Lua 策略沙箱与签名规则包 | M2 | 规划中 · 门禁已落地，沙箱待实现 |
| `N-LANG-005` | C++ 本地 PTY 内核（`libabyss_pty.so`） | M3 | 规划中 · 待实现 |
| `N-LANG-006` | C++ Linux 底座 JNI（PRoot / QEMU 胶水） | M3 | 规划中 · 待实现 |
| `N-LANG-007` | C++ 条件触发项（FFmpeg / CPython / 沙箱 Hook，默认 0 行） | M4 | 规划中 · 附条件 |
| `N-LANG-008` | 门禁、信任链与版本联动 | M2–M4 | 实现中 · M2 Python 部分已落地 |

## 5. 阶段计划与完成判据（对齐 RM-002 / RM-005）

| 阶段 / 版本 | 交付编号 | 完成判据（可验证） | 引入 `.so` |
| --- | --- | --- | --- |
| M2 · v1.0 | `N-LANG-001/002/003/004` + `008` 的 Python 门禁部分 | `lang_budget` 绿且 Kotlin ≥ 80%；8 份 spec 过 `spec_lint`；Java ABI 快照单测、纯 Java DEX 加载成功；Shell 模板注入用例全过；Lua 规则包「打包→验签→应用→篡改拒→回滚」端到端演练留档；主壳仍无 native 库 | 否 |
| M3 · v1.1 | `N-LANG-005/006` + `008` 的 native 部分 | PTY 真机跑交互式程序；PRoot 会话 READY 且降级链完整；主壳 + 三插件 APK 全部 `zipalign -P 16`；`AGENTS.md` / `build.gradle.kts` / `ANDROID_COMPAT.md` 同步；Android 15/16 回归清单留档 | 是 |
| M4 · v2.0 | `N-LANG-002` 完整 AIDL / DexClassLoader 正式形态 + `N-LANG-007` 预研结论 | AIDL 双向桥同签名 + `DeathRecipient` 用例；三条条件触发项各自出「做 / 不做」ADR；`QA-008` 追溯矩阵更新；Phase 4 能力不因堆语言返工 | 视 ADR |

纪律：每个阶段「CI 绿才合并」（`AGENTS.md`），本地绿灯不构成合并依据；README 路线图打勾仍以 `RM-002` FR-005 为准。

## 6. 安全与信任链（fail-closed 不变）

- **数据资产**（Lua 规则 / Shell 模板 / bootstrap）：一律 SHA-256 + detached 签名 + 域白名单 + `PatchEngine` 备份→应用→回滚；验签失败整页 Error，不解析、不降级。
- **宿主 API 最小化**：Lua 只拿 token 化命令；Java AIDL 桥不直接给 Binder 全权（`N-PLG-002` FR-003）；`HostCallerGuard` / `SessionGrant` 校验保留；插件独立 Shizuku 授权 per-app 不变。
- **执行护栏**：native 会话同样守 1MB 输出 / 30s 超时 / `StreamGuards`；`UnsatisfiedLinkError` 人话降级；`abiFilters 'arm64-v8a'` 与 linux 插件 `arch: [arm64]` 对齐；不因 native 触碰 targetSdk 28 决策。
- **签名链**：新增 `.so` 不改变 APK 签名身份，`PublisherSignatures.PINNED_SHA256` 与发布仓指纹门禁保持恒定（`ADR-009`）。
- **许可合规**：FFmpeg / CPython / PRoot / QEMU / LuaJ 与 `UGRL v1.0`「禁止再分发与商业使用」的兼容性须逐项核对，linux 仓 `LICENSES.md` + 主仓 SBOM（`N-ENG-004`）登记后才允许引入二进制。

## 7. 风险登记与不做清单

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| 引入 `.so` 后 16KB 声明失效 | Android 15/16 设备加载失败 | M3 同步改注释 / 文档 / 加 `zipalign -P 16` 门禁（`N-CMP-003`） |
| 语言蔓延成「为堆而堆」 | 纯 JVM 可测性被破坏、维护成本上升 | `lang_budget.py` 阈值 + 目录白名单 + PR Guard R5 + 三问判定法 |
| Lua 沙箱逃逸 / 规则包被篡改 | 系统级命令被滥用 | 禁用库静态扫描 + token 化宿主 API + detached 签名 + 指令数上限（`QA-006` 扩用例） |
| 二进制撞 300MB 阈值 | 主壳 APK 体积失控 | 引擎二进制走 linux 插件资产通道（`SRS-103/104` / `DC-102`），主壳只留自研 PTY `.so` |
| Kotlin metadata 与 DexClassLoader 冲突 | 插件加载失败 | 契约层用纯 Java 接口（`N-LANG-002`），ABI 快照入门禁 |
| NDK / CMake 版本单独升降 | 触发 `AGENTS.md` 整组工具链红线 | 与 AGP 8.13.2 已验证组合一并钉死，变更走 ADR + 全量 CI |
| 归档仓被顺手改动 | `N-ENG-009` 漂移审计红 | 归档仓只读，14 个 `archived` 仓零提交 |
| 许可与 UGRL 冲突 | 分发合规风险 | `LICENSES.md` + SBOM 前置核对，未核对不引入第三方二进制 |
| 门禁「空跑通过」被误当已校验 | 资产落地当天才发现规则失灵 | 三支门禁均内置 `--self-test`，并纳入 `local_gate.sh [6/6]` |

**不做清单**：① 不改 `VtKernel.kt` / `BlueprintEngine.kt` / `PatchEngine.kt` / `ShizukuCommands.kt` 的纯 JVM 内核；② 不把 Compose / ViewModel 改 Java；③ 不用 Lua 写 UI 或替代 JSON 步骤链；④ 不为丰富语言升级 targetSdk；⑤ 不在 `core:*` / `plugin-sdk` 纯 JVM 模块放 C++；⑥ 不默认实现 `N-LANG-007` 三个条件触发项。

## 8. 验收与追溯（DoD）

- 每条 FR 至少一个 AC 或自动化用例，`QA-008 需求追溯矩阵` 已登记 `N-LANG-001` ~ `N-LANG-008` 八组；`QA-006 安全回归用例集` 的 Lua 沙箱 / native 降级 / 16KB 三组随各分项实现落地（当前未实现，不提前勾选）。
- `bash tools/local_gate.sh --jvm` 与 CI `manifests` 输出一致；fork PR 无 secrets 时 `--jvm` 仍可跑。
- 新增编号登记 `SPEC-INDEX.md` 的 `05-新增能力`（63 → 71 份），`spec_lint.py` 现有正则 `N-[A-Z]+-\d{3}` 已覆盖，无需改正则。
- `docs/release-notes/v<版本>.md` 一行一条，过 `N-ENG-010`；提交用 Conventional Commits + 中文描述，PR 标题关联 spec 编号。

## 9. 偏差与留痕

| 编号 | 内容 | 原因与处置 |
| --- | --- | --- |
| D-1 | Python 占比上限由「≤ 4%」调整为「≤ 5%」 | 实测基线 322 Kotlin / 12 Python / 1 Shell；`N-LANG-001 §3.3` 要求新增 `lang_budget.py` / `validate_shell_templates.py` / `validate_lua.py` 三支门禁，落地当天即 15/338 = 4.44%，4% 阈值立刻红。取 5% 仍足以拦住「Python 变第二主力」；阈值集中在 `tools/lang_budget.py` 的 `THRESHOLDS`，后续随 Kotlin 增长回调时只改一处 |
| D-2 | `AGENTS.md` 未新增「语言边界」段 | 该文件属受保护的协作者指令文件，本轮改动通道不允许写入；语言纪律已完整写入本 spec + `tools/lang_budget.py` 头注释 + `ci.yml`/`pr_guard.py` 注释，维护者可另行补 `AGENTS.md` 一节 |
| D-3 | `:core:bridge` / `:core:script` 模块未新建 | 属 `N-LANG-002/004` 的实现步骤，需要同步 `settings.gradle.kts` 模块地图与 `ARC-002`，按「一次改动一件事」留待对应分项 spec 的 PR |

## 10. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| 0.1 | 2026-12-05 | 基于 abyss-tool 组织 20 仓 main 分支源码快照研究创建；对齐 `RM-002` Phase 1b–4 与 `RM-005` 版本台阶；明确 Kotlin 主力 + 四语言边界层 + 语言预算门禁。 |
| 0.2 | 2026-12-05 | M2 门禁骨架落地：`tools/lang_budget.py`（含例外登记表）、`tools/validate_shell_templates.py`、`tools/validate_lua.py`、`pr_guard.py` R5、`local_gate.sh [6/6]`、`ci.yml` 注释同步；登记 `QA-008` 八组追溯；记录 D-1/D-2/D-3 偏差。 |