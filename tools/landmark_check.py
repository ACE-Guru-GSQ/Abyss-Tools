#!/usr/bin/env python3
"""N-ENG-011 · 合并静默回退守卫（Landmark Check）。

为什么需要它（事故背景）：
  PR #102（权限中心改造）已合入 main，但 #114 的分支基于 #102 之前的 main，
  合并时把 12 个文件整体带回改造前版本 —— 两边的 PR CI 都是绿的，Git 也不报
  冲突（旧文件"确实不冲突"，只是盖掉了新内容）。功能就这样静默消失，直到
  人工读代码才发现。

做法：
  `tools/landmarks.txt` 把「已合入的功能入口」写成可执行断言
  （文件 + 必须出现的字面量 + 来源）。任何一次合并只要把它们弄丢，CI 立刻红。
  有意删除功能时，必须在同一个 PR 里改清单并写明理由 —— 删除变成显式动作，
  而不是被旧分支顺手抹掉。

用法：
  python3 tools/landmark_check.py             # 校验（CI / local_gate 用）
  python3 tools/landmark_check.py --list      # 列出现有地标
  python3 tools/landmark_check.py --json      # 机读输出
  python3 tools/landmark_check.py --self-test # 自测：坏夹具必须被拒
  python3 tools/landmark_check.py --root DIR  # 指定仓库根（自测/调试）
"""
from __future__ import annotations

import argparse
import json
import sys
import tempfile
from pathlib import Path

LIST_REL = "tools/landmarks.txt"


def parse_list(text: str) -> tuple[list[tuple[str, str, str]], list[str]]:
    """解析清单。行格式：`<path> :: <needle> [:: <来源>]`，`#` 起注释。"""
    entries: list[tuple[str, str, str]] = []
    errors: list[str] = []
    seen: set[tuple[str, str]] = set()
    for no, raw in enumerate(text.splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        parts = [p.strip() for p in line.split("::")]
        if len(parts) < 2 or not parts[0] or not parts[1]:
            errors.append(f"第 {no} 行格式不合法（应为 `<path> :: <needle> [:: 来源]`）：{raw}")
            continue
        path, needle = parts[0], parts[1]
        source = parts[2] if len(parts) > 2 else ""
        if (path, needle) in seen:
            errors.append(f"第 {no} 行重复地标：{path} :: {needle}")
            continue
        seen.add((path, needle))
        entries.append((path, needle, source))
    return entries, errors


def check(root: Path, text: str) -> tuple[bool, list[dict], list[str], int]:
    """纯函数：返回 (通过?, 缺失列表, 清单错误, 地标总数)。"""
    entries, errors = parse_list(text)
    missing: list[dict] = []
    for path, needle, source in entries:
        f = root / path
        if not f.is_file():
            missing.append({"path": path, "needle": needle, "source": source, "why": "文件不存在"})
            continue
        try:
            body = f.read_text(encoding="utf-8")
        except OSError as exc:  # 编码坏 / 权限坏都是 fail-closed
            missing.append({"path": path, "needle": needle, "source": source, "why": f"读取失败：{exc}"})
            continue
        if needle not in body:
            missing.append({"path": path, "needle": needle, "source": source, "why": "字面量缺失"})
    empty = not entries and not errors
    ok = not missing and not errors and not empty
    return ok, missing, errors, len(entries)


def report(ok: bool, missing: list[dict], errors: list[str], total: int) -> None:
    if errors:
        print("✗ 地标清单本身有错（fail-closed）：", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
    if total == 0 and not errors:
        print("✗ 地标清单为空 —— 空清单会让守卫永远通过，拒绝当作成功", file=sys.stderr)
    if missing:
        print(f"✗ 地标丢失 {len(missing)} 处（N-ENG-011）：", file=sys.stderr)
        for m in missing:
            src = f"；来源：{m['source']}" if m["source"] else ""
            print(f"  - {m['path']} 不含 `{m['needle']}`（{m['why']}{src}）", file=sys.stderr)
        print("\n  若这是有意删除：请在同一个 PR 里修改 tools/landmarks.txt 并说明理由；\n"
              "  若并非有意：多半是某个基于旧 main 的分支合并时把文件盖回去了 —— 请重放该功能。",
              file=sys.stderr)
    if ok:
        print(f"✅ landmark-check 通过：{total} 个地标全部在位")


def self_test() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        (root / "a").mkdir()
        (root / "a/x.kt").write_text("fun KeepMe() = 1\n", encoding="utf-8")
        good = "# 注释\n\na/x.kt :: fun KeepMe() :: 自测\n"
        ok, missing, errors, total = check(root, good)
        assert ok and not missing and total == 1, (ok, missing, errors)
        print("[self-test] ✓ 全部在位 → 通过")

        bad = good + "a/x.kt :: fun Gone() :: 自测\na/y.kt :: whatever :: 自测\n"
        ok, missing, errors, _ = check(root, bad)
        assert not ok and len(missing) == 2 and {m["why"] for m in missing} == {"字面量缺失", "文件不存在"}
        print("[self-test] ✓ 字面量缺失 + 文件不存在 → 两条都报，含 why")

        ok, missing, errors, _ = check(root, "a/x.kt :: fun KeepMe()\n")
        assert ok
        print("[self-test] ✓ 省略来源字段合法")

        ok, missing, errors, _ = check(root, "a/x.kt 少了分隔符\n")
        assert not ok and errors, errors
        print("[self-test] ✓ 格式错误 → 拒绝（不静默跳过）")

        ok, missing, errors, total = check(root, "# 只有注释\n\n")
        assert not ok and total == 0
        print("[self-test] ✓ 空清单 → 拒绝（空跑不算通过）")

        ok, missing, errors, _ = check(root, good + "a/x.kt :: fun KeepMe()\n")
        assert not ok and errors
        print("[self-test] ✓ 重复地标 → 拒绝")
    print("== 6/6 自测通过 ==")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="N-ENG-011 合并静默回退守卫")
    ap.add_argument("--root", default=".", help="仓库根目录")
    ap.add_argument("--list", action="store_true", help="列出现有地标")
    ap.add_argument("--json", action="store_true", help="机读输出")
    ap.add_argument("--self-test", action="store_true", help="跑内置自测")
    args = ap.parse_args()

    if args.self_test:
        return self_test()

    root = Path(args.root).resolve()
    list_file = root / LIST_REL
    if not list_file.is_file():
        print(f"✗ 地标清单缺失：{LIST_REL} —— 守卫无法工作，fail-closed 拒绝通过", file=sys.stderr)
        return 1
    entries, errors = parse_list(list_file.read_text(encoding="utf-8"))
    if args.list:
        for path, needle, source in entries:
            print(f"{path} :: {needle}" + (f"  [{source}]" if source else ""))
        return 0 if not errors else 1

    ok, missing, errors, total = check(root, list_file.read_text(encoding="utf-8"))
    if args.json:
        print(json.dumps({"ok": ok, "total": total, "missing": missing, "errors": errors},
                         ensure_ascii=False, indent=2))
    else:
        report(ok, missing, errors, total)
    return 0 if ok else 1


if __name__ == "__main__":
    raise SystemExit(main())