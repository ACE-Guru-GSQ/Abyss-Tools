#!/usr/bin/env bash
#
# N-ENG-001 · 本地可复现门禁（M1，P1）
#
# 目标：一条命令在本地跑出与 GitHub Actions CI 相同的门禁结果，
#      杜绝「CI 绿本地红 / 本地绿 CI 红」（FR-003）。CI 的 manifests
#      任务直接调用本脚本 --jvm 模式 —— 两侧共用同一入口，永不漂移；
#      合并判决仍以 GitHub Actions 为唯一事实源（AGENTS.md 纪律）。
#
# 用法：
#   bash tools/local_gate.sh            # 全量：Gradle 双变体构建 + 单测 + 全部 Python 门禁
#   bash tools/local_gate.sh --jvm      # 轻量：仅 Python 门禁（无需 JDK / Android SDK）
#   bash tools/local_gate.sh --gradle   # 仅 Gradle（assembleDebug/Release + test）
#
# Python 门禁共 9 步（与 ci.yml manifests 注释逐条对齐）：
#   [1/9] validate_manifests.py  通道夹具 schema + 版本单一事实源
#   [2/9] validate_appinfo.py    AppInfo ↔ gradle ↔ README（CORE-002 FR-005）
#   [3/9] spec_lint.py           N-ENG-008 规格登记完整性
#   [4/9] ui_text_budget.py      UI-001 文案预算
#   [5/9] validate_release_notes.py --markdown   N-ENG-010 逐文件
#   [6/9] 语言门禁               lang_budget / Shell 模板 / Lua 策略包（N-LANG-001/003/004）
#   [7/9] 门禁自测基线           循环所有实现 --self-test 的门禁脚本（坏输入必须被拒）
#   [8/9] landmark_check.py      N-ENG-011 地标完整性（合并静默回退守卫）
#   [9/9] verified_action_guard.py  SHL-009 生效态断言静态门禁（verify/rollback
#                                   完整性 / 静默吞错 / Composable 直调 Shizuku）
#
# 环境要求（FR-002：版本钉死，与 AGENTS.md 工具链整组对齐，勿单独升降）：
#   - JDK 17（temurin 推荐）
#   - Android SDK：compileSdk 36 平台包（build-tools 版本由 AGP 8.13.2 自取）
#   - Gradle 无需安装：仓库 wrapper（8.14）自动拉取发行版
#   - Python 3.10+（stdlib 即可，无第三方依赖）
#
# 签名材料（可选，FR-004）：ABYSS_KEYSTORE_FILE / ABYSS_KEYSTORE_PASSWORD /
#   ABYSS_KEY_ALIAS / ABYSS_KEY_PASSWORD 环境变量，或 local.properties 同名项。
#   缺失时 assembleRelease 自动降级为未签名产物（app/build.gradle.kts 既有
#   语义，与 CI fork PR 同款）—— 编译门禁照常执行，发布门禁由 release.yml
#   的发布者指纹校验兜底。
#
# 退出码：0 = 全部门禁通过；非 0 = 存在失败（fail-closed，不静默降级）。

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

MODE="${1:-full}"
case "$MODE" in
  full)     RUN_GRADLE=1; RUN_PYTHON=1 ;;
  --jvm)    RUN_GRADLE=0; RUN_PYTHON=1 ;;
  --gradle) RUN_GRADLE=1; RUN_PYTHON=0 ;;
  *)
    echo "用法: bash tools/local_gate.sh [full | --jvm | --gradle]" >&2
    echo "  full      Gradle 双变体构建 + 单测 + 全部 Python 门禁（默认）" >&2
    echo "  --jvm     仅 Python 门禁（无需 JDK / Android SDK）" >&2
    echo "  --gradle  仅 Gradle 构建与单测" >&2
    exit 2
    ;;
esac

echo "── N-ENG-001 本地门禁 · 模式: $MODE ─────────────────────────────"

# ── Gradle 部分（与 ci.yml build 任务同一组任务）──────────────────────
run_gradle() {
  # FR-004：签名材料缺失 → 显著提示后照常执行（未签名降级语义在 Gradle 侧）
  if [ -z "${ABYSS_KEYSTORE_FILE:-}" ] || [ ! -f "${ABYSS_KEYSTORE_FILE:-}" ]; then
    echo "⚠ 未检测到 release 签名材料（ABYSS_KEYSTORE_FILE）—— assembleRelease 将产出未签名 APK"
    echo "  （与 CI fork PR 同语义；发布门禁由 release.yml 指纹校验兜底）"
  fi
  ./gradlew assembleDebug assembleRelease --stacktrace
  ./gradlew test --stacktrace
  echo "✓ Gradle 门禁通过：assembleDebug + assembleRelease + test"
}

# ── Python 门禁部分（与 ci.yml manifests 任务同一组脚本）──────────────
run_python_gates() {
  echo "── [1/9] 通道清单 / 夹具 / 版本单一事实源（validate_manifests.py）"
  python3 tools/validate_manifests.py

  echo "── [2/9] AppInfo 单一事实源一致性（CORE-002 FR-005：AppInfo ↔ gradle ↔ README）"
  python3 tools/validate_appinfo.py

  echo "── [3/9] Spec-Lint（N-ENG-008）"
  python3 tools/spec_lint.py

  echo "── [4/9] UI 文案预算（UI-001）"
  python3 tools/ui_text_budget.py

  echo "── [5/9] 发布说明质量门禁（N-ENG-010，逐文件）"
  shopt -s nullglob
  local_files=(docs/release-notes/v*.md)
  shopt -u nullglob
  if [ "${#local_files[@]}" -eq 0 ]; then
    echo "主仓没有任何 docs/release-notes/v*.md —— N-ENG-010 要求每版本附说明" >&2
    exit 1
  fi
  for f in "${local_files[@]}"; do
    echo "校验 $f"
    python3 tools/validate_release_notes.py --markdown "$f"
  done
  echo "✓ ${#local_files[@]} 份发布说明全部通过质量门禁"

  # ── [6/9] 语言门禁（N-LANG-001 §3.3 / N-LANG-003 / N-LANG-004）─────
  # 三条门禁都先跑 --self-test：空跑通过（当前尚无 .sh/.lua 资产）无法区分
  # 「规则通过」与「规则失灵」，自检是这条门禁唯一诚实的证据。
  echo "── [6/9] 语言门禁（lang_budget + Shell 模板 + Lua 策略包）"
  python3 tools/lang_budget.py --self-test
  python3 tools/lang_budget.py
  python3 tools/validate_shell_templates.py --self-test
  python3 tools/validate_shell_templates.py
  python3 tools/validate_lua.py --self-test
  python3 tools/validate_lua.py

  # ── [7/8] 门禁自测基线（Gate Self-Test Baseline）────────────────────
  # 目标：把「人工一轮轮深挖才发现门禁脚本本身有缺陷」变成 CI 自动发现。
  # 做法：循环运行所有支持 --self-test 的门禁脚本，坏输入夹具必须被拒、
  #       行号必须准确 —— 规则修好与规则失灵由此可区分。
  # 自动发现而非硬编码清单：脚本只要真正实现了 --self-test（代码中以
  # 引号形式出现该参数）就会被纳入，新脚本自带自测即自动上基线。
  echo "── [7/9] 门禁自测基线（循环所有 --self-test）"
  shopt -s nullglob
  local_self_test_scripts=(tools/*.py)
  shopt -u nullglob
  local_self_test_ran=0
  for py in "${local_self_test_scripts[@]}"; do
    if grep -qE "['\"]--self-test['\"]" "$py"; then
      echo "  → $py --self-test"
      python3 "$py" --self-test
      local_self_test_ran=$((local_self_test_ran + 1))
    fi
  done
  if [ "$local_self_test_ran" -eq 0 ]; then
    echo "没有任何门禁脚本实现 --self-test —— 自测基线为空，fail-closed 拒绝通过" >&2
    exit 1
  fi
  echo "✓ $local_self_test_ran 个门禁脚本自测通过"

  # ── [8/9] 地标完整性（N-ENG-011）────────────────────────────────
  # 合并静默回退守卫：已合入的功能入口必须仍在代码里。PR #102 曾被并行分支
  # 在合并时整体盖回旧版本 —— 两侧 CI 全绿，功能静默消失，直到人工读代码
  # 才发现。有意删除功能时须在同一个 PR 修改 tools/landmarks.txt。
  echo "── [8/9] 地标完整性（N-ENG-011 合并静默回退守卫）"
  python3 tools/landmark_check.py

  # ── [9/9] 生效态断言静态门禁（SHL-009）──────────────────────────
  # 《Abyss-Tools 功能实现调研与重写方案》附录 A 的落地门禁：
  #   V1 VerifiedAction 构造必须带 verify / rollback，禁止 verify = { true }
  #      假动作（A.5.5 退出判据：local_gate --jvm 拦得住假 action）；
  #   V2 禁止空 catch / 空 onFailure（根因六：静默吞错 = 功能不存在）；
  #   V3 禁止 Composable 内直调 Shizuku（AGENTS.md 模块纪律 5）。
  # 自身在 [7/9] 自测基线里另有 15 例坏夹具回归。
  echo "── [9/9] 生效态断言静态门禁（SHL-009 verified_action_guard.py）"
  python3 tools/verified_action_guard.py
}

if [ "$RUN_GRADLE" -eq 1 ]; then
  run_gradle
fi
if [ "$RUN_PYTHON" -eq 1 ]; then
  run_python_gates
fi

echo "── N-ENG-001 本地门禁全部通过（与 GitHub Actions CI 同一组命令）"
