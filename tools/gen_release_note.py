#!/usr/bin/env python3
"""
N-ENG-010 发布说明自动生成（issue #116 结构性收口）。

根因：auto-release.yml 在缺 docs/release-notes/vX.md 时只发「结构化回退 notes」
（只进 Release 体，不落文件）—— 于是自动发布的版本天然没有说明文件，缺口随每次
发布继续扩大（对账：88 tag / 85 Release / 42 说明，49 个版本缺说明）。

机制：发布前若缺说明文件，就从提交历史抽要点**就地补一份**，并入本次版本推进
提交 —— 缺口不再扩大。同一工具可用 --version 指定旧版本 + --subjects 喂入该区间
提交来回填历史。

绝不出坏文件（与 N-ENG-010 门禁闭环）：
  1. 过滤 GitHub 自动合并消息（Merge pull request #N … / Merge branch … / auto-merge）；
  2. 过滤版本推进机器人提交（chore(release): / bump v…）与占位符（TODO/TBD/待补充…）；
  3. 含 breaking 关键词的提交提升到首条要点（门禁要求 breaking 必须放首位）；
  4. 要点不足 3 条时以「结构性要点」补齐（门禁要求 ≥ 3）；
  5. 产出后直接调用 validate_release_notes.validate() 自校验 —— 不合格拒写（fail-closed）。

用法：
  git log --pretty=format:%s -n 50 | python3 tools/gen_release_note.py \
      --version 0.11.22 --version-code 96 --out docs/release-notes/v0.11.22.md
  python3 tools/gen_release_note.py --self-test
"""
from __future__ import annotations

import argparse
import contextlib
import io
import re
import sys
from pathlib import Path

# 与发布侧发布说明门禁同源（publish_release.py 亦 `import validate_release_notes`）
sys.path.insert(0, str(Path(__file__).resolve().parent))
import validate_release_notes as notes_gate  # noqa: E402  N-ENG-010 同一门禁

MIN_BULLETS = 3
MAX_BULLETS = 12
SUBJECT_MAX = 200

# 结构性要点：去噪后要点不足 3 条时的诚实补位。内容描述发布流水线本身，
# 不含占位符、不含合并消息 —— 可通过 N-ENG-010。顺序固定，便于回填可比对。
STRUCTURAL_BULLETS = (
    "- 本版随主干合并自动发布：变更要点由提交历史抽取（tools/gen_release_note.py）",
    "- 通道 stable · 清单 detached 签名（N-SEC-001）· APK 发布者指纹门禁（fail-closed）",
    "- 变更明细见主仓提交历史与 CHANGELOG；本说明为缺说明版本的结构性补位",
)


def _normalize(subject: str) -> str:
    return re.sub(r"\s+", " ", subject).strip()[:SUBJECT_MAX]


def _is_noise(subject: str) -> bool:
    """合并消息 / 版本机器人标题 / 占位符 —— 任一命中即丢弃。"""
    for pat in (
        *notes_gate.MERGE_NOISE_PATTERNS,
        *notes_gate.PR_TITLE_PATTERNS,
        *notes_gate.PLACEHOLDER_PATTERNS,
    ):
        if pat.search(subject):
            return True
    return False


def _has_breaking(subject: str) -> bool:
    low = subject.lower()
    return any(k.lower() in low for k in notes_gate.BREAKING_KEYWORDS)


def candidates(subjects: list[str], head_message: str) -> list[str]:
    """从提交主题（+ 合并提交正文首行）抽去噪要点，去重、保序。"""
    out: list[str] = []
    seen: set[str] = set()

    def offer(raw: str) -> None:
        s = _normalize(raw)
        if not s or s in seen or _is_noise(s):
            return
        seen.add(s)
        out.append(s)

    for s in subjects:
        offer(s)
    # 合并提交首行是「Merge …」，正文首行才是 PR 主题 —— 只取第一个非合并消息行
    if head_message:
        for line in head_message.splitlines():
            line = line.strip()
            if line and not any(p.search(line) for p in notes_gate.MERGE_NOISE_PATTERNS):
                offer(line)
                break
    return out


def bullets_for(subjects: list[str], head_message: str) -> list[str]:
    """产出保证 ≥ MIN_BULLETS 条的要点列表；breaking 提交提升到首位。"""
    cands = candidates(subjects, head_message)
    # 稳定排序：含 breaking 关键词的排前（门禁要求 breaking 出现在首条要点）
    cands.sort(key=lambda s: 0 if _has_breaking(s) else 1)
    bullets = [f"- {c}" for c in cands[:MAX_BULLETS]]
    pad = 0
    while len(bullets) < MIN_BULLETS:
        bullets.append(STRUCTURAL_BULLETS[pad])
        pad += 1
    return bullets


def render(version: str, version_code: str, bullets: list[str]) -> str:
    body = "\n".join(bullets)
    return (
        f"# v{version} 发布要点\n"
        f"\n"
        f"本文件由 tools/gen_release_note.py 自动生成（v{version} / versionCode "
        f"{version_code}）；要点取自本版提交历史。\n"
        f"\n"
        f"{body}\n"
    )


def bullet_count(text: str) -> int:
    return sum(1 for line in text.splitlines() if line.lstrip().startswith("- "))


def gate_accepts(text: str, version: str) -> tuple[bool, str]:
    """用发布侧同一门禁自校验；返回 (是否合格, 门禁输出)。"""
    buf = io.StringIO()
    try:
        with contextlib.redirect_stdout(buf), contextlib.redirect_stderr(buf):
            notes_gate.validate(text, version)
        return True, buf.getvalue()
    except SystemExit as e:
        return False, buf.getvalue() if not isinstance(e.code, str) else e.code
    except Exception as e:  # 门禁自身异常也按不合格处理（拒写）
        return False, f"gate exception: {e}"


def generate(version: str, version_code: str, subjects: list[str], head_message: str) -> str:
    return render(version, version_code, bullets_for(subjects, head_message))


def _check(desc: str, ok: bool, detail: str = "") -> int:
    if ok:
        print(f"[self-test] ✓ {desc}")
        return 0
    print(f"[self-test] ✗ {desc} {detail}", file=sys.stderr)
    return 1


def self_test() -> int:
    """一组「坏输入必须被滤掉 / 产出必须过门禁」的夹具。"""
    failed = 0

    # 夹具 1：全合并消息输入 —— 必须全部滤掉，产物无合并噪声且过门禁、要点补齐
    note1 = generate(
        "0.0.1", "1",
        [
            "Merge pull request #12 from a/b",
            "Merge branch main into dev",
            "auto-merge dependabot PR",
            "chore(release): bump v0.0.1 (code 1) [skip ci]",
            "bump v0.0.1",
        ],
        "Merge pull request #12 from a/b\n\nsome real subject",
    )
    ok1, _ = gate_accepts(note1, "0.0.1")
    no_noise = not any(
        p.search(line.strip())
        for p in notes_gate.MERGE_NOISE_PATTERNS
        for line in note1.splitlines()
    )
    failed += _check("坏输入(全合并消息)：产物无合并噪声且过门禁", ok1 and no_noise, f"→ ok={ok1}")
    failed += _check("坏输入(全合并消息)：要点补齐到 ≥3", bullet_count(note1) >= MIN_BULLETS,
                     f"→ {bullet_count(note1)}")

    # 夹具 2：占位符主题必须被丢弃（且产出仍过门禁）
    note2 = generate("0.0.2", "2",
                     ["fix: 修复横屏错位", "TODO 待补充", "feat: 新增省电开关", "XXX 稍后再写"],
                     "")
    ok2, _ = gate_accepts(note2, "0.0.2")
    dropped = ("TODO" not in note2) and ("XXX" not in note2) and ("待补充" not in note2)
    failed += _check("坏输入(占位符)：主题被丢弃且产出过门禁", ok2 and dropped, f"→ ok={ok2}")

    # 夹具 3：正常提交原样保留
    note3 = generate("0.0.3", "3",
                     ["feat: 新增 A 功能", "fix: 修复 B 问题", "perf: 优化 C 流程"], "")
    ok3, _ = gate_accepts(note3, "0.0.3")
    kept = all(x in note3 for x in ("新增 A 功能", "修复 B 问题", "优化 C 流程"))
    failed += _check("正常输入：要点保留且过门禁", ok3 and kept, f"→ ok={ok3}")

    # 夹具 4：空输入 —— 结构性要点补齐后仍必须过门禁
    note4 = generate("0.0.4", "4", [], "")
    ok4, _ = gate_accepts(note4, "0.0.4")
    failed += _check("空输入：结构性要点补齐且过门禁", ok4 and bullet_count(note4) >= MIN_BULLETS,
                     f"→ ok={ok4} count={bullet_count(note4)}")

    # 夹具 5：breaking 主题必须被提升到首条要点（否则门禁会拒）
    note5 = generate("0.0.5", "5",
                     ["fix: 修复小问题", "feat!: 破坏性变更 —— 移除旧接口"], "")
    ok5, _ = gate_accepts(note5, "0.0.5")
    first_is_breaking = notes_gate.first_bullet(note5)
    has_kw = any(k.lower() in first_is_breaking.lower() for k in notes_gate.BREAKING_KEYWORDS)
    failed += _check("breaking 主题提升到首条且过门禁", ok5 and has_kw, f"→ ok={ok5}")

    # 夹具 6：自校验接线有效 —— 含合并消息的文本必须被门禁拒（证明闭环真的在工作）
    bad = "- Merge pull request #99 from x/y\n- 修复某问题\n- 新增某功能"
    ok6, _ = gate_accepts(bad, "0.0.6")
    failed += _check("自校验接线：含合并消息的文本必被拒", ok6 is False, f"→ ok={ok6}")

    if failed:
        print(f"[self-test] ✗ {failed} 例不符 —— 发布说明生成器回归失败", file=sys.stderr)
        return 1
    print("[self-test] ✓ gen_release_note 全部夹具符合预期")
    return 0


def main(argv: list[str]) -> int:
    if "--self-test" in argv:
        return self_test()

    ap = argparse.ArgumentParser(description="N-ENG-010 发布说明自动生成")
    ap.add_argument("--version", required=True, help="版本号，如 0.11.22")
    ap.add_argument("--version-code", default="0", help="versionCode")
    ap.add_argument("--out", required=True, help="输出说明文件路径")
    ap.add_argument("--subjects", default=None, help="提交主题文件（缺省读 stdin，每行一条）")
    ap.add_argument("--head-message", default="", help="合并提交 message（取正文首行作要点）")
    args = ap.parse_args(argv[1:])

    if args.subjects:
        text = Path(args.subjects).read_text(encoding="utf-8", errors="replace")
    else:
        text = sys.stdin.read()
    subjects = text.splitlines()

    note = generate(args.version, args.version_code, subjects, args.head_message)

    ok, detail = gate_accepts(note, args.version)
    if not ok:
        print(
            f"::error::生成的发布说明未通过 N-ENG-010 自校验，拒绝落盘（fail-closed）：\n{detail}",
            file=sys.stderr,
        )
        return 1

    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(note, encoding="utf-8")
    print(f"✓ 已生成发布说明 {out}（{len(note)} 字符 / {bullet_count(note)} 条要点）")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
