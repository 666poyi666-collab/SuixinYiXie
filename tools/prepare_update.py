"""Prepare a private tablet release, optionally delivering the verified bytes to a synced vault."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

APP = "local.poyi.handnote"
MAX_BYTES = 64 * 1024 * 1024


def toolchain():
    root = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not root:
        root = Path(os.environ["LOCALAPPDATA"]) / "Android" / "Sdk"
    root = Path(root) / "build-tools"
    return max((x for x in root.iterdir() if re.fullmatch(r"\d+\.\d+\.\d+", x.name)),
               key=lambda item: tuple(map(int, item.name.split("."))))


def inspect(apk, tools):
    with zipfile.ZipFile(apk) as package:
        if any(name.endswith((".pdf", ".ink.json", ".jks", ".keystore", ".pem"))
               or name in {"assets/book.json", "assets/strokes.json"} for name in package.namelist()):
            raise ValueError("禁止分发样本或私有文件")
    signs = subprocess.check_output([str(tools / ("apksigner.bat" if os.name == "nt" else "apksigner")),
                                     "verify", "--print-certs", apk.name], cwd=apk.parent)
    fingerprints = re.findall(rb"certificate SHA-256 digest: ([a-f0-9]{64})", signs)
    aapt = str(tools / ("aapt.exe" if os.name == "nt" else "aapt"))
    badging = subprocess.check_output([aapt, "dump", "badging", apk.name], cwd=apk.parent)
    info = re.search(rb"package: name='([^']+)' versionCode='(\d+)' versionName='([\d.]+)'", badging)
    if not fingerprints or not info or info[1].decode() != APP:
        raise ValueError("应用标识或签名不符")
    name = info[3].decode()
    if not re.fullmatch(r"\d{1,4}\.\d{1,4}\.\d{1,4}", name):
        raise ValueError("版本名必须为三段数字")
    return int(info[2]), name, fingerprints


def publish_file(target, content, replace=False):
    if target.exists():
        if target.read_bytes() == content:
            return
        if not replace:
            raise ValueError("同名文件内容不同，停止")
    with tempfile.NamedTemporaryFile(dir=target.parent, prefix=".sxxy-", suffix=".part", delete=False) as temp:
        temp.write(content)
        temp.flush()
        os.fsync(temp.fileno())
    os.replace(temp.name, target)
    if target.read_bytes() != content:
        raise OSError("分发回读不一致")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--previous", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--notes", required=True)
    parser.add_argument("--channel", choices=["preview", "stable"], default="preview")
    parser.add_argument("--deliver-to", type=Path, help="已授权的同步库根目录。省略时只生成本地文件")
    args = parser.parse_args()
    if not (1 <= len(args.notes.strip()) <= 330) or re.search(r"[\x00-\x08\x0b-\x1f\u202a-\u202e\u2066-\u2069]", args.notes):
        raise ValueError("请提供简短的更新说明")
    if not 0 < args.apk.stat().st_size <= MAX_BYTES:
        raise ValueError("安装包超出范围")
    tools = toolchain()
    with tempfile.TemporaryDirectory() as tmp:
        data = args.apk.read_bytes()
        new = Path(tmp) / "new.apk"
        new.write_bytes(data)
        previous = Path(tmp) / "old.apk"
        shutil.copyfile(args.previous, previous)
        code, version, signer = inspect(new, tools)
        old_code, old_name, original = inspect(previous, tools)
        if signer != original or code <= old_code or version == old_name:
            raise ValueError("需要同签名且递增版本的安装包")
    digest = hashlib.sha256(data).hexdigest()
    name = f"sxxy-{code}-{digest[:12]}.apk"
    meta = dict(schema=1, package=APP, versionCode=code, versionName=version, channel=args.channel,
                bytes=len(data), sha256=digest, notes=args.notes.strip())
    raw = (json.dumps(meta, ensure_ascii=False, indent=2) + "\n").encode()
    targets = [args.output.resolve()]
    if args.deliver_to:
        root = args.deliver_to.resolve(strict=True)
        if not (root / ".obsidian").is_dir():
            raise ValueError("不是 Obsidian 库")
        delivery = root / ".sxxy-updates"
        if delivery.resolve().parent != root:
            raise ValueError("分发目录必须位于指定仓库内")
        targets.append(delivery)
    for folder in targets:
        folder.mkdir(parents=True, exist_ok=True)
        index = folder / "latest.json"
        if any(folder.glob("*sync-conflict*")):
            raise ValueError("更新目录中出现同步冲突，先保留并核对")
        if index.exists():
            old = json.loads(index.read_text("utf8"))
            if old.get("package") != APP or (old["versionCode"] >= code and old != meta):
                raise ValueError("拒绝退版或替换同版本的不同内容")
        publish_file(folder / name, data)
        publish_file(index, raw, replace=True)
        print(folder.name, version, name, digest)


if __name__ == "__main__":
    main()
