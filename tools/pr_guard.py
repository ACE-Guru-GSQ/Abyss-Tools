#!/usr/bin/env python3
"""pr_guard.py —— PR 纪律守卫:对 PR diff 的新增行做红线扫描(四仓同构副本)。

只扫 PR 新增行(+ 行),存量代码零影响 —— 把 AGENTS.md 的成文纪律从
「评审自觉」升级为「CI 门禁」。本脚本自身可被 PR 修改,属仓库侧门禁的
固有边界(纪律工具,非安全边界);改动本脚本须在评审中显式说明。

规则(编号对应 AGENTS.md):
  R1 死点击族       —— 「收了 onClick 却从未接线」在本仓反复出现(入口卡/
                       插件卡/已装行/AssistChip 信息标签共 4+ 处)。新增行
                       出现空体 onClick / clickable 一律拒收 —— 空体指
                       `{}` 或「仅注释体」`{ /* 待接线 */ }`,做不了事的注释
                       体与真空体在运行时等价;四种写法全在扫描面:
                       `onClick = {}` / `onClick({})` / `clickable(...) {}` /
                       `clickable {}`(trailing lambda,本仓主流写法)。
                       不可交互改 StatusChip / 纯展示组件,可交互必须接线。
                       跨行空体(`onClick = {` 换行后直接 `}` / 仅注释体)由
                       scan_cross_line_empty 前瞻补扫(同一 hunk 连续新增行);
                       收尾 `}` 若属未改动上下文,`--unified=0` 看不到 → 不猜、不报。
  R2 渠道 URL 白名单 —— 渠道 URL 只认 AbyssChannels / MirrorCatalog
                       (AGENTS.md 模块纪律 4,运行时一律过白名单)。
                       覆盖二者全部 fetch 域:raw 直连、四个 ghproxy 系
                       反代前缀、raw 换 host 镜像,以及 Release 资产下载
                       路径(/releases/download/)。只认 URL 形态,裸 host
                       常量(白名单项本身)不误报。
                       allowlist:core/common/**(事实源本体)、
                       */src/test/** 与 */src/androidTest/**(夹具)、
                       vendor/**(第三方库快照)。
  R3 SDK 整组红线    —— targetSdk=28(ADR-003 SELinux 红线)/ minSdk=26 /
                       compileSdk=36;单点改动即红,升级须整组联动
                       (AGENTS.md 工具链节「勿单独升降」)。
                       allowlist:vendor(上游快照按上游取交集自钉 minSdk)。
  R4 玻璃 API 归口   —— vendored 玻璃库(com.kyant.backdrop)只允许
                       core:designsystem glass 包与 vendor 本体引用
                       (AGENTS.md 模块纪律 1:业务组件零感知底层库)。
  R5 语言目录红线   —— N-LANG-001 §3.3:app / core/* / feature/* 的
                       `src/main/kotlin/` 源集内禁止新增 .java / .cpp / .cc /
                       .c / .h / .hpp / .lua / .sh 文件。非 Kotlin 代码只允许
                       进 §3.1 白名单目录(plugin-sdk/plugin-api、core/bridge、
                       core/shell 资源、native/pty 等),否则 lang_budget
                       的目录归属校验同样会红。

用法:
  BASE_SHA=... HEAD_SHA=... python3 tools/pr_guard.py          # CI(PR 事件)
  python3 tools/pr_guard.py --title "feat(core): xx"           # 标题纪律(可选)
  git diff --unified=0 main...HEAD | python3 tools/pr_guard.py --diff   # 本地
"""
from __future__ import annotations

import os
import re
import subprocess
import sys

# ── 规则配置 ─────────────────────────────────────────────────────────────
SDK_PINS = {"targetSdk": 28, "minSdk": 26, "compileSdk": 36}

R2_EXCLUDE_PREFIXES = ("core/common/", "vendor/")
R2_TEST_MARKERS = ("/src/test/", "/src/androidTest/")
R3_EXCLUDE_PREFIXES = ("vendor/",)
R4_EXCLUDE_PREFIXES = ("core/designsystem/", "vendor/")

# R1 空体族：`{}` 与「仅注释体」`{ /* 待接线 */ }` 在运行时同样毫无效果 ——
# 两种都要拒。构件（receiver）覆盖 onClick 与 clickable 的全部四种写法：
#   onClick = {}            onClick({})
#   clickable(...) {}       clickable {}          ← trailing lambda，本仓主流写法
# 逐行扫描的固有边界：跨行空体（`onClick = {` 换行 `}`）不在本规则范围。
RE_EMPTY_BODY = r"\{\s*(?:/\*.*?\*/\s*)?\}"
RE_EMPTY_ONCLICK = re.compile(
    rf"\bonClick\s*=\s*{RE_EMPTY_BODY}"
    rf"|\bonClick\s*\(\s*{RE_EMPTY_BODY}\s*\)"
    rf"|\bclickable\s*\([^)]*\)\s*{RE_EMPTY_BODY}"
    rf"|\bclickable\s*{RE_EMPTY_BODY}"
)

# R2 渠道域：AbyssChannels / MirrorCatalog 是唯一事实源，二者覆盖的全部
# fetch 域（raw 直连 + 四个 ghproxy 系反代前缀 + raw 换 host 镜像）与
# Release 资产下载路径。只认 URL 形态（https://<host>）—— 裸 host 字符串
# 常量（如 FetchHostPolicy 的白名单项）不是渠道 URL，不误报。
R2_CHANNEL_HOSTS = (
    "raw.githubusercontent.com",
    "raw.gitmirror.com",
    "ghfast.top",
    "ghproxy.net",
    "gh-proxy.com",
    "ghproxy.cn",
)
RE_CHANNEL_URL = re.compile(
    r"https?://(?:" + "|".join(re.escape(h) for h in R2_CHANNEL_HOSTS) + r")"
    r"|https?://github\.com/[^\s\"']*/releases/download/"
)
RE_SDK_PIN = re.compile(r"\b(targetSdk|minSdk|compileSdk)\s*=\s*\"?(\d+)\"?")
RE_BACKDROP_IMPORT = re.compile(r"\bimport\s+com\.kyant\.backdrop\b")

# R5 语言目录红线（N-LANG-001 §3.3）：app / core/* / feature/* 的 kotlin 源集
# 只允许 Kotlin。非 Kotlin 语言一律走 §3.1 白名单目录，从根上堵住「顺手在
# ViewModel 旁边放个 .java / .lua」的语言蔓延。
R5_FORBIDDEN_SUFFIXES = (".java", ".cpp", ".cc", ".cxx", ".c", ".h", ".hh",
                          ".hpp", ".lua", ".sh")
RE_R5_KOTLIN_SOURCE_SET = re.compile(
    r"^(?:app/src/main/kotlin|(?:core|feature)/[^/]+/src/main/kotlin)/"
)

TITLE_RE = re.compile(
    r"^(feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert)"
    r"(\([a-z0-9:._/-]+\))?!?: .+"
)

RULE_MSG = {
    "R1": "R1 死点击族:onClick/clickable 收了空体 —— 点击无任何效果(本缺陷族历史上出现 4+ 次)。不可交互请改 StatusChip/纯展示组件;可交互请接线真实处理",
    "R2": "R2 渠道 URL 硬编码:raw/镜像/Release 资产 URL 仅允许 AbyssChannels/MirrorCatalog(core/common)与测试夹具 —— 业务代码一律走白名单(AGENTS.md 模块纪律 4)",
    "R3": "R3 SDK 整组红线:targetSdk=28(ADR-003 SELinux 红线)/minSdk=26/compileSdk=36,禁止单点改动 —— 升级须整组联动并过全量 CI(AGENTS.md 工具链节)",
    "R4": "R4 玻璃 API 越界:vendored 玻璃库(com.kyant.backdrop)仅限 core:designsystem glass 包与 vendor 本体 —— 业务组件经 designsystem glass 包(AGENTS.md 模块纪律 1)",
    "R5": "R5 语言目录红线:app/core/feature 的 src/main/kotlin 源集内禁止新增 .java/.cpp/.lua/.sh —— 非 Kotlin 代码只允许进 N-LANG-001 §3.1 白名单目录(plugin-sdk/plugin-api、core/bridge、core/shell 资源、native/pty 等)",
}


def parse_added_lines(diff_text: str):
    """解析 unified diff → [(path, new_line_no, code)]。只产出 + 行。"""
    path = None
    new_line = 0
    for line in diff_text.splitlines():
        if line.startswith("diff --git "):
            m = re.match(r'^diff --git "?a/(.*?)"? "?b/(.*?)"?$', line)
            path = m.group(2) if m else None
        elif line.startswith("@@"):
            m = re.match(r"@@ -\d+(?:,\d+)? \+(\d+)", line)
            new_line = int(m.group(1)) if m else 0
        elif line.startswith("\\"):  # \ No newline at end of file
            continue
        elif path is None:
            continue
        elif line.startswith("+") and not line.startswith("+++"):
            yield path, new_line, line[1:]
            new_line += 1
        elif line.startswith("-") and not line.startswith("---"):
            continue  # 删除行:新侧行号不动
        else:
            new_line += 1


# R1 跨行空体：`onClick = {` / `clickable {` 换行后直接以 `}` 收尾 —— 逐行
# 正则看不到跨行结构，此处补一遍「开括号行 → 后续新增行」的前瞻扫描。
# 边界：只在同一 hunk 内连续新增行判定；收尾 `}` 若属未改动上下文，无法
# 从 --unified=0 的 diff 里看到，仍不报（不猜）。
RE_R1_OPEN = re.compile(
    r"\bonClick\s*=\s*\{\s*$|\bclickable\s*(?:\([^)]*\))?\s*\{\s*$"
)


def scan_cross_line_empty(added: list[tuple[str, int, str]]) -> set[tuple[int, str]]:
    """跨行空体检测：返回 {(行号, 行文本前 80 字)} 违规集合。"""
    hits: set[tuple[int, str]] = set()
    total = len(added)
    for i, (path, line_no, code) in enumerate(added):
        low = path.lower()
        if not low.endswith((".kt", ".kts")) or is_comment(code):
            continue
        if not RE_R1_OPEN.search(code):
            continue
        prev = line_no
        for j in range(i + 1, min(total, i + 9)):
            p2, ln2, c2 = added[j]
            if p2 != path or ln2 != prev + 1:  # 跨 hunk / 跨文件：不猜
                break
            stripped = c2.strip()
            if stripped.startswith("}"):
                hits.add((line_no, code.strip()[:80]))
                break
            if stripped and not is_comment(stripped):
                break  # 有真实语句 → 不是空体
            prev = ln2
    return hits


def is_comment(code: str) -> bool:
    s = code.lstrip()
    return s.startswith(("//", "/*", "*", "*/"))


def scan_path(path: str) -> list[tuple[str, str]]:
    """路径级规则（与新增行数无关，每个文件只报一次）。"""
    violations: list[tuple[str, str]] = []
    # R5 语言目录红线
    if RE_R5_KOTLIN_SOURCE_SET.match(path) and path.lower().endswith(R5_FORBIDDEN_SUFFIXES):
        violations.append(("R5", f"{path}: kotlin 源集内的非 Kotlin 文件"))
    return violations


def scan(path: str, line_no: int, code: str) -> list[tuple[str, str]]:
    """返回 [(rule_id, detail)]。"""
    if is_comment(code):
        return []
    violations = []
    low = path.lower()

    # R1 死点击族(.kt/.kts)
    if low.endswith((".kt", ".kts")) and RE_EMPTY_ONCLICK.search(code):
        violations.append(("R1", code.strip()[:80]))

    # R2 渠道 URL 白名单(.kt/.kts,allowlist:core/common、测试源集、vendor)
    if (low.endswith((".kt", ".kts"))
            and not path.startswith(R2_EXCLUDE_PREFIXES)
            and not any(m in path for m in R2_TEST_MARKERS)
            and RE_CHANNEL_URL.search(code)):
        violations.append(("R2", f"{path}: {code.strip()[:70]}"))

    # R3 SDK 整组红线(.kts/.gradle/.toml;toml 值可带引号)
    # allowlist:vendor(上游快照按其上游取交集的 minSdk 自行钉值,宿主 app 才是红线对象)
    if low.endswith((".kts", ".gradle", ".toml")) and not path.startswith(R3_EXCLUDE_PREFIXES):
        for m in RE_SDK_PIN.finditer(code):
            key, val = m.group(1), int(m.group(2))
            if key in SDK_PINS and val != SDK_PINS[key]:
                violations.append(("R3", f"{path}: {key} = {val}(钉 {SDK_PINS[key]})"))

    # R4 玻璃 API 归口(.kt,allowlist:core/designsystem、vendor)
    if (low.endswith(".kt")
            and not path.startswith(R4_EXCLUDE_PREFIXES)
            and RE_BACKDROP_IMPORT.search(code)):
        violations.append(("R4", f"{path}: import com.kyant.backdrop"))

    return violations


def self_test() -> int:
    """规则回归自检:每条红线一个「必须报」+ 一个「不许报」样例。

    取值全部来自本仓真实写法(见各 case 注释),避免用臆造样例自证规则。
    """
    kt = "feature/onboarding/src/main/kotlin/X.kt"
    ds = "core/designsystem/src/main/kotlin/com/abyss/tools/core/designsystem/glass/Glass.kt"
    common = "core/common/src/main/kotlin/com/abyss/tools/core/common/AbyssChannels.kt"
    vendor_kts = "vendor/backdrop/build.gradle.kts"
    cases = [
        # R1 必须报(四种空体写法)
        (kt, 'Box(Modifier.clickable { }) { Text("x") }', "R1"),
        (kt, 'TierBadge(snapshot = s, onClick = {})', "R1"),
        (kt, 'Box(Modifier.clickable(enabled = true) { }) { Text("x") }', "R1"),
        (kt, 'Button(onClick = { /* 待接线 */ }) { Text("x") }', "R1"),
        # R1 不许报(真实接线的两种主流写法)
        (kt, ".clickable { expanded = !expanded }", None),
        (kt, 'TierBadge(snapshot = s, onClick = { onSelect(it) })', None),
        # R2 必须报(raw 直连 / 镜像反代 / Release 资产)
        (kt, 'val u = "https://raw.githubusercontent.com/abyss-tool/x/main/version.json"', "R2"),
        (kt, 'val u = "https://ghproxy.net/https://github.com/a/b/releases/download/v1/a.apk"', "R2"),
        (kt, 'val u = "https://gh-free.example/x"', None),
        # R2 不许报(白名单事实源本体 / 裸 host 常量 / 测试夹具)
        (common, 'val u = "https://raw.githubusercontent.com/abyss-tool/x/main/version.json"', None),
        ("core/update/src/main/kotlin/com/abyss/tools/core/update/HttpTransport.kt",
         '"raw.githubusercontent.com",', None),
        ("core/plugin/src/test/kotlin/Y.kt",
         'val u = "https://raw.githubusercontent.com/abyss-tool/x/main/index.json"', None),
        # R3 必须报(宿主 app 单点改动)
        ("app/build.gradle.kts", "targetSdk = 29", "R3"),
        # R3 不许报(vendor 上游快照自钉 minSdk 21)
        (vendor_kts, "minSdk = 21", None),
        # R4 必须报(业务 UI 直连) / 不许报(designsystem 归口)
        (kt, "import com.kyant.backdrop.Backdrop", "R4"),
        (ds, "import com.kyant.backdrop.Backdrop", None),
    ]
    failed = 0
    for path, code, expect in cases:
        got = [rule for rule, _ in scan(path, 1, code)]
        ok = (expect in got) if expect else (expect is None and not got)
        if not ok:
            failed += 1
            print(f"[self-test] ✗ 期望 {expect or '无违规'} 实际 {got or '无违规'}:({path}) {code}")
        else:
            print(f"[self-test] ✓ {expect or '无违规':<6} {code[:60]}")
    if failed:
        print(f"[self-test] ✗ {failed}/{len(cases)} 例不符 —— 规则回归失败", file=sys.stderr)
        return 1
    # R5 路径级规则：必须报 / 不许报
    path_cases = [
        ("core/common/src/main/kotlin/com/abyss/tools/core/common/Legacy.java", "R5"),
        ("feature/terminal/src/main/kotlin/com/abyss/tools/feature/terminal/policy.lua", "R5"),
        ("app/src/main/kotlin/com/abyss/tools/MainActivity.java", "R5"),
        ("plugin-sdk/plugin-api/src/main/java/com/abyss/tools/plugin/api/AbyssPlugin.java", None),
        ("core/shell/src/main/resources/shell/commands/battery.sh", None),
        ("native/pty/pty_jni.cpp", None),
        ("core/common/src/main/kotlin/com/abyss/tools/core/common/SemVer.kt", None),
    ]
    for path, expect in path_cases:
        got = [rule for rule, _ in scan_path(path)]
        ok = (expect in got) if expect else not got
        if not ok:
            failed += 1
            print(f"[self-test] ✗ 期望 {expect or '无违规'} 实际 {got}:({path})")
        else:
            print(f"[self-test] ✓ {expect or '无违规':<5} {path}")
    if failed:
        print(f"[self-test] ✗ R5 例不符 —— 规则回归失败", file=sys.stderr)
        return 1
    print(f"[self-test] ✓ {len(cases) + len(path_cases)} 例全部符合预期")
    return 0


def main(argv: list[str]) -> int:
    # ── 可选:规则自检(python3 tools/pr_guard.py --self-test)──────────
    # 规则收口类改动必须能被回归验证:每条规则既有「必须报」也有「不许报」
    # 的样例。不自检即无法区分「规则修好了」与「规则彻底失灵」。
    if "--self-test" in argv:
        return self_test()
    # ── 可选:PR 标题纪律(插件仓无独立 pr-lint,合并入本守卫)──────────
    violations: list[str] = []
    title_checked = "--title" in argv
    if title_checked:
        idx = argv.index("--title")
        title = argv[idx + 1] if idx + 1 < len(argv) else ""
        if not TITLE_RE.match(title.strip()):
            violations.append(
                "::error::PR 标题不符合 Conventional Commits(AGENTS.md 提交纪律):"
                "要求 type(scope): 中文描述,type ∈ feat/fix/docs/style/refactor/perf/"
                f"test/build/ci/chore/revert。实际:{title!r}")
        else:
            print(f"[pr-guard] ✓ PR 标题合规:{title}")

    # ── 取 diff:环境变量(git)或 --diff(stdin);都没有则只做标题检查 ──
    base, head = os.environ.get("BASE_SHA", ""), os.environ.get("HEAD_SHA", "")
    diff_text = None
    if "--diff" in argv:
        diff_text = sys.stdin.read()
    elif base and head:
        r = subprocess.run(["git", "diff", "--unified=0", base, head],
                           capture_output=True, text=True)
        if r.returncode != 0:
            print(f"::error::git diff 失败:{r.stderr[:200]}", file=sys.stderr)
            return 2
        diff_text = r.stdout
    elif title_checked:
        pass  # title-only 模式(无 diff 输入)
    else:
        print(__doc__)
        return 2

    if diff_text is not None:
        counts: dict[str, int] = {}
        seen_paths: set[str] = set()
        added = list(parse_added_lines(diff_text))
        cross_line = scan_cross_line_empty(added)
        for path, line_no, code in added:
            path_rules = []
            if path not in seen_paths:
                seen_paths.add(path)
                path_rules = scan_path(path)
            line_hits = path_rules + scan(path, line_no, code)
            if (line_no, code.strip()[:80]) in cross_line:
                line_hits.append(("R1", code.strip()[:80] + " 〈跨行空体〉"))
            for rule, detail in line_hits:
                counts[rule] = counts.get(rule, 0) + 1
                # 行号缺省(二进制等)退化为文件级注解
                loc = f"file={path},line={line_no}" if line_no > 0 else f"file={path}"
                violations.append(f"::error {loc}::[pr-guard {RULE_MSG[rule]}] 样例:{detail}")
    else:
        counts = {}

    if violations:
        print(f"[pr-guard] ✗ {len(violations)} 处红线违规:", file=sys.stderr)
        per_rule = " / ".join(f"{k}:{v}" for k, v in sorted(counts.items())) or "title"
        print(f"[pr-guard]   分布:{per_rule}", file=sys.stderr)
        for v in violations:
            print(v)
        return 1

    print("[pr-guard] ✓ PR 红线扫描通过"
          + ("(diff:死点击族/渠道 URL/SDK 整组/玻璃归口/语言目录)" if diff_text is not None else "(title-only)"))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
