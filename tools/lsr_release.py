#!/usr/bin/env python3
"""LSR 应用内更新发布脚本（GitHub Releases 通道）。

只在本机生成要上传的文件，不碰服务器、不依赖原作者的 app_release.py 路径：

  dist/release/lsr-app-<versionCode>.apk   附件名固定 ASCII（避免中文 URL 编码问题）
  dist/release/update.signed               签名清单（APP 真正读取的文件）
  dist/release/update.json                 未签名明文，仅排查用

用法：
  # 1) 首次生成签名密钥（已生成在 .tools/release-key/，勿提交、勿丢失）
  python3 tools/update_sign.py keys

  # 2) 出包后生成清单（notes 用 \\n 换行；--force 表示低于该版必须更新）
  python3 tools/lsr_release.py \\
      --apk android-app/build/LSR.apk \\
      --notes "1. 修复接力换指后视角自愈计时\\n2. 合入 iOS 光标拖动修复" \\
      [--rollout 100] [--force] [--min 38] [--quark "https://pan.quark.cn/s/xxx"]

  # 3) 按打印的步骤把两个文件传到同一个 GitHub Release（tag 用 v<versionName>）。
  #    装了 gh 并 gh auth login 后可加 --gh 自动建正式 Release（不能是草稿/预发布，
  #    否则 releases/latest/download 固定地址拿不到 update.signed）。

清单字段对应 Update.java：android.{code,version,min,rollout,sdk,path,size,sha256,notes}。
seq 默认取 versionCode（单调递增、防旧清单回滚），可用 --seq 覆盖。
"""
import argparse
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))
import update_sign  # noqa: E402

BT = ROOT / ".tools/android/bt"
SDK_MIN = 26
OUT = ROOT / "dist/release"


def tool(name: str) -> Path:
    hits = list(BT.rglob(name))
    if not hits:
        sys.exit(f"找不到 {name}（.tools 工具链是否已下载？）")
    return next(p for p in hits if p.is_file())


def apk_info(apk: Path):
    out = subprocess.run([str(tool("aapt2")), "dump", "badging", str(apk)],
                        check=True, capture_output=True, text=True).stdout
    m = re.search(r"name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", out)
    if not m:
        sys.exit("读不到 APK 包名/版本")
    pkg, code, version = m.group(1), int(m.group(2)), m.group(3)
    if pkg != "com.lsr.keymapper":
        sys.exit(f"包名不对：{pkg}（应为 com.lsr.keymapper）")
    return code, version


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--apk", required=True, type=Path)
    ap.add_argument("--notes", default="")
    ap.add_argument("--rollout", type=int, default=100, help="灰度百分比 0..100，默认全量")
    ap.add_argument("--min", type=int, default=0, help="低于该 versionCode 必须更新；0 = 不强制")
    ap.add_argument("--force", action="store_true", help="强制到本版（min=当前 code）")
    ap.add_argument("--seq", type=int, default=0, help="清单序号，默认用 versionCode")
    ap.add_argument("--sdk", type=int, default=SDK_MIN)
    ap.add_argument("--quark", default="", help="可选：夸克网盘分享链接（下载失败兜底）")
    ap.add_argument("--quark-code", default="", help="夸克提取码")
    ap.add_argument("--gh", action="store_true", help="已登录 gh 时自动创建正式 Release 并上传")
    ap.add_argument("--tag", default="", help="Release tag，默认 v<version> 去掉中文（如 v2.0.8-39）")
    ap.add_argument("--repo", default="", help="GitHub 仓库 owner/name（--gh 用；默认读 Update.java 的 GH_REPO）")
    args = ap.parse_args()

    apk = args.apk.resolve()
    if not apk.is_file():
        sys.exit(f"APK 不存在：{apk}")
    if not (update_sign.KEYS / "main.pem").exists():
        sys.exit("缺少签名私钥，先执行：python3 tools/update_sign.py keys")
    if not 0 <= args.rollout <= 100:
        sys.exit("--rollout 要在 0..100")

    code, version = apk_info(apk)
    min_code = code if args.force else args.min
    seq = args.seq or code
    data = apk.read_bytes()
    sha = hashlib.sha256(data).hexdigest()
    asset = f"lsr-app-{code}.apk"

    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / asset).write_bytes(data)

    manifest = {
        "seq": seq,
        "android": {
            "code": code,
            "version": version,
            "min": min_code,
            "rollout": args.rollout,
            "sdk": args.sdk,
            "path": asset,
            "size": len(data),
            "sha256": sha,
            "notes": args.notes.replace("\\n", "\n"),
        },
    }
    if args.quark.startswith("https://pan.quark.cn/"):
        manifest["quark"] = args.quark
        if args.quark_code:
            manifest["quarkCode"] = args.quark_code
    elif args.quark:
        sys.exit("--quark 必须是 https://pan.quark.cn/ 开头的链接")

    raw = json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8")
    sealed = update_sign.seal(raw, update_sign.KEYS / "main.pem")
    (OUT / "update.json").write_bytes(raw + b"\n")
    (OUT / "update.signed").write_bytes(sealed)

    # 自检：用内置公钥/私钥验证一遍，避免发出去所有手机都验签失败
    pub = update_sign.public(update_sign.KEYS / "main.pem")
    if update_sign.unseal(sealed, [pub]) != raw:
        sys.exit("签名自检失败")

    repo = args.repo
    if not repo:
        m = re.search(r'GH_REPO = "([^"]+)"', (ROOT / "android-app/src/com/lsr/keymapper/Update.java").read_text("utf-8"))
        repo = m.group(1) if m else ""

    print(f"版本 {version} (code {code})，seq={seq}，强制线 min={min_code}，灰度 {args.rollout}%")
    print(f"大小 {len(data):,} B  sha256 {sha}")
    print(f"产物目录：{OUT}")
    print()
    tag = args.tag or "v" + re.sub(r"-+", "-", re.sub(r"[^\w.\-]", "", version.replace("测试", "-"))).strip("-")
    if args.gh:
        if "CHANGE_ME" in repo or "/" not in repo:
            sys.exit("用 --repo owner/name 指定仓库，或先改 Update.java 的 GH_REPO")
        cmd = ["gh", "release", "create", tag,
               str(OUT / asset), str(OUT / "update.signed"),
               "--repo", repo, "--title", version,
               "--notes", args.notes.replace("\\n", "\n") or version]
        print("执行：", " ".join(cmd))
        subprocess.run(cmd, check=True)
        print("已发布。确认 Release 是 Latest（非草稿/预发布）。")
    else:
        print("手动发布：")
        print(f"  1. 打开 https://github.com/{repo or '<owner>/<repo>'}/releases/new")
        print(f"  2. Tag 填 {tag}，标题填 {version}，不要勾 Draft/Prerelease")
        print(f"  3. 附件上传这两个文件（文件名不要改）：")
        print(f"       {OUT / asset}")
        print(f"       {OUT / 'update.signed'}")
        print("  4. 发布后验证固定地址能下载：")
        print(f"       https://github.com/{repo or '<owner>/<repo>'}/releases/latest/download/update.signed")
        print()
        print("或登录 gh 后自动发布： gh auth login ，再追加 --gh --repo <owner>/<repo>")


if __name__ == "__main__":
    main()
