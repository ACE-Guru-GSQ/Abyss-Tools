#!/usr/bin/env python3
"""UI-001 功能文案精简门禁（ui_text_budget）。

扫描 feature/*/src/main 与 core/designsystem/src/main 的 .kt 文件，揪出
「装饰性长文案」字符串字面量并拒绝其入仓：

  违约判据（同时满足）：
    1. 字面量字符数 >= 18（CJK 计 1 字符）；
    2. 字面量包含长文本标点之一：。；——（句号 / 分号 / 破折号 ——
       双字符强调即一个 U+2014）。

  豁免通道（二选一）：
    a. 注释标记：`// keep-text: <理由>` —— 逐行豁免；独占一行的标记对
       后续语句生效；若该行是 `+` 拼接长文案的首行，豁免沿拼接块传播到
       后续段。**非 UI 文案**的原生字符串（AGSL 着色器、正则表达式）不是
       功能文案，同样用 keep-text 写明理由豁免 —— 门禁不猜语义。
    b. 白名单文件 tools/ui_text_budget_whitelist.txt：每行一个
       `<sha256(literal)>  # <类别注释>`，用于不便改行的历史文案。

白名单类别纪律（见 UI-001 规格）：错误 / 授权引导 / 高危确认 / 免责
声明 / 数值单位 / 按钮动作 / 输入 label / 空态一句 / 结果反馈。说明卡
/ 教程段 / helper 长段必须删除，不得入白名单。

词法说明（本轮修复的盲区）：旧实现按行判断，遇到含三引号的行整行跳过，
且块注释剥离器不认识 `//`，于是两种形态能把整段代码变成「不可见区」：

  · `val r = Regex(三引号 + 超长文案 + 三引号)`  —— 含三引号的行整行不扫；
  · `// plugins/**：……`  —— 行注释里的 `/*` 打开块注释态，吞掉后续代码
    （直到下一个 `*/`，没有则吞到文件尾），且吞掉后**行号整体错位**
    （实测报 122、实际 201）。

现改为单一遍词法扫描，不认识/未闭合一律 fail-closed（报人话 + 行号），
绝不让「扫不到」被当成「没问题」。

用法：python3 tools/ui_text_budget.py（违约未豁免时 exit 1）
"""

import hashlib
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
WHITELIST_FILE = Path(__file__).resolve().parent / "ui_text_budget_whitelist.txt"

MIN_CHARS = 18
LONG_TEXT_PUNCT = "。；—"  # 句号 / 分号 / 破折号
KEEP_TEXT_MARKER = "keep-text:"

SCAN_GLOBS = [
    "feature/*/src/main/**/*.kt",
    "core/designsystem/src/main/**/*.kt",
]


class LexError(Exception):
    """词法层面的硬错误：未闭合的字面量 / 注释。"""


def lex(text: str):
    """一遍扫描，产出字面量与注释。

    返回 (literals, comments)：
      literals: [(line_no, literal_text, kind)]，kind ∈ {"str", "raw"}
      comments: [(line_no, comment_text)]
    正确处理：`//` 行注释、`/* ... */` 块注释（可跨行）、`"..."`（含转义）、
    `\"\"\"...\"\"\"` 原始字符串（可跨行）。未闭合 → LexError（不静默吞掉）。
    """
    literals = []
    comments = []
    i, n, line = 0, len(text), 1
    while i < n:
        ch = text[i]

        if ch == "\n":
            line += 1
            i += 1
            continue

        # 行注释：到行尾为止（其内部的 /* 不再有语义）
        if text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            comments.append((line, text[i + 2:j]))
            i = j
            continue

        # 块注释：可跨行；未闭合即报错
        if text.startswith("/*", i):
            j = text.find("*/", i + 2)
            if j < 0:
                raise LexError(f"块注释未闭合（第 {line} 行起的 `/*` 直到文件尾都没有 `*/`）")
            comments.append((line, text[i + 2:j]))
            line += text.count("\n", i, j)
            i = j + 2
            continue

        # 原始字符串：可跨行，内部无反斜杠转义
        if text.startswith('"""', i):
            start_line = line
            j = text.find('"""', i + 3)
            if j < 0:
                raise LexError(f"原始字符串未闭合（第 {start_line} 行起的 `\"\"\"` 直到文件尾都没有闭合）")
            literals.append((start_line, text[i + 3:j], "raw"))
            line += text.count("\n", i, j)
            i = j + 3
            continue

        # 字符字面量：'x' / '\'' / '\\'；单行，内部不算字符串
        if ch == "'":
            start_line = line
            j = i + 1
            while j < n:
                cj = text[j]
                if cj == "\\":
                    j += 2
                    continue
                if cj == "'":
                    j += 1
                    break
                if cj == "\n":
                    raise LexError(f"字符字面量未闭合（第 {start_line} 行起的 `'` 在行尾前没有闭合）")
                j += 1
            else:
                raise LexError(f"字符字面量未闭合（第 {start_line} 行起的 `'` 直到文件尾都没有闭合）")
            i = j
            continue

        # 普通字符串：单行，支持转义
        if ch == '"':
            start_line = line
            buf = []
            j = i + 1
            while j < n:
                cj = text[j]
                if cj == "\\":
                    buf.append(text[j:j + 2])
                    j += 2
                    continue
                if cj == '"':
                    literals.append((start_line, "".join(buf), "str"))
                    j += 1
                    break
                if cj == "\n":
                    raise LexError(f"普通字符串未闭合（第 {start_line} 行起的 `\"` 在行尾前没有闭合）")
                buf.append(cj)
                j += 1
            else:
                raise LexError(f"普通字符串未闭合（第 {start_line} 行起的 `\"` 直到文件尾都没有闭合）")
            i = j
            continue

        i += 1

    return literals, comments


def mask_noncode(text: str) -> str:
    """把注释与字符串/字符字面量整体抹成空格（保留换行），用于括号深度计算。

    只抹「非代码」，行号与长度不变；这样原始字符串里的 GLSL 括号不会污染深度。
    """
    out = []
    i, n = 0, len(text)

    def blank(seg: str) -> str:
        return "".join("\n" if c == "\n" else " " for c in seg)

    while i < n:
        if text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            out.append(blank(text[i:j]))
            i = j
            continue
        if text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n - 2 if j < 0 else j
            out.append(blank(text[i:j + 2]))
            i = j + 2
            continue
        if text.startswith('"""', i):
            j = text.find('"""', i + 3)
            j = n - 3 if j < 0 else j
            out.append(blank(text[i:j + 3]))
            i = j + 3
            continue
        if text[i] == "'":
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == "'":
                    j += 1
                    break
                if text[j] == "\n":
                    break
                j += 1
            out.append(blank(text[i:j]))
            i = j
            continue
        if text[i] == '"':
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == '"':
                    j += 1
                    break
                if text[j] == "\n":
                    break
                j += 1
            out.append(blank(text[i:j]))
            i = j
            continue
        out.append(text[i])
        i += 1
    return "".join(out)


def paren_delta(code: str) -> int:
    """一行代码的圆括号深度增量（字符串字面量内不计）。"""
    delta = 0
    in_string = False
    in_char = False
    i, n = 0, len(code)
    while i < n:
        c = code[i]
        if in_char:
            if c == "\\":
                i += 2
                continue
            if c == "'":
                in_char = False
            i += 1
            continue
        if in_string:
            if c == "\\":
                i += 2
                continue
            if c == '"':
                in_string = False
        else:
            if c == "'":
                in_char = True
            elif c == '"':
                in_string = True
            elif c == "(":
                delta += 1
            elif c == ")":
                delta -= 1
        i += 1
    return delta


def load_whitelist(path: Path) -> dict:
    """解析白名单：{sha256hex: 注释}。"""
    entries = {}
    if not path.exists():
        return entries
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split("#", 1)
        digest = parts[0].strip()
        note = parts[1].strip() if len(parts) > 1 else ""
        if digest:
            entries[digest] = note
    return entries


def is_violation(literal: str) -> bool:
    if len(literal) < MIN_CHARS:
        return False
    return any(ch in literal for ch in LONG_TEXT_PUNCT)


def scan_file(path: Path):
    """返回 findings = [(line_no, literal, exempt)]；词法错误抛 LexError。"""
    text = path.read_text(encoding="utf-8", errors="replace")
    literals, comments = lex(text)

    literals_by_line: dict[int, list[str]] = {}
    for ln, lit, _kind in literals:
        literals_by_line.setdefault(ln, []).append(lit)

    keep_lines = {ln for ln, body in comments if KEEP_TEXT_MARKER in body}

    raw_lines = text.split("\n")
    masked_lines = mask_noncode(text).split("\n")

    findings = []
    pool = 0  # 括号深度
    keep_active = False
    active_depth = 0
    for idx, line in enumerate(raw_lines, start=1):
        masked = masked_lines[idx - 1] if idx - 1 < len(masked_lines) else ""
        lits = literals_by_line.get(idx, [])
        has_keep = idx in keep_lines
        delta = paren_delta(masked)

        if not lits:
            # keep-text 独占一行：激活豁免，作用于后续字面量语句（旧语义，必须保留）
            if has_keep:
                keep_active = True
                active_depth = pool
            pool += delta
            if pool < active_depth:
                keep_active = False
            continue

        exempt = keep_active or has_keep
        if has_keep and not keep_active:
            active_depth = pool

        for lit in lits:
            findings.append((idx, lit, exempt))

        stripped = masked.rstrip()
        pool += delta
        if exempt and (stripped.endswith("+") or pool > active_depth):
            keep_active = True
        else:
            keep_active = False

    return findings, None


def self_test() -> int:
    """门禁自身回归自检（--self-test）：一组「必须被拒」的坏输入夹具。

    关键回归（旧实现按行扫描会把整段代码变成「不可见区」）：
      · 三引号致盲：raw 串里的长文案旧实现整行跳过 → 必须被检出，行号=起始行；
      · 注释吞行：行注释里的 `/*` 旧实现会打开块注释态吞掉后续代码且行号错位 →
        必须只当行注释处理，违约行号准确；
      · 未闭合的块注释 / 原始字符串 → 必须 LexError（fail-closed，不静默吞掉）。

    断言两件事：确实报错 + 行号正确。
    """
    import tempfile

    failed = 0

    def check(desc: str, ok: bool, detail: str = "") -> None:
        nonlocal failed
        if ok:
            print(f"[self-test] ✓ {desc}")
        else:
            failed += 1
            print(f"[self-test] ✗ {desc} {detail}", file=sys.stderr)

    def violations_of(text: str) -> list[int]:
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "Sample.kt"
            p.write_text(text, encoding="utf-8")
            findings, _ = scan_file(p)
            return sorted(ln for ln, lit, ex in findings if not ex and is_violation(lit))

    def raises_lexerror(text: str) -> bool:
        with tempfile.TemporaryDirectory() as td:
            p = Path(td) / "Sample.kt"
            p.write_text(text, encoding="utf-8")
            try:
                scan_file(p)
            except LexError:
                return True
            return False

    # 夹具 1：三引号致盲 —— raw 串含长文案，必须报且行号=起始行（第 2 行）
    triple = 'val a = 1\nval r = Regex("""\n  这是一段超长的说明性文案，含标点符号，必须被检出。\n""")\n'
    check(
        "三引号原始字符串内的长文案必须被检出（第 2 行）",
        violations_of(triple) == [2],
        f"→ {violations_of(triple)}",
    )

    # 夹具 2：注释吞行 —— 行注释里的 /* 不得打开块注释态，违约须报第 3 行
    swallow = (
        '// plugins/**：占位说明\n'
        'val a = 1\n'
        'val msg = "这是一段超长的说明性文案，含标点，必须被检出。"\n'
    )
    check(
        "行注释里的 /* 不得吞掉后续代码（违约应报第 3 行）",
        violations_of(swallow) == [3],
        f"→ {violations_of(swallow)}",
    )

    # 夹具 3 / 4：未闭合 → LexError（fail-closed）
    check("未闭合块注释必须 LexError", raises_lexerror('val a = 1\n/* 永不闭合\n'))
    check("未闭合原始字符串必须 LexError", raises_lexerror('val r = """\n永不闭合\n'))

    # 反例：keep-text 独占一行须豁免后续字面量（不许误报）
    exempt = '// keep-text: 非 UI 文案（示例）\nval s = "这是一段超长的说明性文案，含标点。"\n'
    check(
        "keep-text 独占一行须豁免后续字面量",
        violations_of(exempt) == [],
        f"→ {violations_of(exempt)}",
    )

    if failed:
        print(f"[self-test] ✗ {failed} 例不符 —— ui_text_budget 门禁回归失败", file=sys.stderr)
        return 1
    print("[self-test] ✓ ui_text_budget 全部夹具符合预期")
    return 0


def main() -> int:
    # ── 可选：门禁自身回归自检（python3 tools/ui_text_budget.py --self-test）
    if "--self-test" in sys.argv:
        return self_test()
    whitelist = load_whitelist(WHITELIST_FILE)
    files = []
    for pattern in SCAN_GLOBS:
        files.extend(sorted(REPO_ROOT.glob(pattern)))
    if not files:
        print("ui_text_budget: 未找到扫描目标（目录结构漂移？）", file=sys.stderr)
        return 2

    violations = []
    for path in files:
        rel = path.relative_to(REPO_ROOT)
        try:
            findings, _ = scan_file(path)
        except LexError as e:
            print(f"::error file={rel}::ui_text_budget 无法解析：{e}", file=sys.stderr)
            print(f"ui_text_budget: {rel}: {e}", file=sys.stderr)
            print("（fail-closed：词法不确定时不放行，先修好字面量/注释闭合）", file=sys.stderr)
            return 1
        for lineno, literal, keep_text in findings:
            if not is_violation(literal):
                continue
            if keep_text:
                continue
            digest = hashlib.sha256(literal.encode("utf-8")).hexdigest()
            if digest in whitelist:
                continue
            violations.append((str(rel), lineno, literal, digest))

    if violations:
        print(f"UI-001 文案预算违约 {len(violations)} 处（删除文案，或仅错误/授权/"
              "高危确认/免责声明类加 keep-text 注释）：")
        for rel, lineno, literal, digest in violations:
            preview = literal[:40] + ("…" if len(literal) > 40 else "")
            print(f"  {rel}:{lineno}  {preview}")
        print("提示：装饰性长段必须删除；白名单只收 错误/授权引导/高危确认/免责"
              "声明/数值单位/按钮动作/输入label/空态一句/结果反馈。")
        print("哈希（如需入白名单：sha256 + 理由）：")
        for rel, lineno, literal, digest in violations:
            print(f"  {digest}  # {rel}:{lineno}")
        return 1

    print(f"UI-001 文案预算通过：{len(files)} 个文件扫描，0 处未豁免长文案。")
    return 0


if __name__ == "__main__":
    sys.exit(main())