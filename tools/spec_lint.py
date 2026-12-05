#!/usr/bin/env python3
"""
N-ENG-008 Spec-Lint 轻量校验（M1）。

本脚本实际校验的三项（其余 FR 不在本脚本职责内，见文末「职责边界」）：
  1. SPEC-INDEX.md 中每个规格编号对应的 .md 文件必须存在；
  2. docs/abyss-specs/ 下每个 .md 文件必须能在 SPEC-INDEX.md 找到登记（孤儿检测）；
  3. 规格文件头部必须包含「规格编号」「当前状态」「优先级 / 里程碑」三个
     元信息表字段（`| 字段 |` 形态），且文件名前缀编号须在正文以 `编号`
     形式登记。

职责边界（避免「文档说做了、代码没做」）：
  - FR-001（PR 描述必须关联 spec 编号）属 PR 侧门禁，不在本脚本；本脚本
    无 PR 上下文，硬塞会变成永远通过的空检查。落地载体是 PR 模板 + 评审。
  - FR-002 的「编号唯一」由本脚本的重复编号检测承担；「必填章节 / FR↔AC
    覆盖 / ToolCatalog↔plugins.json 一致性」尚未实现，属待办而非已实现。
  - FR-005（SPEC-INDEX 自动重生成）由维护者脚本负责，本脚本只做校验。

不通过时返回 1，CI 阻断。
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC_DIR = ROOT / "docs" / "abyss-specs"
INDEX = SPEC_DIR / "SPEC-INDEX.md"

# SRV（服务器插件，Linux 插件解耦套件 v1.3+）与既有前缀同列 —— 漏列即孤儿误报。
SPEC_ID_RE = re.compile(r"`((?:SRS|ARC|CORE|UPD|PLG|SHL|SDK|INS|FEAT|HUB|N-[A-Z]+|SEC|DC|QA|ADR|LIN|APP|ENG|PLAN|SRV|RM)-\d{3})`")
# 文件名前缀里的编号（SRS-106-….md / N-DO-001-….md）—— 比正文首个反引号编号更可靠：
# 裁定型规格常在标题前先引用别的编号（如 ARC-104 开头引用 SRS-106）。
SPEC_ID_FROM_NAME_RE = re.compile(r"^((?:N-[A-Z]+|[A-Z]+)-\d{3})")


def load_registered_ids() -> set[str]:
    text = INDEX.read_text(encoding="utf-8")
    return set(SPEC_ID_RE.findall(text))


def scan_spec_files() -> tuple[dict[str, Path], list[tuple[str, list[Path]]]]:
    """扫描规格文件。

    返回 (文件映射, 重复编号清单)。文件 → 编号映射优先取文件名前缀编号，
    文件名无编号（README 等）才退回正文首个编号（且只在编号未被认领时认领，
    绝不覆盖权威映射）。
    """
    claims: dict[str, list[Path]] = {}
    unnamed: list[Path] = []
    # 第一遍：文件名带编号的规格（权威映射）
    for md in SPEC_DIR.rglob("*.md"):
        if md.name in ("SPEC-INDEX.md",):
            continue
        m = SPEC_ID_FROM_NAME_RE.match(md.stem)
        if m:
            claims.setdefault(m.group(1), []).append(md)
        else:
            unnamed.append(md)
    # 第二遍：文件名无编号（README / 总览）只在编号未被占用时认领，绝不覆盖权威映射
    for md in unnamed:
        m = SPEC_ID_RE.search(md.read_text(encoding="utf-8"))
        if m and m.group(1) not in claims:
            claims.setdefault(m.group(1), []).append(md)
    mapping = {sid: paths[0] for sid, paths in claims.items()}
    duplicates = sorted((sid, paths) for sid, paths in claims.items() if len(paths) > 1)
    return mapping, duplicates


def lint_spec_file(path: Path) -> list[str]:
    errors: list[str] = []
    text = path.read_text(encoding="utf-8")
    # 截取第一个二级标题前的内容作为元信息头；如果文件没有 "## " 就用前 800 字
    header_cut = text.split("## ", 1)[0] if "## " in text else text[:800]
    for field in ("规格编号", "当前状态", "优先级 / 里程碑"):
        if not re.search(rf"\|\s*{re.escape(field)}\s*\|", header_cut):
            errors.append(f"  · 缺失头部字段 `{field}`")
    # 文件名带编号时：正文必须以反引号形式登记自己的编号（允许先引用别的编号）；
    # 文件名无编号时（README / 总览）：正文首个编号即视为该文件的编号，无一致性要求。
    m2 = SPEC_ID_FROM_NAME_RE.match(path.stem)
    id_from_name = m2.group(1) if m2 else None
    if id_from_name and not re.search(rf"`{re.escape(id_from_name)}`", text):
        errors.append(f"  · 文件名 ID `{id_from_name}` 未在正文以 `编号` 形式登记")
    return errors


def main() -> int:
    if not INDEX.exists():
        print("::error::找不到 SPEC-INDEX.md", file=sys.stderr)
        return 2
    registered = load_registered_ids()
    files, duplicates = scan_spec_files()

    errors: list[str] = []

    # 0. 编号唯一（N-ENG-008 FR-002：编号唯一；重复编号会让「缺失 / 孤儿」
    #    判定同时失真 —— 一个编号两份文件时，孤儿检测与缺失检测都看不见问题）
    for sid, paths in duplicates:
        joined = " / ".join(str(p.relative_to(ROOT)) for p in paths)
        errors.append(f"  · 规格编号 {sid} 重复登记于 {len(paths)} 个文件：{joined}")

    # 1. 注册但缺失文件
    for sid in sorted(registered):
        if sid not in files:
            errors.append(f"  · SPEC-INDEX 登记 {sid} 但未找到对应 .md 文件")

    # 2. 孤儿文件
    for sid, p in sorted(files.items()):
        if sid not in registered:
            errors.append(f"  · 孤儿规格 {sid}（{p.relative_to(ROOT)}）未在 SPEC-INDEX 登记")

    # 3. 头字段
    for sid, p in sorted(files.items()):
        fe = lint_spec_file(p)
        errors.extend(fe)

    if errors:
        print("::error::spec-lint 发现以下问题：", file=sys.stderr)
        for e in errors:
            print(e, file=sys.stderr)
        return 1
    print(f"✅ spec-lint 通过：{len(registered)} 个已登记规格 / {len(files)} 个文件，编号唯一，头字段齐全，无孤儿")
    return 0


if __name__ == "__main__":
    sys.exit(main())
