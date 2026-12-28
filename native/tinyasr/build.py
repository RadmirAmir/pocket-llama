#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build the standalone TinyASR CLI offline. No Android app or Cargo registry needed."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
LOCK = json.loads((HERE / "tinyasr.lock.json").read_text("utf-8"))
WINDOWS = "x86_64-pc-windows-msvc"
TARGET = LOCK["target"]


def sha(data):
    return hashlib.sha256(data).hexdigest()


def sources(root):
    files = [root / f for f in ("README.md", "LICENSE", "Cargo.toml")]
    for name in ("src", "include"):
        files.extend(p for p in (root / name).rglob("*") if p.is_file())
    entries = {p.relative_to(root).as_posix(): p.read_bytes() for p in files}
    fingerprint = sha(b"".join(k.encode() + b"\0" + bytes.fromhex(sha(entries[k]))
                               for k in sorted(entries)))
    return entries, fingerprint


def package(dest, src, tools):
    files = {"upstream/" + k: v for k, v in src.items()}
    files["COPYING"] = src["LICENSE"]
    for name in ("build.py", "main.rs", "README.md", "tinyasr.lock.json", "smoke.py"):
        files[name] = (HERE / name).read_bytes().replace(b"\r\n", b"\n")
    std = tools / f"rust-std-{LOCK['rust']}-{TARGET}"
    for name in ("COPYRIGHT", "LICENSE-APACHE", "LICENSE-MIT"):
        files["notices/rust/" + name] = (std / name).read_bytes()
    ndk = tools / ("android-ndk-" + LOCK["ndk"])
    for name in ("NOTICE", "NOTICE.toolchain"):
        files["notices/ndk/" + name] = (ndk / name).read_bytes()
    dest.parent.mkdir(exist_ok=True, parents=True)
    with zipfile.ZipFile(dest, "w") as z:
        for name in sorted(files):
            entry = zipfile.ZipInfo(name)
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            z.writestr(entry, files[name], compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    print(f"{dest.name} SHA-256 {sha(dest.read_bytes())}", flush=True)


def check_elf(readelf, binary):
    report = subprocess.check_output(
        [readelf, "-h", "-l", "-d", "--wide", binary], encoding="utf-8")
    loads = [line.split() for line in report.splitlines() if line.lstrip().startswith("LOAD ")]
    if (not re.search(r"Type:\s+DYN", report) or "AArch64" not in report
            or "/system/bin/linker64" not in report or "PIE" not in report
            or "TEXTREL" in report or not loads):
        raise RuntimeError("Expected an Android AArch64 PIE with no text relocations")
    for fields in loads:
        if (int(fields[-1], 0) < LOCK["page_size"]
                or (int(fields[1], 0) - int(fields[2], 0)) % LOCK["page_size"]
                or ("W" in "".join(fields[6:-1]) and "E" in "".join(fields[6:-1]))):
            raise RuntimeError(f"Invalid LOAD alignment or permissions: {fields}")
    binary.with_suffix(".readelf.txt").write_text(report, encoding="utf-8")
    print("AArch64 PIE, LOAD byte alignment:", [int(row[-1], 0) for row in loads])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, default=HERE / "upstream")
    parser.add_argument("--tools", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--host", action="store_true", help="build and unit-test Windows x64 instead")
    parser.add_argument("--source-zip", type=Path)
    parser.add_argument("--modified", action="store_true", help="permit locally modified upstream")
    args = parser.parse_args()
    tools, src, out = (p.resolve() for p in (args.tools, args.upstream, args.out))
    out.mkdir(exist_ok=True, parents=True)
    entries, digest = sources(src)
    pin = LOCK["upstream"]
    if digest != pin["source_sha256"] or len(entries) != pin["files"]:
        if not args.modified:
            raise SystemExit(f"Unexpected upstream fingerprint {digest}. Check revision and LF endings.")
        print("Building locally modified TinyASR", digest)
    if args.source_zip:
        package(args.source_zip, entries, tools)

    rust = LOCK["rust"]
    compiler = tools / f"rustc-{rust}-{WINDOWS}" / "rustc/bin/rustc.exe"
    target = WINDOWS if args.host else TARGET
    std = tools / f"rust-std-{rust}-{target}" / f"rust-std-{target}"
    version = subprocess.check_output([compiler, "--version"], encoding="utf-8")
    if version.split()[1] != rust:
        raise SystemExit("Rust version does not match lock")
    # rustc applies the last matching prefix. The source archive nests upstream in HERE.
    common = [compiler, "--target", target, "--sysroot", std, "--edition=2024",
              "--remap-path-prefix", f"{HERE}=cli", "--remap-path-prefix", f"{src}=upstream",
              "--remap-path-prefix", f"{out}=target", "-Copt-level=3", "-Ccodegen-units=1",
              "-Cdebuginfo=0"]
    if not args.host:
        common.append("-Cpanic=abort")
    env = dict(os.environ, TEMP=str(out), TMP=str(out), CARGO_MANIFEST_DIR=str(src),
               SOURCE_DATE_EPOCH="0")
    # Keep the whole Rust dependency graph confined to the command-line executable.
    library = out / "libtinyasr.rlib"
    subprocess.run([*common, "--crate-type=rlib", "--crate-name=tinyasr",
                    "--cfg", 'feature="std"', src / "src/lib.rs", "-o", library],
                   cwd=out, env=env, check=True)
    binary = out / ("tinyasr_cli.exe" if args.host else "libtinyasr_cli.so")
    link = ["--crate-name=tinyasr_cli", "--extern", f"tinyasr={library}", HERE / "main.rs"]
    extra = []
    if args.host:
        extra.append("-Clink-arg=/Brepro")
    else:
        llvm = tools / ("android-ndk-" + LOCK["ndk"]) / "toolchains/llvm/prebuilt/windows-x86_64/bin"
        extra += [f"-Clinker={llvm / 'clang.exe'}", f"-Clink-arg=--target={TARGET}{LOCK['api']}",
                  "-Crelocation-model=pic", "-Clink-arg=-pie",
                  "-Clink-arg=-Wl,-z,relro,-z,now,-z,noexecstack,--build-id=sha1",
                  f"-Clink-arg=-Wl,-z,max-page-size={LOCK['page_size']},-z,common-page-size={LOCK['page_size']}"]
    subprocess.run([*common, *link, "-Cstrip=symbols", *extra, "-o", binary],
                   cwd=out, env=env, check=True)
    if args.host:
        # Unit tests do not call the decoder; use the same DLL-free rlib.
        test = out / "tinyasr_tests.exe"
        subprocess.run([*common, "--test", *link, "-o", test],
                       cwd=out, env=env, check=True)
        subprocess.run([test], cwd=out, env=env, check=True)
    else:
        check_elf(llvm / "llvm-readelf.exe", binary)
    print(f"{binary.name} SHA-256 {sha(binary.read_bytes())}", flush=True)


if __name__ == "__main__":
    main()
