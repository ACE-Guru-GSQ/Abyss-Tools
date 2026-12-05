#!/usr/bin/env python3
"""
N-LANG-003 · Shell 命令模板与 bootstrap 资产校验（M2，fail-closed）。

校验对象（N-LANG-001 §3.1 白名单目录内的 .sh 资产）：
  - core/shell/src/main/resources/shell/**/*.sh + templates.json
  - app/src/main/assets/bootstrap/**/*.sh

四项校验：
  1. 占位符 schema：只允许 `{{token}}`，token 必须匹配 `[a-z][a-z0-9_]*`；
     模板首行须用 `# tokens: a,b` 声明使用到的 token，声明集与使用集必须
     完全一致（多声明 = 空口承诺，少声明 = 未登记变量）。
  2. 元字符：未加引号的 `;` `|` `&` `` ` `` `$(` 一律拒绝 —— 命令串只允许
     由 Kotlin 侧 `requireSafeToken` / `shellQuote` 填充后整体交给
     `ShellGateway.exec`，模板自己不得拼接 / 管道 / 命令替换。
  3. templates.json：id 唯一、file 必须在 shell 资源根内且存在、tokens 与
     文件实际占位符一致、每个 .sh 都必须被登记（防孤儿模板）。
  4. shellcheck：有 .sh 资产时 `shellcheck -s sh -S warning` 必须零输出；
     环境缺 shellcheck 视为失败（不静默降级），并禁止 `# shellcheck disable`。

退出码：0 = 通过；1 = 违规；2 = 运行环境错误。

用法：
  python3 tools/validate_shell_templates.py
  python3 tools/validate_shell_templates.py --self-test
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import tempfile
import sys
from pathlib import Path

ROOT_DEFAULT = Path(__file__).resolve().parent.parent

SHELL_RES = Path("core/shell/src/main/resources/shell")
BOOTSTRAP = Path("app/src/main/assets/bootstrap")
TEMPLATES_JSON = "templates.json"

PLACEHOLDER_RE = re.compile(r"\{\{([^{}]*)\}\}")
TOKEN_RE = re.compile(r"^[a-z][a-z0-9_]*$")
TOKENS_DECL_RE = re.compile(r"^#\s*tokens\s*:\s*(.*)$")
TEMPLATE_ID_RE = re.compile(r"^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)*$")
DISABLE_RE = re.compile(r"#\s*shellcheck\s+disable")


def unsafe_metachars(line: str) -> list[tuple[str, int]]:
    """返回未加引号的危险元字符 [(字符, 列号)]。

    单引号内的内容整体字面量（Lua/Shell 同款语义）；双引号内 `$(` 与反引号
    仍然生效，必须拦；`2>&1` 的 `&` 属于重定向，不拦；`#` 起到行尾注释作用。
    """
    issues: list[tuple[str, int]] = []
    i = 0
    quote: str | None = None
    n = len(line)
    while i < n:
        ch = line[i]
        if quote == "'":
            if ch == "'":
                quote = None
            i += 1
            continue
        if quote == '"':
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                quote = None
                i += 1
                continue
            if ch == "`":
                issues.append(("`", i))
            elif line.startswith("$(", i):
                issues.append(("$(", i))
            i += 1
            continue
        # 未加引号
        if ch == "\\":
            i += 2
            continue
        if ch in "'\"":
            quote = ch
            i += 1
            continue
        if ch == "#":
            break
        if ch in ";|`":
            issues.append((ch, i))
        elif ch == "&":
            if i > 0 and line[i - 1] == ">":
                pass  # 2>&1 重定向
            else:
                issues.append(("&", i))
        elif line.startswith("$(", i):
            issues.append(("$(", i))
        i += 1
    return issues


def declared_tokens(path: Path) -> tuple[set[str], list[str]]:
    """读取首行 `# tokens:` 声明（允许出现在前 5 行注释里）。"""
    errors: list[str] = []
    declared: set[str] = set()
    found = False
    for line in path.read_text(encoding="utf-8").splitlines()[:5]:
        m = TOKENS_DECL_RE.match(line.strip())
        if not m:
            continue
        found = True
        for raw in m.group(1).split(","):
            token = raw.strip()
            if not token:
                continue
            if not TOKEN_RE.match(token):
                errors.append(f"{path}: 声明了非法 token `{token}`（要求 [a-z][a-z0-9_]*）")
                continue
            if token in declared:
                errors.append(f"{path}: token `{token}` 重复声明")
            declared.add(token)
    if not found:
        # 无声明等价于声明为空集；文件里一旦出现占位符就会被下面的集合比对拦下
        return set(), errors
    return declared, errors


def check_template(path: Path, root: Path) -> list[str]:
    rel = path.relative_to(root).as_posix()
    errors: list[str] = []
    text = path.read_text(encoding="utf-8")

    declared, decl_errors = declared_tokens(path)
    errors.extend(decl_errors)
    used: set[str] = set()
    for lineno, line in enumerate(text.splitlines(), 1):
        if DISABLE_RE.search(line):
            errors.append(f"{rel}:{lineno} 禁止 `shellcheck disable` 指令（会静默豁免告警）")
        stripped = line.strip()
        if stripped and not stripped.startswith("#"):
            for ch, col in unsafe_metachars(line):
                errors.append(
                    f"{rel}:{lineno}:{col + 1} 未转义元字符 `{ch}`"
                    "（模板只接受 {{token}} 占位，禁止拼接 / 管道 / 命令替换）"
                )
        for token in PLACEHOLDER_RE.findall(line):
            if not TOKEN_RE.match(token):
                errors.append(
                    f"{rel}:{lineno} 非法占位符 `{{{{{token}}}}}`（要求 [a-z][a-z0-9_]*）"
                )
            else:
                used.add(token)

    undeclared = sorted(used - declared)
    unused = sorted(declared - used)
    if undeclared:
        errors.append(f"{rel}: 使用了未声明的 token {undeclared}（补 `# tokens:` 首行）")
    if unused:
        errors.append(f"{rel}: 声明了但未使用的 token {unused}（空口承诺也是漂移）")
    return errors


def check_templates_json(shell_root: Path, root: Path) -> list[str]:
    errors: list[str] = []
    path = shell_root / TEMPLATES_JSON
    if not path.exists():
        stray = sorted(p.name for p in shell_root.glob("*.sh"))
        if stray:
            errors.append(
                f"{path.relative_to(root)} 缺失：存在 {len(stray)} 个 .sh 模板但无登记表"
                "（N-LANG-003 FR-001 要求模板集中登记）"
            )
        return errors
    try:
        doc = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        return [f"{path.relative_to(root)}: JSON 解析失败：{exc}"]

    if not isinstance(doc, dict) or doc.get("version") != 1:
        errors.append(f"{path.relative_to(root)}: 顶层须为 {{\"version\": 1, ...}}")
        return errors
    entries = doc.get("templates")
    if not isinstance(entries, list) or not entries:
        errors.append(f"{path.relative_to(root)}: `templates` 须为非空数组")
        return errors

    listed: set[str] = set()
    ids: set[str] = set()
    for idx, entry in enumerate(entries):
        where = f"{path.relative_to(root)}: templates[{idx}]"
        if not isinstance(entry, dict):
            errors.append(f"{where} 须为对象")
            continue
        tid = entry.get("id")
        rel_file = entry.get("file")
        tokens = entry.get("tokens")
        if not isinstance(tid, str) or not TEMPLATE_ID_RE.match(tid):
            errors.append(f"{where}: `id` 非法或缺失（要求点分层小写，如 `battery.set`）")
        elif tid in ids:
            errors.append(f"{where}: `id` 重复：{tid}")
        else:
            ids.add(tid)
        if not isinstance(rel_file, str) or not rel_file or rel_file.startswith("/") \
                or ".." in Path(rel_file).parts:
            errors.append(f"{where}: `file` 必须是 shell 资源根内的相对路径")
            continue
        target = shell_root / rel_file
        if not target.exists():
            errors.append(f"{where}: `file` 不存在：{rel_file}")
            continue
        listed.add(rel_file)
        if not isinstance(tokens, list) or not all(
                isinstance(t, str) and TOKEN_RE.match(t) for t in tokens):
            errors.append(f"{where}: `tokens` 须为合法 token 数组")
            continue
        declared, _ = declared_tokens(target)
        if set(tokens) != declared:
            errors.append(
                f"{where}: `tokens` {sorted(tokens)} 与文件声明 {sorted(declared)} 不一致"
            )

    for sh in sorted(shell_root.rglob("*.sh")):
        rel = sh.relative_to(shell_root).as_posix()
        if rel not in listed:
            errors.append(f"{rel}: 未被 {TEMPLATES_JSON} 登记（孤儿模板）")
    return errors


def run_shellcheck(files: list[Path], root: Path) -> list[str]:
    if not files:
        return []
    exe = shutil.which("shellcheck")
    if exe is None:
        return [
            "环境缺 shellcheck：有 .sh 资产时不允许跳过静态检查"
            "（本地安装 shellcheck，CI ubuntu-latest 自带）"
        ]
    errors: list[str] = []
    for f in files:
        r = subprocess.run(
            [exe, "-s", "sh", "-S", "warning", "--format=gcc", str(f)],
            capture_output=True, text=True,
        )
        if r.returncode != 0:
            detail = (r.stdout or r.stderr).strip()
            errors.append(f"{f.relative_to(root)}: shellcheck 未通过\n{detail}")
    return errors


def collect_shell_files(root: Path) -> list[Path]:
    files: list[Path] = []
    for base in (SHELL_RES, BOOTSTRAP):
        target = root / base
        if target.exists():
            files.extend(sorted(target.rglob("*.sh")))
    return files


def check(root: Path) -> tuple[list[Path], list[str]]:
    files = collect_shell_files(root)
    errors: list[str] = []
    for f in files:
        errors.extend(check_template(f, root))
    shell_root = root / SHELL_RES
    if shell_root.exists():
        errors.extend(check_templates_json(shell_root, root))
    errors.extend(run_shellcheck(files, root))
    return files, errors


def self_test() -> int:
    """元字符与占位符规则回归：必须报 / 不许报成对出现。"""
    samples = [
        ('echo "$(id)"', True, "双引号内命令替换"),
        ("echo `id`", True, "反引号命令替换"),
        ("echo $HOME; id", True, "未加引号的分号串联"),
        ("dumpsys battery set level ${LEVEL} | grep x", True, "未加引号的管道"),
        ("echo 'a|b;c'", False, "单引号内字面量"),
        ('echo "a;b"', False, "双引号内的字面分号"),
        ("cmd >/dev/null 2>&1", False, "重定向不误报"),
        ("appops set com.x OP allow && echo done", True, "&& 串联"),
        ('echo "{{level}}"', False, "合法占位符 + 引号"),
    ]
    failed = 0
    for line, expect_bad, note in samples:
        bad = bool(unsafe_metachars(line))
        if bad != expect_bad:
            failed += 1
            print(f"[self-test] ✗ {note}：{line!r} 期望 bad={expect_bad} 实际 {bad}")
        else:
            print(f"[self-test] ✓ {note}：{line!r} → bad={bad}")

    token_cases = [("level", True), ("Level", False), ("a-b", False), ("", False)]
    for token, expect in token_cases:
        got = bool(TOKEN_RE.match(token))
        if got != expect:
            failed += 1
            print(f"[self-test] ✗ token {token!r} 期望 {expect} 实际 {got}")
    print("[self-test] ✓ token schema 校验项执行完毕")

    # 场景级断言：坏登记表 + 零 .sh 资产，也必须产出 errors（不得被空跑吞掉）
    with tempfile.TemporaryDirectory() as td:
        tree = Path(td)
        shell = tree / SHELL_RES
        shell.mkdir(parents=True)
        (shell / TEMPLATES_JSON).write_text("{ \"version\": 1, \"templates\": [ ,,, }", encoding="utf-8")
        files, errs = check(tree)
        if files or not errs:
            failed += 1
            print(f"[self-test] ✗ 坏登记表 + 无 .sh 资产：files={files} errors={errs}（应为 errors 非空）")
        else:
            print("[self-test] ✓ 坏登记表即使零 .sh 资产也产出 errors（空跑不得吞错）")

    if failed:
        print(f"[self-test] ✗ {failed} 例不符", file=sys.stderr)
        return 1
    print("[self-test] ✓ 元字符 / 占位符 / 空跑吞错规则全部符合预期")
    return 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="N-LANG-003 Shell 模板校验")
    parser.add_argument("--root", default=None, help="仓库根（默认本仓）")
    parser.add_argument("--self-test", action="store_true", help="规则回归自检")
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

    root = Path(args.root).resolve() if args.root else ROOT_DEFAULT
    files, errors = check(root)

    # ① 错误优先于空跑：登记表 / shellcheck 的问题不得被「无 .sh 资产」吞掉。
    #    旧实现先判 `not files` 再判 errors，于是「templates.json 坏掉但当期
    #    还没落任何 .sh」会打印「空跑通过」并 exit 0 —— 登记表坏了也照样绿。
    if errors:
        print(f"::error::[shell-templates] {len(errors)} 处违规（{len(files)} 个 .sh 资产）：",
              file=sys.stderr)
        for e in errors:
            print(f"  · {e}", file=sys.stderr)
        return 1

    # ② 空跑态：显式打出解析到的资产根，区分「M2 尚未资产化」与「路径漂移」。
    #    只打印不判红 —— 当前两处资产根确实都还不存在，硬判会立刻把主干弄红。
    if not files:
        roots = "；".join(
            f"{base.as_posix()}（{'存在' if (root / base).exists() else '不存在'}）"
            for base in (SHELL_RES, BOOTSTRAP)
        )
        print("[shell-templates] 无 Shell 模板资产（M2 起点：命令模板尚未资产化）"
              " —— 门禁空跑通过，规则回归由 --self-test 覆盖")
        print(f"[shell-templates] 空跑态资产根：{roots}")
        print("::notice title=shell-templates::门禁处于空跑态；如已落资产，"
              "请核对上述资产根是否漂移")
        return 0

    print(f"[shell-templates] ✓ {len(files)} 个 .sh 模板：占位符 / 元字符 / 登记表 / shellcheck 全部通过")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))