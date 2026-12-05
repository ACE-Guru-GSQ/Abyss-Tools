# 贡献指南（Contributing to Abyss Tools）

> 给外部贡献者：本仓库欢迎任何人在 fork 上提交改动。本文把「怎样让改动
> 一次过门禁」写成可执行的步骤，请与 [AGENTS.md](AGENTS.md) 的工程纪律一起
> 读——改代码前先读完这两份。

## 30 秒版

1. fork 本仓 → 建分支 → 小步提交（Conventional commits + 中文描述）；
2. 本地跑 `bash tools/local_gate.sh --jvm`（纯 Python 门禁，无需 JDK / Android SDK）
   或 `bash tools/local_gate.sh`（全量：Gradle 构建 + 单测 + 全部门禁）；
3. 开 PR，按模板填写验证证据；
4. 等 GitHub Actions 四道门禁全绿，由维护者 review 后 squash 合并。

改动大、周期长时，**先开 issue 说清楚方案再动手**——尤其涉及工具链、签名、
发布流程、门禁脚本这几类，见下文「敏感改动」。

## 提交纪律

- Conventional commits + 中文描述：`feat(core:update): 补丁引擎 支持断点续传`。
  PR 标题会被 `pr-lint` 门禁校验，`type` 限
  `feat/fix/docs/style/refactor/perf/test/build/ci/chore/revert`。
- 小步提交，每个提交自洽可读——「完成一部分就写入仓库」，不要攒一个大提交。
- **改动只做一件事**：门禁类 PR 不夹带业务改动，业务类 PR 不顺手改门禁。

## 代码纪律（摘自 AGENTS.md，改代码前必读）

- 业务 UI 不直接调玻璃底层 API，一律走 `core:designsystem` 的 `glass` 包。
- 远端数据走 `UiState` 三态（Loading / Error / Data），不做「加载中显示假数据」。
- 版本比较只用 `core:common` 的 `SemVer`，全仓禁止手写 `split(".")`。
- 渠道 URL 只认 `AbyssChannels`，运行时 URL 一律过白名单。
- `core:update` / `core:plugin` / `core:common` / `core:shell` / `plugin-sdk`
  保持纯 JVM 可单测，Android 依赖隔离在接口后面。
- 数据契约 fail-closed：坏 JSON / 坏版本号 / 路径穿越 / 签名不符一律拒绝并给人话错误。
- 手动 DI（ServiceRegistry），框架期不引 Hilt / KSP / kapt。

## 工具链（勿单独升降）

Kotlin 2.3.21 / AGP 8.13.2 / Gradle 8.14 / Compose BOM 2026.02.00 / JDK 17 /
compileSdk 36 / minSdk 26 / targetSdk 28。这是 Android-Guru-Agent 已验证的整组
组合，**不接受单独升降某一个**；要升级请整组联动并通过全量 CI。依赖机器人
的同类升级请求也已按此冻结。

## 本地门禁

```bash
bash tools/local_gate.sh --jvm     # 纯 Python 门禁（无需 JDK / Android SDK，最快）
bash tools/local_gate.sh           # 全量：Gradle 双变体 + 单测 + 全部门禁
bash tools/local_gate.sh --gradle  # 只跑 Gradle
```

CI 的 `manifests` 任务直接调用同一个脚本，本地与 CI 同源，杜绝「CI 绿本地红」。
但**本地绿灯不构成合并依据**——合并判决的唯一事实源是 GitHub Actions。

门禁脚本自身带 `--self-test`（坏输入夹具必须被拒）。改动 `tools/` 下的脚本时
请先跑自测，别让「扫不到」被当成「没问题」。

## 提 PR

- 从 `main` 切分支，命名建议 `feat/…` / `fix/…` / `docs/…`。
- PR 描述按 [.github/PULL_REQUEST_TEMPLATE.md](.github/PULL_REQUEST_TEMPLATE.md)
  模板填写，重点是**验证证据**（贴 `local_gate.sh` 的实际输出）与**未做事项**。
- 关联规格编号时在描述里写明（如 SHL-003 / FEAT-027），评审会据此核对规格登记。

### CI 在 fork 上的语义（重要）

外部贡献者的 PR 来自 fork，有两处与维护者直推不同：

1. **首次贡献的 workflow 需要维护者批准**才会运行（GitHub 对 fork 的默认策略）。
   在批准前，你可以先在自己的 fork 上跑同款 workflow 作为同口径证据，并在
   PR 里贴出该 run 链接。
2. fork 没有仓库 secrets，`assembleRelease` 会降级为**未签名产物**——编译门禁
   照常执行，发布门禁由 `release.yml` 的发布者指纹校验兜底。

## 与主干并行时的冲突处理

维护者**无法**直接更新外部 fork 分支（`update-branch` 对 fork 不生效），所以：

- 开工前先看有没有别人正在改同一批文件——`AppInfo.kt` / `AndroidManifest.xml` /
  网关接口 / `SPEC-INDEX.md` 是冲突高发区；
- 主干前进后，请在自己的 fork 上 `git rebase origin/main` 解决冲突再推送；
- 长时间并行的大改动，建议拆小步或先合一部分，避免最后一次性撞上多处冲突。

## 敏感改动

以下改动会影响其他贡献者或用户信任链，**请先开 issue 讨论方案**再动手：

- 工具链版本（见「工具链」）；
- 签名与发布流程（`.github/workflows/release.yml`、发布者指纹常量）；
- 门禁脚本的判据放宽（`tools/`）；
- 数据契约与运行时白名单的收紧或放宽。

## 沟通

- issue / PR 讨论用中文即可。
- 维护者按 AGENTS.md 的纪律逐条核对改动，请耐心等门禁跑完。
