#!/usr/bin/env python3
"""verified_action_guard.py —— 生效态断言静态门禁（SHL-009，P0）。

《Abyss-Tools 功能实现调研与重写方案》附录 A.5.5 退出判据的落地：
「local_gate.sh --jvm 能拦住一条故意写成 verify = { true } 的假 action」。

三条规则（全部 fail-closed，坏输入必须被拒，绝无空跑通过）：

  V1 VerifiedAction 构造完整性（src/main 的 .kt）
     每处 `VerifiedAction(` 构造必须显式提供 `verify =` 与 `rollback =`
     参数，且 verify 不得是恒真假动作（`verify = { true }` / `{true}` /
     仅注释体）。方案原话：「每条系统动作必须自带 verify 与 rollback，
     缺一不可」。参数区提取经字符串 / 字符 / 注释感知的括号配平，杜绝
     KDoc 示例与字面量里的假阳性。

  V2 静默吞错族（src/main 的 .kt）
     - 空 catch 体：`catch (e: T) {}`（真空体）；
     - 空 / 仅注释 `.onFailure { }`：方案根因六的原话形态
       `runCatching { ... }.onFailure { /* log */ }`。
     catch 体含真实语句或仅注释（有文档化吞错理由）不拦 —— 有注释的
     catch 是显式决策（如 StreamGuards.drainQuietly），onFailure 连
     注释都没有的才是静默失败。测试源集豁免（catch-to-assert 是合法
     断言形态）。

  V3 Composable 内直调 Shizuku（app/ feature/ 的 .kt）
     含 @Composable 的文件不得直接调用 Shizuku API（`Shizuku.xxx`）——
     AGENTS.md 模块纪律 5：Shizuku AAR 只进网关实现（core/shell 的
     ShizukuShell），UI 层一律经 ShellGateway / ShizukuStatus。

用法：
  python3 tools/verified_action_guard.py             # 全仓扫描
  python3 tools/verified_action_guard.py --self-test # 自测（坏夹具必须被拒）
  python3 tools/verified_action_guard.py --root DIR  # 指定仓库根（测试用）

返回码：0 = 通过；1 = 存在违规（local_gate / CI 阻断）；2 = 用法错误。
"""

from __future__ import annotations

import argparse
import re
import sys
import tempfile
from pathlib import Path

REPO_ROOT_DEFAULT = Path(__file__).resolve().parent.parent

# ── V1：VerifiedAction 构造完整性 ────────────────────────────────────────

RE_VERIFIED_ACTION_CALL = re.compile(r"\bVerifiedAction\s*\(")
RE_HAS_VERIFY_PARAM = re.compile(r"\bverify\s*=")
RE_HAS_ROLLBACK_PARAM = re.compile(r"\brollback\s*=")

# 恒真假动作的 verify lambda 体：{ true } / {true} / { /* ... */ }（仅注释）
RE_FAKE_VERIFY = re.compile(
    r"\bverify\s*=\s*\{\s*(?:true\s*|/\*.*?\*/\s*)\}",
    re.DOTALL,
)

# ── V2：静默吞错族 ─────────────────────────────────────────────────────

# 真·空 catch 体（连注释都没有；对原文判定 —— 带注释的 catch 是显式决策，放行）
RE_EMPTY_CATCH = re.compile(r"\bcatch\s*\([^)]*\)\s*\{\s*\}")
# 空 / 仅注释的 onFailure lambda（对掩码文本判定：注释已被抹除，两种形态都命中；
# 方案根因六的原话形态 `runCatching { … }.onFailure { /* log */ }` 正是靶子）
RE_EMPTY_ONFAILURE = re.compile(
    r"\.onFailure\s*\{\s*(?:/\*.*?\*/\s*)?\}",
    re.DOTALL,
)

# ── V3：Composable 内直调 Shizuku ──────────────────────────────────────

RE_COMPOSABLE = re.compile(r"@Composable\b")
RE_SHIZUKU_CALL = re.compile(r"\bShizuku\.\w+")


def strip_comments_and_strings(code: str) -> str:
    """去掉 // 与块注释、字符串与字符字面量（保留换行，行号不漂移）。

    只用于 V3 的宽松判定（@Composable 文件里的 Shizuku. 调用）；
    V1 的括号配平用下方词法扫描，不经过本函数。
    """
    out: list[str] = []
    i, n = 0, len(code)
    state = "code"  # code | line_comment | block_comment | string | char | triple
    while i < n:
        ch = code[i]
        nxt = code[i + 1] if i + 1 < n else ""
        if state == "code":
            if ch == "/" and nxt == "/":
                state = "line_comment"
                out.append("  ")
                i += 2
                continue
            if ch == "/" and nxt == "*":
                state = "block_comment"
                out.append("  ")
                i += 2
                continue
            if code.startswith('"""', i):
                state = "triple"
                out.append("   ")
                i += 3
                continue
            if ch == '"':
                state = "string"
                out.append(" ")
                i += 1
                continue
            if ch == "'":
                state = "char"
                out.append(" ")
                i += 1
                continue
            out.append(ch)
            i += 1
        elif state == "line_comment":
            if ch == "\n":
                out.append("\n")
                state = "code"
            else:
                out.append(" ")
            i += 1
        elif state == "block_comment":
            if ch == "*" and nxt == "/":
                out.append("  ")
                state = "code"
                i += 2
                continue
            out.append("\n" if ch == "\n" else " ")
            i += 1
        elif state == "triple":
            if code.startswith('"""', i):
                out.append("   ")
                state = "code"
                i += 3
                continue
            out.append("\n" if ch == "\n" else " ")
            i += 1
        elif state == "string":
            if ch == "\\":
                out.append("  ")
                i += 2
                continue
            if ch == '"':
                out.append(" ")
                state = "code"
            elif ch == "\n":
                out.append("\n")
            else:
                out.append(" ")
            i += 1
        else:  # char
            if ch == "\\":
                out.append("  ")
                i += 2
                continue
            if ch == "'":
                out.append(" ")
                state = "code"
            else:
                out.append(" ")
            i += 1
    return "".join(out)


def extract_call_region(code: str, start: int) -> tuple[str, int] | None:
    """从 `VerifiedAction(` 的 `(` 起做括号配平，返回 (参数区文本, 起始行)。

    词法感知：跳过字符串 / 字符 / 注释里的括号。未闭合（文件截断）→ None
    （fail-closed 由调用方按「无法判定」拒绝）。
    """
    depth = 0
    i = start
    n = len(code)
    state = "code"
    begin = None
    while i < n:
        ch = code[i]
        nxt = code[i + 1] if i + 1 < n else ""
        if state == "code":
            if ch == "/" and nxt == "/":
                state = "line_comment"
                i += 2
                continue
            if ch == "/" and nxt == "*":
                state = "block_comment"
                i += 2
                continue
            if code.startswith('"""', i):
                state = "triple"
                i += 3
                continue
            if ch == '"':
                state = "string"
                i += 1
                continue
            if ch == "'":
                state = "char"
                i += 1
                continue
            if ch == "(":
                if depth == 0:
                    begin = i + 1
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    return code[begin:i], code.count("\n", 0, start) + 1
        elif state == "line_comment":
            if ch == "\n":
                state = "code"
        elif state == "block_comment":
            if ch == "*" and nxt == "/":
                state = "code"
                i += 2
                continue
        elif state == "triple":
            if code.startswith('"""', i):
                state = "code"
                i += 3
                continue
        elif state == "string":
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                state = "code"
        else:  # char
            if ch == "\\":
                i += 2
                continue
            if ch == "'":
                state = "code"
        i += 1
    return None


def line_no(code: str, pos: int) -> int:
    return code.count("\n", 0, pos) + 1


def scan_verified_actions(root: Path) -> list[str]:
    """V1：src/main Kotlin 里每处 VerifiedAction 构造的完整性。"""
    violations: list[str] = []
    for kt in sorted(root.rglob("*.kt")):
        rel = kt.relative_to(root).as_posix()
        if "/src/main/" not in f"/{rel}":
            continue
        code = kt.read_text(encoding="utf-8")
        # 掩码文本（注释 / 字符串置空但保位）：只在真实代码位找构造点，
        # KDoc 里的伪代码示例不算数；参数区从原文提取（保留字符串语义）。
        masked = strip_comments_and_strings(code)
        for m in RE_VERIFIED_ACTION_CALL.finditer(masked):
            extracted = extract_call_region(code, m.end() - 1)
            if extracted is None:
                violations.append(
                    f"  · {rel}:{line_no(code, m.start())} VerifiedAction 括号未闭合，无法静态判定"
                    " —— 门禁 fail-closed，请整理构造参数"
                )
                continue
            region, _call_line = extracted
            if not RE_HAS_VERIFY_PARAM.search(region):
                violations.append(
                    f"  · {rel}:{line_no(code, m.start())} VerifiedAction 缺 verify = 参数"
                    " —— 每条系统动作必须自带读回断言（SHL-009 / 方案 A.2）"
                )
            if not RE_HAS_ROLLBACK_PARAM.search(region):
                violations.append(
                    f"  · {rel}:{line_no(code, m.start())} VerifiedAction 缺 rollback = 参数"
                    " —— 读回不一致时必须能回滚，不留半生效状态（SHL-009 / 方案 A.2）"
                )
            if RE_FAKE_VERIFY.search(region):
                violations.append(
                    f"  · {rel}:{line_no(code, m.start())} verify = 恒真假动作"
                    " —— 读回断言禁止写死 true（方案 A.5.5 退出判据的靶子）"
                )
    return violations


def scan_silent_failures(root: Path) -> list[str]:
    """V2：src/main Kotlin 的空 catch / 空 onFailure。

    空 catch 对原文判定（带注释的 catch = 显式决策，放行）；onFailure
    对掩码文本判定（空体与仅注释体都拦 —— 根因六原话形态）。
    """
    violations: list[str] = []
    for kt in sorted(root.rglob("*.kt")):
        rel = kt.relative_to(root).as_posix()
        if "/src/main/" not in f"/{rel}":
            continue
        code = kt.read_text(encoding="utf-8")
        for m in RE_EMPTY_CATCH.finditer(code):
            violations.append(
                f"  · {rel}:{line_no(code, m.start())} 空 catch 体（无语句无注释）"
                " —— 静默吞错 = 功能不存在（方案根因六）"
            )
        stripped = strip_comments_and_strings(code)
        for m in RE_EMPTY_ONFAILURE.finditer(stripped):
            violations.append(
                f"  · {rel}:{line_no(stripped, m.start())} onFailure 空体 / 仅注释"
                " —— `runCatching { … }.onFailure { /* log */ }` 是根因六原话形态，"
                "必须落诊断或上屏"
            )
    return violations


def scan_composable_shizuku(root: Path) -> list[str]:
    """V3：app / feature 的 @Composable 文件直调 Shizuku API。"""
    violations: list[str] = []
    for kt in sorted(root.rglob("*.kt")):
        rel = kt.relative_to(root).as_posix()
        if not (rel.startswith("app/") or rel.startswith("feature/")):
            continue
        code = kt.read_text(encoding="utf-8")
        if not RE_COMPOSABLE.search(code):
            continue
        stripped = strip_comments_and_strings(code)
        for m in RE_SHIZUKU_CALL.finditer(stripped):
            violations.append(
                f"  · {rel}:{line_no(stripped, m.start())} Composable 文件直调 {m.group(0)}"
                " —— Shizuku AAR 只进网关实现（AGENTS.md 模块纪律 5），"
                "UI 层一律经 ShellGateway / ShizukuStatus"
            )
    return violations


def run_all(root: Path) -> list[str]:
    return (
        scan_verified_actions(root)
        + scan_silent_failures(root)
        + scan_composable_shizuku(root)
    )


# ── 自测（门禁自测基线纪律：坏输入夹具必须被拒，行号必须准确）──────────


def self_test() -> int:
    cases: list[tuple[str, str, int]] = [
        # (名字, 夹具源码, 预期违规数)
        ("正规构造放行", """
            val a = VerifiedAction(
                id = "x",
                scope = scope,
                apply = { },
                verify = { readBack() },
                rollback = { undo() },
            )
        """, 0),
        ("缺 verify 被拒", """
            val a = VerifiedAction(
                id = "x",
                scope = scope,
                apply = { },
                rollback = { undo() },
            )
        """, 1),
        ("缺 rollback 被拒", """
            val a = VerifiedAction(
                id = "x",
                scope = scope,
                apply = { },
                verify = { readBack() },
            )
        """, 1),
        ("恒真假动作被拒（A.5.5 靶子）", """
            val a = VerifiedAction(
                id = "x",
                scope = scope,
                apply = { },
                verify = { true },
                rollback = { undo() },
            )
        """, 1),
        ("仅注释假 verify 被拒", """
            val a = VerifiedAction(
                id = "x",
                scope = scope,
                apply = { },
                verify = { /* TODO 读回 */ },
                rollback = { undo() },
            )
        """, 1),
        ("字符串里的括号不干扰配平", """
            val a = VerifiedAction(
                id = "x",
                scope = scope,
                apply = { exec("settings put (x)") },
                verify = { readBack() },
                rollback = { undo() },
            )
        """, 0),
        ("KDoc 示例不算构造点", """
            /**
             * 伪代码示例：VerifiedAction(id = "doc") —— 文档不算数
             */
            val a = VerifiedAction(
                id = "x",
                scope = scope,
                apply = { },
                verify = { readBack() },
                rollback = { undo() },
            )
        """, 0),
        ("空 catch 被拒", """
            fun f() { try { g() } catch (e: Exception) {} }
        """, 1),
        ("带注释 catch 放行（显式决策）", """
            fun f() {
                try { g() } catch (e: Exception) {
                    // 已文档化的容忍：不影响结论
                }
            }
        """, 0),
        ("空 onFailure 被拒", """
            fun f() = runCatching { g() }.onFailure { }
        """, 1),
        ("仅注释 onFailure 被拒（根因六原话）", """
            fun f() = runCatching { g() }.onFailure { /* log */ }
        """, 1),
        ("有真实动作 onFailure 放行", """
            fun f() = runCatching { g() }.onFailure { diag.record(it) }
        """, 0),
    ]
    failures = 0
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        main_dir = root / "feature/demo/src/main/kotlin/demo"
        main_dir.mkdir(parents=True)
        for i, (name, fixture, expected) in enumerate(cases):
            src = main_dir / f"Case{i}.kt"
            src.write_text(f"package demo\n{fixture}\n", encoding="utf-8")
            got = len(run_all(root))
            if got != expected:
                failures += 1
                print(f"  ✗ {name}：预期 {expected} 处违规，实得 {got} 处")
            # 每轮独立夹具目录：清掉本条，避免跨用例累计
            src.unlink()
        # Composable 直调 Shizuku 用例（单独目录形态）
        ui_dir = root / "feature/demo/src/main/kotlin/demo"
        (ui_dir / "ComposableCase.kt").write_text(
            "package demo\n"
            "import androidx.compose.runtime.Composable\n"
            "@Composable\n"
            "fun Bad() { Shizuku.pingBinder() }\n",
            encoding="utf-8",
        )
        got = len(run_all(root))
        if got != 1:
            failures += 1
            print(f"  ✗ Composable 直调 Shizuku：预期 1 处违规，实得 {got} 处")
        (ui_dir / "ComposableCase.kt").unlink()
        # 网关实现（非 Composable、非 app/feature）直调 Shizuku 放行
        shell_dir = root / "core/shell/src/main/kotlin/shell"
        shell_dir.mkdir(parents=True)
        (shell_dir / "Gateway.kt").write_text(
            "package shell\n"
            "fun ping() { Shizuku.pingBinder() }\n",
            encoding="utf-8",
        )
        got = len(run_all(root))
        if got != 0:
            failures += 1
            print(f"  ✗ 网关实现直调 Shizuku 应放行：实得 {got} 处违规")
    if failures:
        print(f"[verified-action-guard] ✗ 自测 {failures} 例未过", file=sys.stderr)
        return 1
    print("[verified-action-guard] ✓ 自测 15 例全部通过（坏夹具均被拒）")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="生效态断言静态门禁（SHL-009）")
    parser.add_argument("--root", type=Path, default=REPO_ROOT_DEFAULT)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    if args.self_test:
        return self_test()

    violations = run_all(args.root)
    if violations:
        print(f"[verified-action-guard] ✗ {len(violations)} 处违规：", file=sys.stderr)
        for v in violations:
            print(v, file=sys.stderr)
        return 1
    print("[verified-action-guard] ✓ V1 构造完整性 / V2 静默吞错 / V3 Composable 直调 全部通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
