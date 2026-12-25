#!/usr/bin/env python3
"""Sample Pocket's processes on one already connected Android device.

Run the app yourself. This probe never installs, starts, stops or unlocks it.
ADB may select one device via ANDROID_SERIAL. Only numbers and allowlisted
device attributes enter the JSON. A sample is invalid if the process set
changes during collection. PSS readings are sequential, not an atomic peak.
"""
import argparse
import json
import re
import subprocess
import time


class ProbeUnavailable(Exception):
    """Keep transport output, device addresses and raw dumps out of reports."""


def shell(*args):
    try:
        return subprocess.check_output(
            ["adb", "shell", *args], stderr=subprocess.DEVNULL, timeout=15,
            text=True, encoding="utf-8", errors="replace",
        ).strip()
    except (OSError, subprocess.SubprocessError):
        raise ProbeUnavailable("Check the selected ADB device and Android shell permissions") from None


def number(text, pattern):
    match = re.search(pattern, text, re.MULTILINE)
    return int(match[1]) if match else None


def identity(package):
    if not re.fullmatch(r"dev\.pocketllama(?:\.[a-z][a-z0-9_]*)*", package):
        raise ProbeUnavailable("Expected a Pocket Llama package ID")
    user = shell("am", "get-current-user")
    if not re.fullmatch("[0-9]+", user):
        raise ProbeUnavailable("Cannot determine the current Android user")
    packages = shell("pm", "list", "packages", "-U", "--show-versioncode", "--user", user, package)
    for line in packages.splitlines():
        if line.split()[:1] == ["package:" + package]:
            uid = number(line, r"\buid:(\d+)\b")
            if uid is not None and uid // 100000 == int(user) and uid % 100000 >= 10000:
                return uid, number(line, r"\bversionCode:(\d+)\b")
    raise ProbeUnavailable("Package missing for the active Android user or UID unavailable")


def processes(uid):
    # PID and UID only. No process names, launch arguments, tasks or file paths.
    listing = shell("ps", "-A", "-o", "PID,UID")
    rows = re.findall(r"^\s*(\d+)[ \t]+(\d+)\s*$", listing, re.MULTILINE)
    if not rows:
        raise ProbeUnavailable("Device ps needs numeric PID and UID columns")
    return {int(pid) for pid, owner in rows if int(owner) == uid}


def read_pss(text, pid):
    # Android 10 uses TOTAL. Newer releases distinguish TOTAL PSS and TOTAL RSS.
    if number(text, r"\bMEMINFO in pid (\d+)\b") != pid:
        return None
    return number(text, r"^[ \t]*TOTAL(?: PSS)?:[ \t]+(\d+)\b")


def optional(*args):
    try:
        return shell(*args)
    except ProbeUnavailable:
        return ""


def snapshot(uid):
    before = processes(uid)
    pss = []
    for pid in sorted(before):
        detail = optional("dumpsys", "meminfo", "-s", str(pid))
        pss.append(read_pss(detail, pid))
    after = processes(uid)
    system = shell("cat", "/proc/meminfo")
    thermal = optional("dumpsys", "thermalservice")
    if not before:
        state = "no-process"
    elif before != after:
        state = "process-change"
    elif any(value is None or value <= 0 for value in pss):
        state = "incomplete"
    else:
        state = "ok"
    return {
        "state": state, "processCount": len(before),
        "appPssKiB": sum(pss) if state == "ok" else None,
        "availableKiB": number(system, r"^MemAvailable:\s*(\d+)\s+kB"),
        "thermalStatus": number(thermal, r"^[ \t]*Thermal Status:\s*([0-6])\s*$"),
    }


def prop(name):
    value = optional("getprop", name)
    return value if re.fullmatch(r"[A-Za-z0-9_ +.-]{1,64}", value) else None


def report(package, duration=0, interval=5):
    uid, version = identity(package)
    device = {
        "package": package, "versionCode": version,
        "sdk": number(shell("getprop", "ro.build.version.sdk"), r"^(\d+)$"),
        "abi": prop("ro.product.cpu.abi"), "model": prop("ro.product.model"),
        "chip": prop("ro.soc.model") or prop("ro.board.platform"),
        "emulatorFlag": any(prop(p) == "1" for p in ("ro.kernel.qemu", "ro.boot.qemu")),
        "pageBytes": number(optional("getconf", "PAGE_SIZE"), r"^(\d+)$"),
        "totalKiB": number(shell("cat", "/proc/meminfo"), r"^MemTotal:\s*(\d+)\s+kB"),
    }
    samples = []
    start = time.monotonic()
    while True:
        then = time.monotonic()
        row = snapshot(uid)
        now = time.monotonic()
        row.update(atMs=round((then - start) * 1000), collectionMs=round((now - then) * 1000))
        samples.append(row)
        wait = max(0, interval - (now - then))
        if now + wait - start > duration:
            break
        time.sleep(wait)
    valid = [r["appPssKiB"] for r in samples if r["state"] == "ok"]
    return {"device": device, "samples": samples,
            "validSamples": len(valid), "maxObservedPssKiB": max(valid, default=None)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", required=True, help="Installed Pocket Llama package ID")
    parser.add_argument("--seconds", type=int, default=0, help="0 for one reading, up to 3600")
    parser.add_argument("--interval", type=int, default=5, help="Seconds between starts, 3 to 300")
    args = parser.parse_args()
    if not 0 <= args.seconds <= 3600 or not 3 <= args.interval <= 300:
        parser.error("Use 0–3600 seconds and a 3–300 second interval")
    try:
        result = report(args.package, args.seconds, args.interval)
    except ProbeUnavailable as error:
        parser.exit(2, str(error) + "\n")
    print(json.dumps(result, ensure_ascii=True))
    return 0 if result["validSamples"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
