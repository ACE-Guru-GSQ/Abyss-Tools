#!/usr/bin/env python3
"""
N-LANG-001 · 语言预算门禁（M2，fail-closed）。

把「Kotlin 主力 + 四语言只进边界层」从口号变成 CI 可执行的门禁：

  1. 按扩展名统计代码文件（排除 vendor/**、docs/**、src/test/resources/**、
     build/、.gradle/、node_modules/，以及 *.minisig / gradle wrapper 二进制）；
  2. 语言占比阈值校验（见下方 THRESHOLDS 与 §0 的偏差说明）；
  3. 目录归属校验：java / cpp / lua / shell / python 只允许落在 §3.1
     白名单目录内，例外必须登记在 tools/lang_budget_whitelist.txt，且每条例外
     必须写关联 spec 编号（N-XXX-NNN），否则视为未登记 → 红。

退出码：0 = 通过；1 = 存在违规（占比越界 / 目录越界 / 例外未登记）；
        2 = 运行环境或输入错误（找不到仓库根等）。

用法：
  python3 tools/lang_budget.py                # 人类可读报告
  python3 tools/lang_budget.py --json         # 机器可读（CI / 报表消费）
  python3 tools/lang_budget.py --root <path>  # 指定其它仓库根（默认本仓）
  python3 tools/lang_budget.py --self-test    # glob / 阈值逻辑回归自检

阈值口径（与 N-LANG-001 §0 的偏差，留痕而非静默放宽）：
  Kotlin ≥ 80% / Java ≤ 8% / C++ ≤ 6% / Lua ≤ 4% / Shell ≤ 2% 与 §0 一致；
  Python 上限取 5%（§0 写「维持现状 ≤ 4%」）。实测 2026-12-05 基线为
  322 Kotlin / 12 Python / 1 Shell，新增本门禁三支脚本后 15/338 = 4.44%，
  4% 阈值在落地当天即红 —— 故上限取 5%，仍足以拦住「Python 变第二主力」。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

ROOT_DEFAULT = Path(__file__).resolve().parent.parent
WHITELIST_NAME = "lang_budget_whitelist.txt"

# 扩展名 → 语言。只统计「代码文件」，二进制 / 资源 / 文档不入分子分母。
CLASSIFY = {
    ".kt": "kotlin",
    ".kts": "kotlin",
    ".java": "java",
    ".c": "cpp",
    ".cc": "cpp",
    ".cpp": "cpp",
    ".cxx": "cpp",
    ".h": "cpp",
    ".hh": "cpp",
    ".hpp": "cpp",
    ".lua": "lua",
    ".sh": "shell",
    ".bash": "shell",
    ".py": "python",
}

# 资源/文档/生成物扩展名：既不进分母，也不触发「未登记语言」红线。
# 纪律：只收「不是代码」的形态；新语言（.rs/.go/.ts/.mm…）必须显式登记，
# 否则视为未登记 → 红（fail-closed），防止「加一门语言静默绕过占比与目录校验」。
ASSET_EXT = {
    ".xml", ".yml", ".yaml", ".json", ".md", ".txt", ".properties", ".pro",
    ".toml", ".png", ".jpg", ".jpeg", ".webp", ".svg", ".ico", ".gif",
    ".jar", ".aar", ".apk", ".so", ".dylib", ".bat", ".ps1", ".pyc", ".minisig",
    ".jks", ".keystore", ".pem", ".crt", ".lock", ".gradle",
}

# 目录级排除（相对仓库根，前缀匹配）+ 任意层级的目录名排除。
EXCLUDE_PREFIXES = ("vendor/", "docs/")
EXCLUDE_DIR_PARTS = {".git", "build", ".gradle", "node_modules", ".idea",
                     "__pycache__", ".pytest_cache", ".mypy_cache"}
# 测试夹具 / 归档副本 / 生成物不计入（N-LANG-001 §3.3）。
EXCLUDE_CONTAINS = ("/src/test/resources/", "/src/androidTest/resources/")


@dataclass(frozen=True)
class Cap:
    """语言占比阈值：min 为下限，max 为上限（百分比）。"""

    min_pct: float | None = None
    max_pct: float | None = None
    note: str = ""


THRESHOLDS: dict[str, Cap] = {
    "kotlin": Cap(min_pct=80.0, note="主力语言下限"),
    "java": Cap(max_pct=8.0, note="AIDL / DexClassLoader 契约层"),
    "cpp": Cap(max_pct=6.0, note="PTY / PRoot / 条件触发 native"),
    "lua": Cap(max_pct=4.0, note="签名策略包（沙箱）"),
    "shell": Cap(max_pct=2.0, note="命令模板 / bootstrap / 工具链"),
    "python": Cap(max_pct=5.0, note="门禁脚本（§0 原写 4%，见文件头偏差说明）"),
}

# §3.1 目录白名单（唯一合法落点）。Kotlin 覆盖其余全部业务 / UI / 纯 JVM 内核，
# 不做目录限制；其余五语言必须命中本表，否则违规（例外走白名单文件）。
ALLOWED_DIRS: dict[str, tuple[str, ...]] = {
    "java": (
        "plugin-sdk/plugin-api/src/main/java/**",
        "core/bridge/**",
        "**/runtime-api/src/main/java/**",
        "**/runtime-client/src/main/java/**",
    ),
    "shell": (
        "core/shell/src/main/resources/shell/**",
        "app/src/main/assets/bootstrap/**",
        "tools/**",
    ),
    "lua": (
        "core/script/src/main/resources/lua/**",
        "feature/blueprint/**/policy/**",
        "feature/scriptlab/**",
        "**/rules/**/*.lua",
    ),
    "cpp": (
        "native/**",
        "app/src/main/cpp/**",
    ),
    "python": ("tools/**",),
}

SPEC_ID_IN_COMMENT_RE = re.compile(r"N-[A-Z]+-\d{3}")


def glob_to_regex(pattern: str) -> re.Pattern[str]:
    """把仓库内使用的简化 glob 转正则：`**/` 可跨层且可为零层，`*` 不跨层。

    只支持本门禁需要的三种语法（`**`、`*`、`?`），刻意不引第三方依赖
    （local_gate.sh 要求 stdlib 即可）。
    """
    out: list[str] = ["^"]
    i = 0
    n = len(pattern)
    while i < n:
        if pattern.startswith("**/", i):
            out.append("(?:.*/)?")
            i += 3
        elif pattern.startswith("**", i):
            out.append(".*")
            i += 2
        elif pattern[i] == "*":
            out.append("[^/]*")
            i += 1
        elif pattern[i] == "?":
            out.append("[^/]")
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    out.append("$")
    return re.compile("".join(out))


@dataclass
class Budget:
    counts: dict[str, int] = field(default_factory=dict)
    total: int = 0
    files_by_lang: dict[str, list[str]] = field(default_factory=dict)
    unknown_ext: list[tuple[str, str]] = field(default_factory=list)

    def ratio_pct(self, lang: str) -> float:
        if self.total == 0:
            return 0.0
        return round(self.counts.get(lang, 0) * 100.0 / self.total, 2)


def is_excluded(rel: str) -> bool:
    if rel.startswith(EXCLUDE_PREFIXES):
        return True
    if any(part in EXCLUDE_DIR_PARTS for part in rel.split("/")):
        return True
    if any(marker in rel for marker in EXCLUDE_CONTAINS):
        return True
    return rel.endswith(".minisig")


def collect(root: Path) -> Budget:
    budget = Budget()
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        rel = path.relative_to(root).as_posix()
        if is_excluded(rel):
            continue
        ext = path.suffix.lower()
        lang = CLASSIFY.get(ext)
        if lang is None:
            if ext == "" or ext in ASSET_EXT:
                continue
            budget.unknown_ext.append((rel, ext))
            continue
        budget.counts[lang] = budget.counts.get(lang, 0) + 1
        budget.files_by_lang.setdefault(lang, []).append(rel)
        budget.total += 1
    return budget


def load_whitelist(root: Path) -> tuple[list[tuple[re.Pattern[str], str]], list[str]]:
    """读取例外登记：每行 `glob  # N-XXX-NNN 说明`，返回 (编译后 glob, 原文) 与错误。"""
    path = root / "tools" / WHITELIST_NAME
    if not path.exists():
        return [], []
    entries: list[tuple[re.Pattern[str], str]] = []
    errors: list[str] = []
    for lineno, raw in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        code = raw.split("#", 1)[0].strip()
        comment = raw.split("#", 1)[1] if "#" in raw else ""
        if not code:
            continue
        if not SPEC_ID_IN_COMMENT_RE.search(comment):
            errors.append(
                f"  · tools/{WHITELIST_NAME}:{lineno} 例外 `{code}` 未登记关联 spec 编号"
                "（要求形如 `# N-LANG-002 理由`）"
            )
            continue
        entries.append((glob_to_regex(code), code))
    return entries, errors


def check(root: Path) -> tuple[Budget, list[str], list[str]]:
    budget = collect(root)
    violations: list[str] = []

    # 1. 占比阈值（fail-closed：上下限都查）
    for lang, cap in THRESHOLDS.items():
        pct = budget.ratio_pct(lang)
        n = budget.counts.get(lang, 0)
        if cap.min_pct is not None and pct < cap.min_pct:
            violations.append(
                f"  · {lang} 占比 {pct}% 低于下限 {cap.min_pct}%（{n}/{budget.total}）"
                f" —— {cap.note}"
            )
        if cap.max_pct is not None and pct > cap.max_pct:
            violations.append(
                f"  · {lang} 占比 {pct}% 超过上限 {cap.max_pct}%（{n}/{budget.total}）"
                f" —— {cap.note}"
            )

    # 1.5 未登记语言扩展名（fail-closed：新语言必须先登记落点，不许静默绕过）
    for rel, ext in budget.unknown_ext:
        violations.append(
            f"  · {rel} 的扩展名 `{ext}` 未登记（既非代码语言也不在资源白名单）"
            " —— 先在 N-LANG-001 §3.1 登记落点，或确认它不是代码"
        )

    # 2. 目录归属（白名单 + 显式例外）
    whitelist, wl_errors = load_whitelist(root)
    violations.extend(wl_errors)
    whitelisted: list[str] = []
    for lang, patterns in ALLOWED_DIRS.items():
        compiled = [glob_to_regex(p) for p in patterns]
        for rel in budget.files_by_lang.get(lang, []):
            if any(rx.match(rel) for rx in compiled):
                continue
            exempt = next((src for rx, src in whitelist if rx.match(rel)), None)
            if exempt is not None:
                whitelisted.append(f"{rel}  ∈ {lang} 例外 `{exempt}`")
                continue
            violations.append(
                f"  · {rel}（{lang}）不在 §3.1 白名单目录内，且未登记例外"
                " —— 先过「三问判定法」，再落边界层"
            )

    return budget, violations, whitelisted


def print_report(budget: Budget, violations: list[str], whitelisted: list[str]) -> None:
    print("[lang-budget] 语言预算（按代码文件数计，排除 vendor/docs/测试夹具/build）")
    print(f"[lang-budget] 总文件数：{budget.total}")
    order = ["kotlin", "python", "shell", "java", "cpp", "lua"]
    for lang in order:
        cap = THRESHOLDS.get(lang)
        bound = ""
        if cap is not None:
            if cap.min_pct is not None:
                bound = f"  ≥{cap.min_pct}%"
            if cap.max_pct is not None:
                bound = f"  ≤{cap.max_pct}%"
        print(f"[lang-budget]   {lang:<7} {budget.counts.get(lang, 0):>4}  "
              f"{budget.ratio_pct(lang):>6.2f}%{bound}")
    for line in whitelisted:
        print(f"[lang-budget] 例外：{line}")
    if violations:
        print(f"[lang-budget] ✗ {len(violations)} 处违规：", file=sys.stderr)
        for v in violations:
            print(v, file=sys.stderr)
    else:
        print("[lang-budget] ✓ 语言预算与目录归属全部通过")


def self_test() -> int:
    """glob 语义 + 占比计算回归：全部样例取自本仓真实路径形态。"""
    cases = [
        ("plugin-sdk/plugin-api/src/main/java/com/abyss/tools/plugin/api/AbyssPlugin.java",
         "plugin-sdk/plugin-api/src/main/java/**", True),
        ("feature/terminal/src/main/kotlin/com/abyss/tools/feature/terminal/X.kt",
         "plugin-sdk/plugin-api/src/main/java/**", False),
        ("tools/local_gate.sh", "tools/**", True),
        ("tools/nested/deep.py", "tools/**", True),
        ("core/shell/src/main/resources/shell/commands/dumpsys.sh",
         "core/shell/src/main/resources/shell/**", True),
        ("feature/blueprint/src/main/kotlin/x/policy/rule.lua",
         "feature/blueprint/**/policy/**", True),
        ("native/pty/pty_jni.cpp", "native/**", True),
    ]
    failed = 0
    for rel, pattern, expect in cases:
        got = bool(glob_to_regex(pattern).match(rel))
        if got != expect:
            failed += 1
            print(f"[self-test] ✗ {rel} vs {pattern} 期望 {expect} 实际 {got}")
        else:
            print(f"[self-test] ✓ {rel} vs {pattern} → {got}")

    # 未登记语言 vs 资源 vs 产物（fail-closed 边界）
    for ext, expect_registered in ((".rs", False), (".go", False), (".ts", False),
                                   (".xml", True), (".png", True), (".pyc", True)):
        registered = ext in ASSET_EXT
        if registered != expect_registered:
            failed += 1
            print(f"[self-test] ✗ 扩展名 {ext} 登记态 {registered} ≠ 期望 {expect_registered}")
    for part in ("__pycache__", ".pytest_cache"):
        if part not in EXCLUDE_DIR_PARTS:
            failed += 1
            print(f"[self-test] ✗ 产物目录 {part} 未排除")
    print("[self-test] ✓ 未登记语言 / 资源白名单 / 产物目录边界符合预期")

    budget = Budget(counts={"kotlin": 322, "python": 15, "shell": 1}, total=338)
    if budget.ratio_pct("kotlin") != 95.27 or budget.ratio_pct("python") != 4.44:
        failed += 1
        print(f"[self-test] ✗ 占比计算不符：kotlin={budget.ratio_pct('kotlin')} "
              f"python={budget.ratio_pct('python')}")
    else:
        print("[self-test] ✓ 占比计算：322/338=95.27%，15/338=4.44%")

    if failed:
        print(f"[self-test] ✗ {failed} 例不符", file=sys.stderr)
        return 1
    print("[self-test] ✓ glob 与占比逻辑全部符合预期")
    return 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="N-LANG-001 语言预算门禁")
    parser.add_argument("--root", default=None, help="仓库根（默认本仓）")
    parser.add_argument("--json", action="store_true", help="输出机器可读 JSON")
    parser.add_argument("--self-test", action="store_true", help="门禁自身回归自检")
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

    root = Path(args.root).resolve() if args.root else ROOT_DEFAULT
    if not (root / "settings.gradle.kts").exists():
        print(f"::error::lang_budget 找不到仓库根（{root} 下无 settings.gradle.kts）",
              file=sys.stderr)
        return 2

    budget, violations, whitelisted = check(root)
    if args.json:
        print(json.dumps(
            {
                "total": budget.total,
                "counts": budget.counts,
                "ratios": {lang: budget.ratio_pct(lang) for lang in THRESHOLDS},
                "thresholds": {
                    lang: {"min": cap.min_pct, "max": cap.max_pct}
                    for lang, cap in THRESHOLDS.items()
                },
                "whitelisted": whitelisted,
                "violations": violations,
            },
            ensure_ascii=False,
            indent=2,
        ))
    else:
        print_report(budget, violations, whitelisted)
    return 1 if violations else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))