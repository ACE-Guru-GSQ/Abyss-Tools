#!/usr/bin/env python3
"""Abyss-Tools 发布流水线：构建产物 → 发布仓（Abyss-Tools-Release）。

职责（对齐 Android-Guru-Agent 双仓库模式）：
  1. 计算发布 APK 的 SHA-256 与体积；
  2. 在发布仓创建 GitHub Release（tag = v{versionName}）并上传 APK 资产；
  3. 更新发布仓三份通道清单（Contents API，带 sha 的原子更新）：
     - version.json   download.url/sha256/sizeBytes + versionCode/tag/notes
     - patches.json   latestTag 滚动（APK 二进制增量 v0.2 接入，当前只记链）
     - changelog.json previous latest 下沉 history，新版本置顶

凭据：RELEASE_TOKEN 环境变量（PAT，需 repo 权限——发布仓写入 + Release 创建）。
只用 Python stdlib（urllib），CI 与本机行为一致。

用法：
  RELEASE_TOKEN=ghp_xxx python3 tools/publish_release.py \
      --tag v0.1.1 --version-code 2 \
      --apk app/build/outputs/apk/release/app-release.apk \
      --notes "第一行要点" --notes "第二行要点" \
      --channel framework-preview \
      --commit-sha <git-sha>
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import minisign_py  # noqa: E402  (N-SEC-001 清单签名)
import validate_release_notes as notes_gate  # noqa: E402  (N-ENG-010 共用同一门禁，B-05)

API = "https://api.github.com"
RELEASE_REPO = os.environ.get("ABYSS_RELEASE_REPO", "abyss-tool/Abyss-Tools-Release")
TOKEN = os.environ.get("RELEASE_TOKEN", "")


def die(msg: str) -> None:
    print(f"[publish] ✗ {msg}", file=sys.stderr)
    sys.exit(1)


def api(
    method: str,
    path: str,
    token: str,
    body: dict | None = None,
    raw: bytes | None = None,
    accept: str = "application/vnd.github+json",
    base: str = API,
    not_found_ok: bool = False,
) -> dict:
    url = path if path.startswith("http") else f"{base}{path}"
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    req = urllib.request.Request(url, method=method, data=data)
    req.add_header("Authorization", f"Bearer {token}")
    req.add_header("Accept", accept)
    req.add_header("X-GitHub-Api-Version", "2022-11-28")
    if data is not None and body is not None:
        req.add_header("Content-Type", "application/json")
    elif data is not None and raw is not None:
        req.add_header("Content-Type", "application/octet-stream")
    for attempt in range(4):
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                payload = resp.read()
                if resp.status in (201, 202, 204) and not payload:
                    return {}
                return json.loads(payload.decode()) if payload else {}
        except urllib.error.HTTPError as e:
            detail = e.read().decode(errors="replace")
            if e.code == 404 and not_found_ok:
                return {}
            if e.code in (409, 422) and attempt < 3:
                time.sleep(1.5 * (attempt + 1))
                continue
            die(f"GitHub API {method} {url} → HTTP {e.code}\n{detail[:600]}")
        except urllib.error.URLError as e:
            if attempt < 3:
                time.sleep(2 * (attempt + 1))
                continue
            die(f"GitHub API {method} {url} → 网络错误 {e.reason}")
    return {}


def get_contents(token: str, path: str, not_found_ok: bool = False) -> dict:
    """读取发布仓文件：{content(base64), sha}；404 可选兑底（首次发布）。"""
    return api(
        "GET",
        f"/repos/{RELEASE_REPO}/contents/{path}?ref=main",
        token,
        not_found_ok=not_found_ok,
    )


def put_contents(token: str, path: str, text: str, sha: str | None, message: str) -> None:
    import base64

    body = {
        "message": message,
        "content": base64.b64encode(text.encode()).decode(),
        "branch": "main",
    }
    if sha:
        body["sha"] = sha
    api("PUT", f"/repos/{RELEASE_REPO}/contents/{path}", token, body)
    print(f"[publish] ✓ 发布仓已更新 {path}")


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def asset_sha256_from_digest(digest: str | None) -> str | None:
    """GitHub 资产 digest（"sha256:xxx"）→ 纯十六进制（无摘要 → None）。"""
    if not digest:
        return None
    return digest.removeprefix("sha256:").lower() or None


def download_asset_bytes(asset_api_url: str, token: str) -> bytes:
    """按资产 API 地址回读原始字节（GitHub 会 302 到对象存储，urlopen 自动跟随）。"""
    req = urllib.request.Request(asset_api_url)
    req.add_header("Authorization", f"Bearer {token}")
    req.add_header("Accept", "application/octet-stream")
    with urllib.request.urlopen(req, timeout=120) as resp:
        return resp.read()


def verify_uploaded_asset(repo: str, release_id: int, asset_name: str, expected_sha: str) -> str:
    """回读资产真实 digest 并与预期比对（fail-closed）。

    v0.7.0 加固：发布仓 / 主仓各自上传后立即回读 —— 任何环节（传输截断 /
    上传期间源文件被改 / GitHub 入档异常）导致资产字节 ≠ 预期，就地报错
    拒绝继续（通道清单不会指向一个校验必失败的资产）。

    digest 字段缺失时不再「跳过比对」：回读资产字节自算摘要，回读失败或
    不一致一律拒绝 —— 两种路径都必须真的校验过。返回资产真实摘要。
    """
    assets = api("GET", f"/repos/{repo}/releases/{release_id}/assets", TOKEN)
    asset = next((a for a in assets if a["name"] == asset_name), None)
    if asset is None:
        die(f"资产回读失败（{repo} / {asset_name} 不在资产列表）")
    actual = asset_sha256_from_digest(asset.get("digest"))
    if actual is None:
        # digest 缺失（旧版 API / GHES）不能「跳过比对」—— 那正是截断上传
        # 静默通过的 fail-open 口子。改为回读资产字节自算 SHA-256；
        # 回读失败同样拒绝（无法校验 ⇒ 不可发布）。
        print(f"[publish] ⚠ {repo} 资产无 digest 字段 —— 回读字节自算 SHA-256 校验")
        try:
            payload = download_asset_bytes(asset["url"], TOKEN)
        except Exception as e:  # noqa: BLE001
            die(
                f"资产字节回读失败（{repo} / {asset_name}）：{e}\n"
                f" —— 无法完成校验，拒绝发布（fail-closed）"
            )
        actual = hashlib.sha256(payload).hexdigest()
    if actual != expected_sha:
        die(
            f"资产摘要与构建产物不一致（{repo} / {asset_name}）：\n"
            f"  资产真实: {actual}\n  预期:    {expected_sha}\n"
            f" —— 拒绝发布（fail-closed，防通道指向校验必失败的资产）"
        )
    print(f"[publish] ✓ 资产摘要回读一致（{repo}）")
    return actual


def ensure_release_with_apk(
    repo: str,
    tag: str,
    title: str | None,
    notes: list[str],
    apk_path: str,
    asset_name: str,
) -> int:
    """在指定仓库幂等创建 Release 并上传 APK 资产，返回 release id。

    （v0.7.0 抽取成函数：发布仓与主仓镜像发布共用同一套幂等逻辑 ——
    Release 已存在则复用；同名资产先删后传。）
    """
    existing_release = api("GET", f"/repos/{repo}/releases/tags/{tag}", TOKEN, not_found_ok=True)
    if "id" in existing_release:
        release_id = existing_release["id"]
        print(f"[publish] 复用既有 Release {tag}（{repo}，id={release_id}）")
    else:
        created = api(
            "POST",
            f"/repos/{repo}/releases",
            TOKEN,
            {
                "tag_name": tag,
                "target_commitish": "main",
                "name": title or f"Abyss Tools {tag}",
                "body": "\n".join(f"- {n}" for n in notes) or tag,
                "draft": False,
                "prerelease": False,
            },
        )
        release_id = created.get("id")
        if not release_id:
            die(f"Release 创建失败（{repo} / {tag}）")
        print(f"[publish] ✓ Release {tag} 已创建（{repo}，id={release_id}）")

    existing_assets = {a["name"]: a for a in api("GET", f"/repos/{repo}/releases/{release_id}/assets", TOKEN)}
    if asset_name in existing_assets:
        api("DELETE", existing_assets[asset_name]["url"], TOKEN)
        print(f"[publish] 已移除旧资产 {asset_name}（{repo}），重新上传")
    upload_url = f"https://uploads.github.com/repos/{repo}/releases/{release_id}/assets?name={asset_name}"
    with open(apk_path, "rb") as f:
        api("POST", upload_url, TOKEN, raw=f.read(), base="https://uploads.github.com")
    return release_id


def main() -> None:
    parser = argparse.ArgumentParser(description="Abyss-Tools 发布流水线")
    parser.add_argument("--tag", required=True, help="git tag，如 v0.1.1（必须等于 v{versionName}）")
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--apk", required=True, help="release APK 路径")
    parser.add_argument("--notes", action="append", default=[], help="更新要点（可多次）")
    parser.add_argument("--title", default=None, help="版本标题（缺省用 tag）")
    parser.add_argument("--channel", default="stable")
    parser.add_argument("--commit-sha", default=None)
    parser.add_argument("--asset-name", default=None, help="资产文件名（缺省 abyss-tools-<tag>.apk）")
    parser.add_argument(
        "--mirror-to-repo",
        default=None,
        help="（v0.7.0）同步发布 APK 到第二个仓库（如主开发仓 abyss-tool/Abyss-Tools）："
        "同 tag 建 Release + 上传同资产；通道清单（version.json 等）仍只写发布仓，"
        "镜像仓不产生任何通道文件。",
    )
    parser.add_argument(
        "--seed-file", type=Path, default=None,
        help="清单签名私钥（raw Ed25519 seed base64 单行；CI secret RELEASE_SIGNING_KEY 原文）。"
        "N-SEC-001（M1 起）：缺省必填，缺失即拒绝发布（fail-closed）。",
    )
    parser.add_argument(
        "--pubkey-file", type=Path, default=None,
        help="清单签名公钥文本（与客户端 TRUSTED_KEYS 一致；由 tools/publisher_pubkey.py "
        "从 Kotlin 源提取传入）。缺省必填，缺失即拒绝发布。",
    )
    args = parser.parse_args()

    if not TOKEN:
        die("RELEASE_TOKEN 未设置（需要具有 repo 权限的 PAT）")
    if not os.path.isfile(args.apk):
        die(f"APK 不存在：{args.apk}")

    # ── N-SEC-001（M1 起）：清单签名材料强制（fail-closed）──────────
    # 私钥/公钥缺失即拒绝发布 —— 「无签名也放行」的兼容后门不存在。
    if not args.seed_file or not args.pubkey_file:
        die("缺少清单签名材料：--seed-file / --pubkey-file 必须由发布流水线提供"
            "（RELEASE_SIGNING_KEY secret + tools/publisher_pubkey.py 提取的公钥）")
    if not args.seed_file.is_file() or not args.pubkey_file.is_file():
        die("清单签名材料文件不存在（seed / pubkey）")
    try:
        seed, keynum, _ = minisign_py.load_seed(
            args.seed_file.read_text(encoding="utf-8"),
            args.pubkey_file.read_text(encoding="utf-8"),
        )
    except minisign_py.MinisignError as e:
        die(f"清单签名材料校验失败：{e}")
    pub_text = args.pubkey_file.read_text(encoding="utf-8")

    version_name = args.tag.removeprefix("v").removeprefix("V")
    asset_name = args.asset_name or f"abyss-tools-{args.tag}.apk"

    # ── 快照（v0.7.0 加固）：构建产物复制到不可变临时路径，后续哈希 / 双仓
    # 上传全部消费快照 —— 构建目录里的源文件即使在脚本执行期间被改写
    # （缓存回写 / 并发任务），也不可能污染发布字节。
    import shutil
    import tempfile

    snapshot_fd, snapshot_path = tempfile.mkstemp(suffix=".apk", prefix="abyss-publish-")
    os.close(snapshot_fd)
    shutil.copyfile(args.apk, snapshot_path)
    args.apk = snapshot_path
    try:
        apk_sha = sha256_of(args.apk)
        apk_size = os.path.getsize(args.apk)
        _main_publish(args, version_name, asset_name, apk_sha, apk_size, seed, keynum, pub_text)
    finally:
        try:
            os.unlink(snapshot_path)
        except OSError:
            pass


def _main_publish(args, version_name: str, asset_name: str, apk_sha: str, apk_size: int,
                  seed: bytes, keynum: bytes, pub_text: str) -> None:
    published_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    today = datetime.now(timezone.utc).strftime("%Y-%m-%d")

    print(f"[publish] 版本 {version_name} (code {args.version_code}) · {asset_name}")
    print(f"[publish] sha256 = {apk_sha} · {apk_size} bytes")

    # ── 0. 通道预检（v0.7.1 加固）：versionCode 单调门禁与同 tag 重发拦截
    # 【前置到一切上传之前】—— 此前该检查在资产上传后才执行，被拦截时
    # 发布仓资产已被删除重传（v0.7.0 事故实证：同源码不同 SDK 依赖块
    # 字节的 APK 覆盖了已发布资产，制造资产↔清单摘要不一致）。
    cur = get_contents(TOKEN, "version.json", not_found_ok=True)
    import base64 as _b64

    if cur.get("content"):
        try:
            existing_version = json.loads(_b64.b64decode(cur["content"]).decode())
        except Exception:
            die("version.json 现存内容损坏 —— 拒绝覆盖（先人工排查发布仓）")
        existing_code = existing_version.get("versionCode", 0)
        existing_tag = existing_version.get("tag")
        # NB-24（tag / auto-release 双通道幂等）：合并触发 auto-release 完成
        # 发布后，owner 再按 README 流程补打同版本 tag 时，通道里已是同一
        # tag + 同一 versionCode 的发布成品 —— 这是「同一发布的重复触发」
        # 而非版本回退：摘要一致即优雅跳过（绝不重写通道 / 覆盖资产：
        # 同源码重构建的 APK 字节可能因 SDK 依赖块非确定性而不同，覆盖
        # 即制造资产↔清单不一致）。
        if existing_tag == args.tag and existing_code == args.version_code:
            existing_sha = (existing_version.get("download") or {}).get("sha256")
            if existing_sha and existing_sha != apk_sha:
                die(
                    f"同 tag 同 code 但通道 APK 摘要不一致"
                    f"（通道 {existing_sha} vs 本次 {apk_sha}）—— 同 tag 重发需人工清理"
                )
            print(
                f"[publish] ✓ v{version_name} (code {args.version_code}) 已在通道中发布"
                f"{'（APK 摘要一致）' if existing_sha else '（通道未登记摘要）'}"
                "—— 幂等跳过本次写通道（auto-release / tag 双通道收敛）"
            )
            return
        if args.version_code <= existing_code:
            die(
                f"versionCode 必须严格递增：通道现值 {existing_code}，"
                f"本次 {args.version_code} —— 防误发旧版本把 latest 拉回去"
            )
        if existing_tag == args.tag:
            die(f"tag {args.tag} 已在通道中发布过 —— 同 tag 重发需先人工清理")

    # ── N-ENG-010 发布说明质量门禁（B-05：与 validate_release_notes.py
    #    共用同一入口，发布侧 fail-closed —— notes 不合格 → 任何网络写
    #    发生之前拒绝，杜绝「先发布后补审」）
    notes_text = "\n".join(args.notes) if args.notes else ""
    try:
        notes_gate.validate(notes_text, args.tag.lstrip("v"))
    except SystemExit as e:
        # validate() 失败走 sys.exit(1) —— 统一转 die 语义并保留退出码
        if e.code:
            die(f"N-ENG-010 发布说明门禁未过（exit {e.code}）—— 拒绝发布")

    # ── 1. 发布仓创建 Release + 上传 APK（幂等，双仓复用）─────────────
    release_id = ensure_release_with_apk(
        repo=RELEASE_REPO,
        tag=args.tag,
        title=args.title,
        notes=args.notes,
        apk_path=args.apk,
        asset_name=asset_name,
    )
    # v0.7.0 加固：回读资产真实 digest，与快照摘要比对（fail-closed）
    verify_uploaded_asset(RELEASE_REPO, release_id, asset_name, apk_sha)
    download_url = f"https://github.com/{RELEASE_REPO}/releases/download/{args.tag}/{asset_name}"
    print(f"[publish] ✓ APK 资产已上传 → {download_url}")

    # ── 3. version.json（单调门禁已在上传前预检，此处只写）────────────
    import base64

    def put_manifest_signed(path: str, text: str, sha: str | None, message: str) -> None:
        """清单 + detached 签名相邻原子提交（N-SEC-001）。

        签名对象 = 写入字节本身（text.encode('utf-8')，无归一化）——客户端
        验签字节与远端字节恒一致；.minisig 紧随清单同 job 相邻提交。
        """
        sig = minisign_py.sign_message(
            seed, keynum, text.encode("utf-8"),
            "signature from abyss release key", path,
        )
        put_contents(TOKEN, path, text, sha, message)
        # .minisig 更新语义（v0.9.14 修）：文件已存在时（第二个及以后的签名版
        # 本），GitHub contents PUT 必须携带旧文件 blob sha，否则 422
        # "sha wasn't supplied" —— v0.9.14 发版即栽在此（v0.9.13 首建无 sha
        # 掩盖了该 bug）。首次发布（404 → not_found_ok 空 dict）不受影响。
        sig_existing = get_contents(TOKEN, f"{path}.minisig", not_found_ok=True)
        put_contents(
            TOKEN, f"{path}.minisig", sig, sig_existing.get("sha"),
            f"chore(channel): {path}.minisig detached 签名（N-SEC-001）[skip ci]",
        )

    version = {
        "schema": "abyss-version-v1",
        "versionName": version_name,
        "versionCode": args.version_code,
        "tag": args.tag,
        "publishedAt": published_at,
        "channel": args.channel,
        # B-05：notes 保留逐行结构（旧 "；" 单行压缩让逐行要点识别恒为 0，
        # 门禁形同虚设）。客户端 notes 为 String，多行文本直接展示。
        "notes": "\n".join(args.notes) if args.notes else None,
        "download": {
            "url": download_url,
            "sizeBytes": apk_size,
            "sha256": apk_sha,
        },
        "patch": None,
        "commitSha": args.commit_sha,
    }
    put_manifest_signed(
        "version.json",
        json.dumps(version, ensure_ascii=False, indent=2) + "\n",
        cur.get("sha"),
        f"chore(channel): version.json → {args.tag}（发布流水线）[skip ci]",
    )

    # ── 4. patches.json ────────────────────────────────────────────────
    cur_patches = get_contents(TOKEN, "patches.json", not_found_ok=True)
    try:
        patches = json.loads(base64.b64decode(cur_patches["content"]).decode())
    except Exception:
        patches = {"schema": "abyss-patches-v1", "patches": []}
    patches["schema"] = "abyss-patches-v1"
    patches["generatedAt"] = published_at
    patches["latestTag"] = args.tag
    put_manifest_signed(
        "patches.json",
        json.dumps(patches, ensure_ascii=False, indent=2) + "\n",
        cur_patches.get("sha"),
        f"chore(channel): patches.json latestTag → {args.tag} [skip ci]",
    )

    # ── 5. changelog.json ──────────────────────────────────────────────
    cur_log = get_contents(TOKEN, "changelog.json", not_found_ok=True)
    try:
        changelog = json.loads(base64.b64decode(cur_log["content"]).decode())
    except Exception:
        changelog = {"schema": "abyss-changelog-v1", "latest": None, "history": []}
    changelog["schema"] = "abyss-changelog-v1"
    changelog["generatedAt"] = published_at
    if changelog.get("latest"):
        changelog.setdefault("history", []).insert(0, changelog["latest"])
    changelog["latest"] = {
        "versionName": version_name,
        "versionCode": args.version_code,
        "tag": args.tag,
        "date": today,
        "title": args.title or f"{args.tag} —— {args.notes[0] if args.notes else '例行发布'}",
        "notes": args.notes,
        # 已带要点前缀的行不重复加（auto-release 结构化回退自带 "- "）
        "markdown": ("\n".join(
            (n if n.lstrip().startswith(("- ", "* ")) else f"- {n}") for n in args.notes
        )) if args.notes else None,
        "releaseUrl": f"https://github.com/{RELEASE_REPO}/releases/tag/{args.tag}",
    }
    changelog["history"] = changelog.get("history", [])[:20]
    put_manifest_signed(
        "changelog.json",
        json.dumps(changelog, ensure_ascii=False, indent=2) + "\n",
        cur_log.get("sha"),
        f"chore(channel): changelog.json 置顶 {args.tag} [skip ci]",
    )

    # ── 6. 写后自检（回读三份清单 + 签名，防半写 / 错分支状态）────────
    for path_ in ("version.json", "patches.json", "changelog.json"):
        back = get_contents(TOKEN, path_, not_found_ok=True)
        if not back.get("content"):
            die(f"写后自检失败：{path_} 回读为空")
        try:
            raw_bytes = base64.b64decode(back["content"])
            data = json.loads(raw_bytes.decode())
        except Exception:
            die(f"写后自检失败：{path_} 回读内容无法解析")
        # N-SEC-001：回读签名并对回读字节验签 —— 通道终态必须「清单 ↔ 签名」
        # 逐字节配对（任何人手改清单而签名未同步，发布流水线当场拦截）。
        sig_back = get_contents(TOKEN, f"{path_}.minisig", not_found_ok=True)
        if not sig_back.get("content"):
            die(f"写后自检失败：{path_}.minisig 回读为空")
        try:
            sig_text = base64.b64decode(sig_back["content"]).decode("utf-8")
        except Exception:
            die(f"写后自检失败：{path_}.minisig 回读内容无法解析")
        if not minisign_py.verify(pub_text, sig_text, raw_bytes):
            die(f"写后自检失败：{path_} 回读字节与 .minisig 验签不符 —— 拒绝发布")
        if path_ == "version.json":
            if data.get("tag") != args.tag or data.get("versionCode") != args.version_code:
                die(f"写后自检失败：version.json 回读 tag/code 与本次发布不符（{data.get('tag')} / {data.get('versionCode')}）")
            if data.get("download", {}).get("sha256") != apk_sha:
                die("写后自检失败：version.json 回读摘要与本次 APK 不符")
        elif path_ == "patches.json":
            if data.get("latestTag") != args.tag:
                die(f"写后自检失败：patches.json latestTag ≠ {args.tag}")
        else:
            if not data.get("latest") or data["latest"].get("tag") != args.tag:
                die(f"写后自检失败：changelog.json latest ≠ {args.tag}")
        print(f"[publish] ✓ 写后自检通过 {path_}")


    # ── 7. 主开发仓镜像发布（v0.7.0；v0.7.1 调序：置于通道三件套与自检
    # 【之后】）—— 主仓 Release 会顺带创建本仓 tag，tag 推送会触发
    # release.yml；此时 version.json 已落盘，release.yml 的「已发布检测」
    # 能读到最新通道状态并优雅跳过（若镜像在前，则触发时通道还是旧值，
    # 检测失效 → 双流水线互相踩踏 —— v0.7.0 事故根因）。
    if args.mirror_to_repo:
        mirror_release_id = ensure_release_with_apk(
            repo=args.mirror_to_repo,
            tag=args.tag,
            title=args.title,
            notes=args.notes,
            apk_path=args.apk,
            asset_name=asset_name,
        )
        # 加固：镜像资产同样回读比对（与发布仓字节级一致才算双仓完成）
        verify_uploaded_asset(args.mirror_to_repo, mirror_release_id, asset_name, apk_sha)
        print(
            f"[publish] ✓ 主仓镜像发布完成 → "
            f"https://github.com/{args.mirror_to_repo}/releases/tag/{args.tag}"
        )

    print(f"[publish] ✓ 发布完成：{download_url}")
    print(f"[publish] ✓ version.json / patches.json / changelog.json 已同步（含写后自检）")


if __name__ == "__main__":
    main()
