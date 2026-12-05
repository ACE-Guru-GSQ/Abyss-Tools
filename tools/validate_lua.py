#!/usr/bin/env python3
"""
N-LANG-004 · Lua 策略包静态校验（M2，fail-closed）。

Lua 在本仓只承担「受限策略脚本」：蓝图守卫 / 病毒拦截规则包 / ScriptLab 第三
语言。脚本来自签名补丁通道或用户在 ScriptLab 手写二次确认，因此静态门禁必须
在 CI 侧先把两类问题挡掉，不能等运行时沙箱：

  1. 语法结构：块关键字配对（function / if / for / while / do / repeat…until），
     字符串与注释按 Lua 词法正确跳过（否则 `-- os.execute` 注释会误报、
     `"end"` 字符串会破坏配对）；
  2. 禁用库：`os.execute|os.exit|os.remove|os.rename|os.tmpname` / `io.*` /
     `package.loadlib` / `debug.*` / `require` / 动态加载（`load` `loadstring`
     `dofile` `loadfile`）—— 与 N-LANG-004「沙箱红线」逐条对齐。

不做的事（诚实边界）：本脚本不是 Lua 解释器，不做完整语法分析（表达式类型、
运算符优先级等交给 LuaJ 加载期）；运行时指令数 / 内存 / 超时三重上限属沙箱实现，
不在此处伪装成已校验。

退出码 / 用法：
  python3 tools/validate_lua.py [--root PATH]
  python3 tools/validate_lua.py --self-test
"""

from __future__ import annotations

import argparse
import re
import sys
from dataclasses import dataclass
from pathlib import Path

ROOT_DEFAULT = Path(__file__).resolve().parent.parent

# N-LANG-001 §3.1：Lua 只允许落在这三处（插件仓 rules/** 在其本仓 CI 校验）
LUA_DIRS = (
    "core/script/src/main/resources/lua",
    "feature/blueprint",
    "feature/scriptlab",
)

BLOCK_OPENERS = ("function", "if", "for", "while", "repeat")

BANNED_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bos\s*\.\s*(?:execute|exit|remove|rename|tmpname)\b"), "os.* 系统调用（沙箱红线）"),
    (re.compile(r"\bio\s*\."), "io 库（文件系统直通）"),
    (re.compile(r"\bpackage\s*\.\s*loadlib\b"), "package.loadlib（动态库加载）"),
    (re.compile(r"\bdebug\s*\."), "debug 库（可越狱）"),
    (re.compile(r"\brequire\s*[\(\"']"), "require（任意模块加载）"),
    (re.compile(r"\b(?:load|loadstring|dofile|loadfile)\s*\("), "动态代码加载"),
)


class LuaSyntaxError(Exception):
    pass


@dataclass(frozen=True)
class Issue:
    line: int
    message: str


def _blank(segment: str) -> str:
    """把字符串 / 注释段替换为等长空白，保留换行以维持行号。"""
    return "".join("\n" if ch == "\n" else " " for ch in segment)


def tokenize(text: str) -> tuple[list[tuple[str, int]], str]:
    """返回 (标识符 token 流, 去掉字符串与注释后的代码文本)。"""
    tokens: list[tuple[str, int]] = []
    out: list[str] = []
    i = 0
    line = 1
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == "\n":
            out.append("\n")
            line += 1
            i += 1
            continue
        # 长注释 --[[ ... ]] / --[==[ ... ]==]
        if text.startswith("--", i):
            m = re.match(r"--\[(=*)\[", text[i:])
            if m:
                closer = "]" + m.group(1) + "]"
                end = text.find(closer, i + len(m.group(0)))
                if end < 0:
                    raise LuaSyntaxError(f"第 {line} 行长注释未闭合")
                segment = text[i:end + len(closer)]
                out.append(_blank(segment))
                line += segment.count("\n")
                i = end + len(closer)
            else:
                j = text.find("\n", i)
                j = n if j < 0 else j
                out.append(_blank(text[i:j]))
                i = j
            continue
        # 短字符串
        if ch in "\"'":
            j = i + 1
            while True:
                if j >= n:
                    raise LuaSyntaxError(f"第 {line} 行字符串未闭合")
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == ch:
                    j += 1
                    break
                if text[j] == "\n":
                    raise LuaSyntaxError(f"第 {line} 行字符串跨行未闭合")
                j += 1
            segment = text[i:j]
            out.append(_blank(segment))
            line += segment.count("\n")
            i = j
            continue
        # 长字符串 [[ ... ]] / [==[ ... ]==]
        if ch == "[":
            m = re.match(r"\[(=*)\[", text[i:])
            if m:
                closer = "]" + m.group(1) + "]"
                end = text.find(closer, i + len(m.group(0)))
                if end < 0:
                    raise LuaSyntaxError(f"第 {line} 行长字符串未闭合")
                segment = text[i:end + len(closer)]
                out.append(_blank(segment))
                line += segment.count("\n")
                i = end + len(closer)
                continue
        if ch.isalpha() or ch == "_":
            j = i
            while j < n and (text[j].isalnum() or text[j] == "_"):
                j += 1
            word = text[i:j]
            out.append(word)
            tokens.append((word, line))
            i = j
            continue
        if ch.isdigit():
            j = i
            while j < n and (text[j].isalnum() or text[j] in "._"):
                j += 1
            out.append(text[i:j])
            i = j
            continue
        out.append(ch)
        i += 1
    return tokens, "".join(out)


def check_blocks(tokens: list[tuple[str, int]]) -> list[Issue]:
    stack: list[tuple[str, int]] = []
    issues: list[Issue] = []
    for token, line in tokens:
        if token in BLOCK_OPENERS:
            stack.append((token, line))
        elif token == "do":
            # for / while 的 `do` 属于已入栈的块，不再单独压栈
            if stack and stack[-1][0] in ("for", "while"):
                continue
            stack.append(("do", line))
        elif token == "end":
            if not stack:
                issues.append(Issue(line, "多余的 `end`（无对应块）"))
            elif stack[-1][0] == "repeat":
                issues.append(Issue(line, "`repeat` 必须以 `until` 收口，不能用 `end`"))
                stack.pop()
            else:
                stack.pop()
        elif token == "until":
            if not stack or stack[-1][0] != "repeat":
                issues.append(Issue(line, "`until` 没有对应的 `repeat`"))
            else:
                stack.pop()
    for token, line in stack:
        issues.append(Issue(line, f"`{token}` 未闭合（缺 `end`"
                                 + ("/`until`" if token == "repeat" else "") + "）"))
    return issues


def check_banned(code: str) -> list[Issue]:
    issues: list[Issue] = []
    for lineno, line in enumerate(code.splitlines(), 1):
        if not line.strip():
            continue
        for pattern, why in BANNED_PATTERNS:
            m = pattern.search(line)
            if m:
                issues.append(Issue(lineno, f"禁用 API `{m.group(0)}`：{why}"))
    return issues


def check_text(text: str) -> list[Issue]:
    tokens, code = tokenize(text)
    return check_blocks(tokens) + check_banned(code)


def collect_files(root: Path) -> list[Path]:
    files: list[Path] = []
    for rel in LUA_DIRS:
        base = root / rel
        if base.exists():
            files.extend(sorted(base.rglob("*.lua")))
    return files


def self_test() -> int:
    cases: list[tuple[str, bool, str]] = [
        ("local function f(x) if x then return 1 else return 2 end end", True,
         "平衡 function + if"),
        ("for i = 1, 10 do abyss.log(i) end", True, "for…do…end 不重复压栈"),
        ("local n = 0 repeat n = n + 1 until n > 3", True, "repeat…until 配对"),
        ('local s = "end" -- end', True, "字符串与行注释里的 end/关键字不参与配对"),
        ("--[[ os.execute('x') ]] local a = 1", True, "长注释内的禁用 API 不误报"),
        ("local function f() return 1", False, "缺 end"),
        ('os.execute("rm -rf /")', False, "os.execute"),
        ("local f = io.open('x')", False, "io 库"),
        ("local m = require('evil')", False, "require"),
        ("debug.getinfo(1)", False, "debug 库"),
        ("local f = loadstring(payload)", False, "动态加载"),
        ("if x then return 1 end end", False, "多余 end"),
        ("until x", False, "孤立 until"),
    ]
    failed = 0
    for text, expect_ok, note in cases:
        try:
            issues = check_text(text)
        except LuaSyntaxError as exc:
            issues = [Issue(0, f"lex: {exc}")]
        ok = not issues
        if ok != expect_ok:
            failed += 1
            detail = "; ".join(i.message for i in issues) or "无问题"
            print(f"[self-test] ✗ {note}：期望 {'通过' if expect_ok else '报错'}，实际 {detail}")
        else:
            print(f"[self-test] ✓ {note} → {'通过' if ok else '报错'}")
    if failed:
        print(f"[self-test] ✗ {failed} 例不符", file=sys.stderr)
        return 1
    print(f"[self-test] ✓ {len(cases)} 例全部符合预期")
    return 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="N-LANG-004 Lua 策略包静态校验")
    parser.add_argument("--root", default=None, help="仓库根（默认本仓）")
    parser.add_argument("--self-test", action="store_true", help="规则回归自检")
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

    root = Path(args.root).resolve() if args.root else ROOT_DEFAULT
    files = collect_files(root)
    if not files:
        print("[lua] 无 Lua 策略资产（M2 起点：规则包尚未落地）"
              " —— 门禁空跑通过，规则回归由 --self-test 覆盖")
        return 0

    errors: list[str] = []
    for path in files:
        rel = path.relative_to(root).as_posix()
        try:
            issues = check_text(path.read_text(encoding="utf-8"))
        except LuaSyntaxError as exc:
            errors.append(f"{rel}: {exc}")
            continue
        for issue in issues:
            errors.append(f"{rel}:{issue.line} {issue.message}")

    if errors:
        print(f"[lua] ✗ {len(files)} 个 .lua / {len(errors)} 处违规：", file=sys.stderr)
        for e in errors:
            print(f"  · {e}", file=sys.stderr)
        return 1
    print(f"[lua] ✓ {len(files)} 个 .lua：语法结构 + 禁用库静态扫描全部通过")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))