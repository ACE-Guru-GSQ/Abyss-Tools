#!/usr/bin/env python3
"""开发仓库 CI 门禁：更新通道 / 插件索引测试夹具的 schema 校验。

为什么校验「测试夹具」：夹具即通道契约的镜像样本 —— 单元测试消费它们做
行为断言，本脚本保证夹具本身不发生手写漂移（字段缺失 / 版本号变形 /
id 与仓库错位）。发布仓与插件中心仓另有同款校验，三处同构。
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

# 与运行时 `core:common/SemVer.parse` 同一形态：禁止前导零（0|[1-9]\d*），
# 且每段必须落在 32 位有符号范围内 —— 客户端用 toIntOrNull 解析，超出即
# 返回 null（fail-closed）。门禁若更宽松，坏版本号就会「过 CI、被客户端整体拒」。
SEMVER = re.compile(r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$")
INT_MAX = 2**31 - 1
REPO = re.compile(r"^abyss-tool/abyss-plugin-[a-z0-9]+(-[a-z0-9]+)*$")
CHANNEL = re.compile(
    r"^https://raw\.githubusercontent\.com/abyss-tool/abyss-plugin-[a-z0-9-]+/main/patches/index\.json$"
)

errors: list[str] = []


def fail(msg: str) -> None:
    errors.append(msg)


def read_json(path: Path):
    """读 JSON 夹具：解析 / 读取失败一律记人话错误并返回 None（不抛 traceback）。

    AGENTS.md 数据契约纪律：坏 JSON 要「拒绝并给人话错误」。夹具坏掉时
    traceback 会吞掉其余检查项已收集的错误清单，也让失败原因只剩一行
    Python 内部路径 —— 对贡献者毫无指向性。
    """
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        fail(f"{path}: 夹具文件缺失")
    except json.JSONDecodeError as e:
        fail(f"{path}: JSON 解析失败（第 {e.lineno} 行第 {e.colno} 列）→ {e.msg}")
    except OSError as e:
        fail(f"{path}: 读取失败 → {e}")
    return None


def semver_key(value) -> tuple[int, int, int] | None:
    """版本号 → 可比较元组；非法形态 / 数值段超 Int 范围返回 None。

    超出 Int 范围的值运行时 `SemVer.parse` 同样返回 null（客户端会整体拒绝
    该清单），所以这里也不让它参与排序比较 —— 由 check_version 报错。
    """
    if not isinstance(value, str) or not SEMVER.match(value):
        return None
    parts = tuple(int(x) for x in value.split("."))
    if any(p > INT_MAX for p in parts):
        return None
    return parts  # type: ignore[return-value]


def check_version(value, where: str) -> None:
    if not isinstance(value, str) or not SEMVER.match(value):
        fail(f"{where}: 非法 SemVer → {value!r}（须 0|[1-9] 开头，无前导零）")
        return
    oversize = [x for x in value.split(".") if int(x) > INT_MAX]
    if oversize:
        fail(
            f"{where}: 版本号数值段超出 Int 范围 → {value!r}（{oversize[0]} > {INT_MAX}）"
            f"；运行时 SemVer.parse 返回 null，客户端会整体拒绝该清单"
        )


def check_channel_fixtures() -> None:
    base = Path("core/update/src/test/resources/channel")
    for path in sorted(base.glob("version-*.json")):
        data = read_json(path)
        if data is None:
            continue
        if data.get("schema") != "abyss-version-v1":
            fail(f"{path}: schema 应为 abyss-version-v1")
        check_version(data.get("versionName"), str(path))
        tag = data.get("tag")
        if tag is not None and tag != f"v{data.get('versionName')}":
            fail(f"{path}: tag({tag}) 与 versionName(v{data.get('versionName')}) 不一致")
        patch = data.get("patch")
        if patch is not None:
            if not isinstance(patch, dict):
                fail(f"{path}: patch 应为对象 → {patch!r}")
                continue
            if not patch.get("url"):
                fail(f"{path}: patch.url 缺失")
            if not str(patch.get("fromTag", "")).startswith("v"):
                fail(f"{path}: patch.fromTag 应为 v 前缀 tag")
    patches_index = base / "patches-index.json"
    if patches_index.exists():
        data = read_json(patches_index)
        if data is None:
            return
        if data.get("schema") != "abyss-patches-v1":
            fail(f"{patches_index}: schema 应为 abyss-patches-v1")
        seen = set()
        for entry in data.get("patches", []):
            key = (entry.get("fromTag"), entry.get("toTag"))
            if key in seen:
                fail(f"{patches_index}: 重复补丁段 {key}")
            seen.add(key)


def check_plugin_index_fixture(path: Path | None = None) -> None:
    path = path or Path("core/plugin/src/test/resources/plugins-index.json")
    data = read_json(path)
    if data is None:
        return
    errors_before = len(errors)
    if data.get("schema") != "abyss-plugin-index-v1":
        fail(f"{path}: schema 应为 abyss-plugin-index-v1")
    plugins = data.get("plugins", [])
    if not isinstance(plugins, list):
        fail(f"{path}: plugins 应为数组 → {type(plugins).__name__}")
        return
    if len(plugins) < 3:
        fail(f"{path}: 插件中心至少登记 3 个引擎级插件（当前 {len(plugins)}）—— v0.8.0 大内置化后的体量红线（六重型插件已内置主壳，只保留构建 / 病毒 / 虚拟机三个引擎级插件）")
    ids = set()
    for p in plugins:
        if not isinstance(p, dict):
            fail(f"{path}: 插件项应为对象 → {p!r}")
            continue
        where = f"{path}[{p.get('id')}]"
        pid = p.get("id", "")
        if pid in ids:
            fail(f"{where}: id 重复")
        ids.add(pid)
        for field in ("id", "name", "repo", "category", "version", "minApp", "summary"):
            if not p.get(field):
                fail(f"{where}: 缺少必填字段 {field}")
        repo = p.get("repo", "")
        if not REPO.match(repo):
            fail(f"{where}: repo 形态非法 → {repo!r}")
        elif repo.rsplit("/", 1)[-1] != pid:
            # #126：逐字相等。endswith 会让 abyss-plugin-old-app-manager 冒充 app-manager
            fail(f"{where}: repo 末段应等于插件 id → 实测 {repo.rsplit('/', 1)[-1]!r} vs id {pid!r}")
        check_version(p.get("version"), where)
        check_version(p.get("minApp"), where)
        channel = p.get("patchChannel", "")
        if not CHANNEL.match(channel):
            fail(f"{where}: patchChannel 形态非法 → {channel!r}")
        if p.get("apk") is not None:
            apk = p["apk"]
            if not apk.get("url"):
                fail(f"{where}: apk.url 缺失")
            # 与运行时 ChannelPolicy 同构（v0.6.0 起）：APK 资产必须带
            # 合法 sha256 —— 摘要缺失 = 永远过不了校验 = 索引非法
            sha = apk.get("sha256")
            if not isinstance(sha, str) or not re.match(r"^[0-9a-fA-F]{64}$", sha):
                fail(f"{where}: apk.sha256 缺失或非 64 位十六进制 → {sha!r}")
    # 只有零错误才敢说「通过」—— 否则会在 fail-closed 的同一屏里自相矛盾
    if len(errors) == errors_before:
        print(f"[manifests] 插件索引夹具：{len(plugins)} 个插件校验通过")


def check_plugin_channel_fixture() -> None:
    path = Path("core/plugin/src/test/resources/plugin-patch-channel.json")
    data = read_json(path)
    if data is None:
        return
    if data.get("schema") != "abyss-plugin-patches-v1":
        fail(f"{path}: schema 应为 abyss-plugin-patches-v1")
    check_version(data.get("latest"), str(path))


def check_changelog_fixture() -> None:
    path = Path("core/update/src/test/resources/channel/changelog.json")
    if not path.exists():
        fail(f"{path}: changelog 夹具缺失（changelog.json 消费端测试依赖）")
        return
    data = read_json(path)
    if data is None:
        return
    if data.get("schema") != "abyss-changelog-v1":
        fail(f"{path}: schema 应为 abyss-changelog-v1")
    entries = []
    if data.get("latest") is not None:
        entries.append(("latest", data["latest"]))
    entries += [("history", e) for e in data.get("history", [])]
    versions = []
    for where, entry in entries:
        if not isinstance(entry, dict):
            fail(f"{path}[{where}]: 条目应为对象 → {entry!r}")
            continue
        check_version(entry.get("versionName"), f"{path}[{where}]")
        versions.append(entry.get("versionName"))
        tag = entry.get("tag")
        if tag is not None and tag != f"v{entry.get('versionName')}":
            fail(f"{path}[{where}]: tag({tag}) 与 versionName 不一致")
    if len(versions) != len(set(versions)):
        fail(f"{path}: 条目版本号重复")
    # latest 必须是最新（严格大于 history 中所有版本的主次修订序）。
    # 版本形态非法时 semver_key 返回 None —— check_version 已报错，此处跳过比较，
    # 绝不让坏版本号在比较阶段抛 ValueError 吞掉整份错误清单。
    if isinstance(data.get("latest"), dict) and data.get("history"):
        latest_key = semver_key(data["latest"].get("versionName"))
        if latest_key is not None:
            for h in data["history"]:
                if not isinstance(h, dict):
                    continue
                history_key = semver_key(h.get("versionName"))
                if history_key is not None and history_key >= latest_key:
                    fail(f"{path}: latest({latest_key}) 应高于 history 条目({history_key})")
    print(f"[manifests] changelog 夹具：{len(entries)} 条目校验通过")


def check_version_sync() -> None:
    """版本单一事实源纪律（v0.6.0 起，评审 #13）：AppInfo.kt。

    build.gradle.kts 不再持有版本字面量 —— 从 AppInfo.kt 推导。本检查：
      1. AppInfo.kt 的 VERSION_NAME / VERSION_CODE 可解析且合法；
      2. build.gradle.kts 不存在版本字面量回潮（versionName = "x.y.z" /
         versionCode = 数字），且确实引用推导变量 —— 防止有人把字面量加回去。
    """
    gradle = Path("app/build.gradle.kts")
    appinfo = Path("core/common/src/main/kotlin/com/abyss/tools/core/common/AppInfo.kt")
    gradle_text = gradle.read_text(encoding="utf-8")
    appinfo_text = appinfo.read_text(encoding="utf-8")

    a_name = re.search(r'VERSION_NAME:\s*String\s*=\s*"([^"]+)"', appinfo_text)
    a_code = re.search(r"VERSION_CODE:\s*Int\s*=\s*(\d+)", appinfo_text)
    if not (a_name and a_code):
        fail("check_version_sync: AppInfo.kt 版本字段解析失败（形态变更？）")
        return
    if semver_key(a_name.group(1)) is None:
        fail(
            f"check_version_sync: AppInfo VERSION_NAME 非法或数值段超 Int 范围 → "
            f"{a_name.group(1)!r}"
        )
        return
    # build.gradle.kts 必须引用 AppInfo 推导变量（结构断言）
    if "versionName = appInfoVersionName" not in gradle_text:
        fail("check_version_sync: build.gradle.kts 未从 AppInfo 推导 versionName（应引用 appInfoVersionName）")
    if "versionCode = appInfoVersionCode" not in gradle_text:
        fail("check_version_sync: build.gradle.kts 未从 AppInfo 推导 versionCode（应引用 appInfoVersionCode）")
    # 防字面量回潮：任何硬编码版本形态都拒绝
    if re.search(r'versionName\s*=\s*"[^"]+"', gradle_text):
        fail("check_version_sync: build.gradle.kts 出现 versionName 字面量 —— 版本只允许住在 AppInfo.kt")
    if re.search(r"versionCode\s*=\s*\d+", gradle_text):
        fail("check_version_sync: build.gradle.kts 出现 versionCode 字面量 —— 版本只允许住在 AppInfo.kt")
    print(f"[manifests] 版本单一事实源：AppInfo.kt v{a_name.group(1)} ({a_code.group(1)}) 一致")


def check_scripts_compile() -> None:
    import py_compile

    for py in sorted(Path("tools").glob("*.py")):
        try:
            py_compile.compile(str(py), doraise=True)
        except py_compile.PyCompileError as e:
            fail(f"{py}: 语法错误 → {e}")


def self_test() -> int:
    """门禁自身回归自检（--self-test）：一组「必须被拒」的坏输入夹具。

    断言两件事：确实报错 + 报错信息带正确行号 / 关键信息。夹具全部取自
    真实回归样例（坏 JSON / 前导零 / 超 Int 数值段），不用臆造样例自证规则。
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

    # 夹具 1：坏 JSON —— 必须被拒，且行号准确（fail-closed，不抛 traceback）
    with tempfile.TemporaryDirectory() as td:
        broken = Path(td) / "broken.json"
        broken.write_text('{\n  "a": 1,\n}\n', encoding="utf-8")
        errors.clear()
        got = read_json(broken)
        msg = errors[0] if errors else ""
        check(
            "坏 JSON 必须被拒且带行号",
            got is None and ("第 2 行" in msg or "第 3 行" in msg),
            f"→ {msg!r}",
        )

    # 夹具 2：前导零 01.2.3 —— 运行时 SemVer.parse 拒绝，门禁必须同步拒绝
    errors.clear()
    check_version("01.2.3", "self-test")
    check(
        "前导零 01.2.3 必须被拒",
        bool(errors) and "01.2.3" in errors[0],
        f"→ {errors!r}",
    )
    check("semver_key(01.2.3) 必须为 None（不参与排序）", semver_key("01.2.3") is None)

    # 夹具 3：数值段超 Int（99999999999.0.0）—— 客户端 toIntOrNull 返回 null
    errors.clear()
    check_version("99999999999.0.0", "self-test")
    check(
        "超 Int 段 99999999999.0.0 必须被拒",
        bool(errors) and "Int" in errors[0],
        f"→ {errors!r}",
    )
    check(
        "semver_key(99999999999.0.0) 必须为 None",
        semver_key("99999999999.0.0") is None,
    )

    # 反例：合法 1.2.3 不许误报
    errors.clear()
    check_version("1.2.3", "self-test")
    check(
        "合法 1.2.3 不许误报",
        not errors and semver_key("1.2.3") == (1, 2, 3),
        f"→ {errors!r}",
    )
    errors.clear()

    # 夹具 4（#126）：id 只是 repo 末段的后缀 —— 必须被拒（旧 endswith 会放行同一个夹具）
    import json as js

    src = Path("core/plugin/src/test/resources/plugins-index.json")
    if src.is_file():
        with tempfile.TemporaryDirectory() as td:
            data = js.loads(src.read_text(encoding="utf-8"))
            first = data["plugins"][0]
            # "abyss-plugin-linux" → "plugin-linux"：既是合法 id 形态，又是末段后缀
            first["id"] = first["repo"].rsplit("/", 1)[-1].split("-", 1)[1]
            forged = Path(td) / "plugins-index.json"
            forged.write_text(js.dumps(data, ensure_ascii=False), encoding="utf-8")
            errors.clear()
            check_plugin_index_fixture(forged)
            msg = " ".join(errors)
            check("id 只是末段后缀必须被拒（#126）", "末段应等于" in msg, f"→ {msg!r}")
        errors.clear()

    if failed:
        print(
            f"[self-test] ✗ {failed} 例不符 —— manifests 门禁回归失败",
            file=sys.stderr,
        )
        return 1
    print("[self-test] ✓ validate_manifests 全部夹具符合预期")
    return 0


def main(argv: list[str]) -> int:
    # ── 可选：门禁自身回归自检（python3 tools/validate_manifests.py --self-test）
    if "--self-test" in argv:
        return self_test()
    check_channel_fixtures()
    check_plugin_index_fixture()
    check_plugin_channel_fixture()
    check_changelog_fixture()
    check_version_sync()
    check_scripts_compile()
    if errors:
        print(f"\n[manifests] ✗ {len(errors)} 处校验失败：", file=sys.stderr)
        for e in errors:
            print(f"  - {e}", file=sys.stderr)
        return 1
    print("[manifests] ✓ 全部更新通道 / 插件索引 / changelog / 版本同步校验通过")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
