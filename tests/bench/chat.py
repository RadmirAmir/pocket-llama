#!/usr/bin/env python3
"""Exercise installed local GGUF candidates with the production streaming Java chat client."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import statistics
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from model_test_host import generation_flags, peak_kib, serve, verify_model  # noqa: E402


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def save(path, payload):
    path.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def compile_client(args):
    src = ROOT / "app/src/main/java/dev/pocketllama"
    classes = args.out / "classes"
    classes.mkdir(exist_ok=True)
    subprocess.run([
        "javac", "--release", "11", "-encoding", "UTF-8", "-d", classes, "-cp", args.jar,
        *sorted((src / "core").glob("*.java")), src / "ChatApi.java", HERE / "mobile/ChatProbe.java",
    ], check=True)
    return os.pathsep.join(map(str, [classes, args.jar]))


def score(task, reply, relaxed=False):
    """A strict pattern match, plus an exploratory measure relaxing selected surface forms."""
    if task["id"] != reply["task"]:
        raise ValueError("Chat test order has changed")
    content = reply["answer"].strip().lower()
    expected = task["must"]
    if relaxed:
        # Post-hoc sensitivity check. Keep the exclusion list, citations and all other
        # task rules. This is no substitute for an independent factuality assessment.
        if task["id"].startswith(("sum-", "time-", "invoice-")):
            # Require the last number to be the requested answer.
            number = expected[0].strip("^$")
            expected = [rf"(?<![\d.,-]){number}(?!\d)[^\d]*$"]
        elif task["id"] == "absent-ru":
            expected = [r"\bне указан[ао]?\b|\bотсутствует\b"]
        elif task["id"] == "absent-en":
            expected = [r"\bnot specified\b"]
        elif task["id"].startswith("evidence-"):
            expected = [r"\b42(?:[\s,]?000|\s+(?:тысячи|thousand))\b", r"\[s2\]"]
    return (reply["finish"] == "stop" and not reply["reasoning"] and "<think" not in content
            and all(re.search(expr, content) for expr in expected)
            and not any(re.search(expr, content) for expr in task["avoid"]))


def summarize(tasks, row):
    answers = row["answers"]
    for task, reply in zip(tasks, answers, strict=True):
        reply["pass"] = score(task, reply)
        reply["relaxed"] = score(task, reply, relaxed=True)
    counts = {"ru": 0, "en": 0, "calculation": 0, "extraction": 0, "relaxed": 0}
    for answer in answers:
        if answer["pass"]:
            name, lang = answer["task"].split("-")
            counts[lang] += 1
            counts["calculation" if name in ("time", "sum") else "extraction"] += 1
        counts["relaxed"] += int(answer["relaxed"])
    row.update(counts)


def resident_kib(pid):
    # The kernel's high water mark includes mapped GGUF pages. Record the
    # anonymous and file-backed parts separately once the server is warm.
    if platform.system() != "Linux":
        return {}
    sample = {}
    fields = {"RssAnon:": "anonKiB", "RssFile:": "fileKiB", "VmSwap:": "swapKiB"}
    for line in Path(f"/proc/{pid}/status").read_text(encoding="ascii", errors="replace").splitlines():
        parts = line.split()
        if len(parts) == 3 and parts[0] in fields and parts[2] == "kB":
            sample[fields[parts[0]]] = int(parts[1])
    return sample


def evaluate(args, cp, name, path, pin, trial):
    verify_model(path, pin)
    flags = generation_flags(path, 2048, args.threads, args.batch, args.ubatch)
    if args.weights == "no-repack":
        flags.append("--no-repack")
    elif args.weights == "read":
        flags[flags.index("--load-mode") + 1] = "none"
    start = time.perf_counter()
    seed = 42 + trial - 1
    with serve(args.server, flags, args.out / f"{name}-{trial}.log") as (client, proc):
        ready = time.perf_counter() - start
        out = subprocess.run([
            "java", "-XX:-UsePerfData", "-Dfile.encoding=UTF-8", "-cp", cp, "dev.pocketllama.ChatProbe",
            str(client.port), path, HERE / "chat-tasks.json", str(seed),
        ], input=client.key + "\n", timeout=1200, check=True, text=True, encoding="utf8",
            stdout=subprocess.PIPE)
        peak = peak_kib(proc)
        memory = resident_kib(proc.pid)
    results = [json.loads(line) for line in out.stdout.splitlines()]

    def median(key):
        values = [r["metrics"][key] for r in results if key in r["metrics"]]
        return round(statistics.median(values), 2) if values else None

    return {
        "candidate": name, "bytes": pin["bytes"], "sha256": pin["sha256"], "seed": seed,
        "completed": sum(r["finish"] == "stop" for r in results),
        "loadSeconds": round(ready, 3), "peakChildRssKiB": peak,
        "firstTextMs": median("first_text_ms"), "requestMs": median("request_ms"),
        "promptTokensPerSec": median("prompt_per_second"), "generatedTokensPerSec": median("predicted_per_second"),
        "weights": args.weights, **memory, "answers": results,
    }


def main():
    from meetings import RU_MEETING

    pins = read(HERE / "chat-candidates.json")
    default_names = list(pins)
    pins["ru-meeting"] = RU_MEETING  # Explicit, local-only comparison.
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--server", type=Path, required=True)
    p.add_argument("--models", type=Path, required=True, help="Directory of pinned GGUF files (see bench README)")
    p.add_argument("--out", type=Path, default=ROOT / "build/bench/chat")
    p.add_argument("--jar", type=Path, default=ROOT / "build/test-deps/json.jar")
    p.add_argument("--names", nargs="+", choices=list(pins), default=default_names)
    p.add_argument("--weights", choices=("mmap", "retain", "no-repack", "read"), default="mmap",
                   help="Default mmap, keep mapped repack pages (bench only), no repack, or direct read")
    p.add_argument("--trials", type=int, default=3)
    p.add_argument("--replay", action="store_true", help="Re-score local responses, preserve original files")
    p.add_argument("--threads", type=int, default=4)
    p.add_argument("--batch", type=int, default=256)
    p.add_argument("--ubatch", type=int, default=64)
    args = p.parse_args()
    if args.weights == "retain":
        os.environ["POCKET_BENCH_KEEP_PAGES"] = "1"
    else:
        os.environ.pop("POCKET_BENCH_KEEP_PAGES", None)
    if min(args.trials, args.threads, args.ubatch) < 1 or args.ubatch > args.batch:
        p.error("invalid trial, thread or batch size")
    args.out.mkdir(parents=True, exist_ok=True)
    cp = None if args.replay else compile_client(args)
    tasks = read(HERE / "chat-tasks.json")
    digest = hashlib.sha256((HERE / "chat-tasks.json").read_text(encoding="utf8").encode()).hexdigest()
    settings = {"host": platform.system() + " " + platform.machine(), "threads": args.threads,
                "batch": args.batch, "microbatch": args.ubatch, "tasksSha256": digest,
                "runtimeLock": (ROOT / "llama.lock").read_text(encoding="utf-8").strip()}
    settings["weights"] = args.weights
    if args.replay:
        report = read(args.out / "report.json")
        report.setdefault("weights", "mmap")
        if any(report.get(k) != v for k, v in settings.items()):
            raise ValueError("Original run settings differ")
    cases = []
    for trial in range(1, args.trials + 1):
        for name in args.names if trial % 2 else reversed(args.names):
            pin = pins[name]
            path = args.models / pin["name"]
            print(name, trial, flush=True)
            file = args.out / f"{name}-{trial}.json"
            if args.replay:
                row = read(file)
                if row.get("weights", "mmap") != args.weights:
                    raise ValueError("Unmatched weight setting")
                if row["candidate"] != name or row["sha256"] != pin["sha256"] or row["seed"] != 41 + trial:
                    raise ValueError("Unmatched local reply cache")
            else:
                row = evaluate(args, cp, name, path, pin, trial)
            summarize(tasks, row)
            if not args.replay:
                save(file, row)
            summary = {k: v for k, v in row.items() if k != "answers"}
            print(summary, flush=True)
            cases.append(summary)
    output = "replay.json" if args.replay else "report.json"
    save(args.out / output, {**settings, "trials": cases})


if __name__ == "__main__":
    main()
