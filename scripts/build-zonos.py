#!/usr/bin/env python3
"""Build the pinned ZONOS3-Mini CPU worker as an isolated Android PIE or host probe."""
import argparse
import json
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / "zonos.lock.json").read_text(encoding="utf-8"))
SOURCE = ROOT / "vendor/zonos3"


def run(*args):
    subprocess.run(args, cwd=ROOT, check=True)


def revision(directory):
    return subprocess.check_output(["git", "-C", directory, "rev-parse", "HEAD"],
                                   text=True).strip()


def prepare_sources():
    pin = LOCK["runtime"]
    if not (SOURCE / ".git").is_dir():
        run("git", "init", "-q", SOURCE)
    if subprocess.run(["git", "-C", SOURCE, "rev-parse", "--verify", "--quiet", "HEAD"],
                      stdout=subprocess.DEVNULL).returncode:
        run("git", "-C", SOURCE, "fetch", "--depth=1", "--no-tags",
            "https://github.com/Zyphra/ZONOS3-Mini.git", pin)
        run("git", "-C", SOURCE, "checkout", "-q", "--detach", pin)
    if revision(SOURCE) != pin:
        raise SystemExit("Different ZONOS3 checkout in vendor/zonos3. Keep local changes separate.")
    run("git", "-C", SOURCE, "diff", "--quiet", "--ignore-submodules=all", "HEAD")
    ggml = SOURCE / "servers/ggml/ggml"
    if not (ggml / ".git").exists():
        run("git", "-C", SOURCE, "submodule", "update", "--init", "--depth=1", "servers/ggml/ggml")
    if revision(ggml) != LOCK["ggml"]:
        raise SystemExit("Unexpected ggml revision")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.getenv("ANDROID_NDK_HOME"))
    parser.add_argument("--host", action="store_true", help="Use a desktop C++17 toolchain and Ninja")
    parser.add_argument("--jobs", type=int, default=min(4, os.cpu_count() or 1))
    args = parser.parse_args()
    if not args.host and not args.ndk:
        parser.error("Set ANDROID_NDK_HOME, pass --ndk, or request --host")
    prepare_sources()
    build = ROOT / "build" / ("zonos-host" if args.host else "zonos-arm64-v8a")
    options = []
    if not args.host:
        ndk = args.ndk.resolve()
        options = ["-DCMAKE_TOOLCHAIN_FILE=" + str(ndk / "build/cmake/android.toolchain.cmake"),
                   "-DANDROID_ABI=arm64-v8a", "-DANDROID_PLATFORM=android-29", "-DANDROID_STL=c++_static"]
    run("cmake", "-S", ROOT / "native/zonos", "-B", build, "-G", "Ninja",
        "-DCMAKE_BUILD_TYPE=Release", *options)
    run("cmake", "--build", build, "--target", "pocket_zonos", "--parallel", str(args.jobs))
    if args.host:
        print("Host executable:", build / ("pocket_zonos.exe" if os.name == "nt" else "pocket_zonos"))
        return
    tools = next((ndk / "toolchains/llvm/prebuilt").glob("*/bin"))
    dest = ROOT / "app/src/main/jniLibs/arm64-v8a/libpocket_zonos.so"
    dest.parent.mkdir(parents=True, exist_ok=True)
    output = build / "stripped.so"
    run(tools / ("llvm-strip.exe" if os.name == "nt" else "llvm-strip"),
        "--strip-all", "-o", output, build / dest.name)
    run(tools / ("llvm-readelf.exe" if os.name == "nt" else "llvm-readelf"),
        "--program-headers", "--dynamic", output)
    output.chmod(0o755)
    output.replace(dest)
    print("Installed", dest)


if __name__ == "__main__":
    main()
