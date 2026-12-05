#!/usr/bin/env python3
"""CORE-002 FR-005 · AppInfo 单一事实源一致性校验。

`AppInfo.kt` 自称「版本单一事实源」，但 SDK 档位仍以字面量写在
`app/build.gradle.kts`，README 的「当前版本」又与 AppInfo 脱钩 —— 两处
漂移都真实发生过（2026-12：AppInfo.MIN_SDK=28 vs gradle minSdk=26；
README 停在 v0.10.0/46 而 AppInfo 已是 v0.10.24/70）。

本脚本把三处钉在同一组事实上：

  1. VERSION_NAME 必须为严格 `X.Y.Z`（三段十进制；预发布/构建段不入
     版本事实源 —— release-notes 命名与 version.json 校验都只认三段）；
  2. VERSION_CODE 必须为正整数；
  3. AppInfo.MIN_SDK / TARGET_SDK 必须等于 app/build.gradle.kts 的
     minSdk / targetSdk（AGENTS.md 工具链整组纪律；pr_guard R3 只守
     字面量，守不住「两处不一致」）；
  4. README.md 若声明「当前版本 **vX.Y.Z / versionCode N**」，必须与
     AppInfo 一致。

失败即 exit 1（fail-closed）；解析失败报人话原因，不静默跳过。
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APPINFO = ROOT / "core/common/src/main/kotlin/com/abyss/tools/core/common/AppInfo.kt"
GRADLE = ROOT / "app/build.gradle.kts"
README = ROOT / "README.md"

SEMVER_STRICT = re.compile(r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$")

READ_APPINFO = {
    "VERSION_NAME": re.compile(r'VERSION_NAME:\s*String\s*=\s*"([^"]+)"'),
    "VERSION_CODE": re.compile(r"VERSION_CODE:\s*Int\s*=\s*(\d+)"),
    "MIN_SDK": re.compile(r"MIN_SDK:\s*Int\s*=\s*(\d+)"),
    "TARGET_SDK": re.compile(r"TARGET_SDK:\s*Int\s*=\s*(\d+)"),
}

READ_GRADLE = {
    "minSdk": re.compile(r"\bminSdk\s*=\s*(\d+)"),
    "targetSdk": re.compile(r"\btargetSdk\s*=\s*(\d+)"),
}

# 只认 README 的显式声明行；措辞变了（例如不再写「当前版本」）即视为不声明。
READ_README_VERSION = re.compile(
    r"当前版本\s*\*\*v([0-9]+\.[0-9]+\.[0-9]+)\s*/\s*versionCode\s*([0-9]+)\*\*"
)


def extract(pattern: re.Pattern[str], text: str, where: str, label: str) -> str | None:
    """取首个匹配；缺失即记错误（解析失败不静默降级）。"""
    m = pattern.search(text)
    if m is None:
        print(f"  · {where}: 未找到 {label}（形态变更？本校验需同步更新）", file=sys.stderr)
        return None
    return m.group(1)


def main() -> int:
    errors: list[str] = []

    appinfo_text = APPINFO.read_text(encoding="utf-8")
    values: dict[str, str] = {}
    for label, pattern in READ_APPINFO.items():
        raw = extract(pattern, appinfo_text, "AppInfo.kt", label)
        if raw is None:
            errors.append(f"AppInfo.kt: 缺少 {label} 字段")
        else:
            values[label] = raw

    gradle_text = GRADLE.read_text(encoding="utf-8")
    gradle_values: dict[str, str] = {}
    for label, pattern in READ_GRADLE.items():
        raw = extract(pattern, gradle_text, "app/build.gradle.kts", label)
        if raw is None:
            errors.append(f"app/build.gradle.kts: 缺少 {label} 字面量")
        else:
            gradle_values[label] = raw

    # ① 版本名 / 版本号
    version_name = values.get("VERSION_NAME")
    if version_name is not None and not SEMVER_STRICT.match(version_name):
        errors.append(f"AppInfo.VERSION_NAME 非严格 X.Y.Z → {version_name!r}")
    version_code = values.get("VERSION_CODE")
    if version_code is not None and int(version_code) <= 0:
        errors.append(f"AppInfo.VERSION_CODE 必须为正整数 → {version_code}")

    # ② AppInfo ↔ Gradle 的 SDK 档位
    for appinfo_key, gradle_key in (("MIN_SDK", "minSdk"), ("TARGET_SDK", "targetSdk")):
        a = values.get(appinfo_key)
        g = gradle_values.get(gradle_key)
        if a is not None and g is not None and a != g:
            errors.append(
                f"SDK 档位漂移：AppInfo.{appinfo_key}={a} 而 app/build.gradle.kts "
                f"{gradle_key}={g} —— 两处必须同值（升 SDK 须整组联动）"
            )

    # ③ README 的「当前版本」声明（可选声明，声明了就必须对）
    readme_text = README.read_text(encoding="utf-8")
    m = READ_README_VERSION.search(readme_text)
    if m is not None:
        doc_name, doc_code = m.group(1), m.group(2)
        if version_name is not None and doc_name != version_name:
            errors.append(
                f"README 当前版本 v{doc_name} 与 AppInfo.VERSION_NAME {version_name} 不一致"
            )
        if version_code is not None and doc_code != version_code:
            errors.append(
                f"README versionCode {doc_code} 与 AppInfo.VERSION_CODE {version_code} 不一致"
            )

    if errors:
        print(f"::error::[appinfo-sync] ✗ {len(errors)} 处不一致：", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1

    print(
        "[appinfo-sync] ✓ 单一事实源一致："
        f"v{version_name} / versionCode {version_code} / "
        f"minSdk {gradle_values['minSdk']} / targetSdk {gradle_values['targetSdk']}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())