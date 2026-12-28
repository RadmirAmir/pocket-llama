"""Build the pinned Windows-to-Android toolchain output or verify its two CI files."""
import argparse
import json
from pathlib import Path
import subprocess
import sys

from pinned_download import fetch
import tinyasr_assets


ROOT = Path(__file__).resolve().parents[1]
CLI = ROOT / "native/tinyasr"


def build(tools, upstream):
    lock = json.loads((CLI / "tinyasr.lock.json").read_text(encoding="utf-8"))
    tools.mkdir(parents=True, exist_ok=True)
    for item in lock["tool_archives"]:
        url = item["url"]
        archive = fetch(url, tools / url.rsplit("/", 1)[-1], item["sha256"], timeout=300)
        # The NDK and both Rust sysroots are unpacked only after SHA-256 verification.
        subprocess.run(["tar.exe", "-xf", archive, "-C", tools], check=True)
    out = ROOT / tinyasr_assets.OUT
    # The normal builder checks the pinned upstream tree, interpreter, PIE and page size.
    subprocess.run([sys.executable, "-B", CLI / "build.py",
                    "--tools", tools, "--upstream", upstream, "--out", out,
                    "--source-zip", out / "tinyasr-source.zip"], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify-only", action="store_true")
    parser.add_argument("--tools", type=Path)
    parser.add_argument("--upstream", type=Path)
    args = parser.parse_args()
    if not args.verify_only:
        if not args.tools or not args.upstream:
            parser.error("Specify --tools and --upstream or --verify-only")
        build(args.tools.resolve(), args.upstream.resolve())
    # Use the same verification for locally built and downloaded artifacts.
    for check in (tinyasr_assets.native, tinyasr_assets.source):
        print("Verified", check(ROOT).name)


if __name__ == "__main__":
    main()
