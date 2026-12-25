#!/usr/bin/env python3
"""Compare citation choices on versioned RU and EN meetings. No network downloads.

Keep public transcripts and generated selections out of the source tree. A cited
turn matching a benchmark label does not establish the truth of a paraphrase.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
import json
import os
from pathlib import Path
import re
import statistics
import subprocess
import sys
import tempfile
import unicodedata

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from model_test_host import generation_flags, peak_kib, serve, verify_model  # noqa: E402

# See README for the two dataset revisions and CC BY 4.0 attribution.
RU = "ce020ace625af9f94ce3a4fa400631ae258695bc8988c76f9a4e7d475543b6fa"
# A local experimental conversion. This is never a download in the app's catalog.
RU_MEETING = {
    "name": "ru08-q5.gguf",
    "bytes": 577998368,
    "sha256": "9dc58e505572125a1fed2a57b02fec34627cfb9d445fe3bd9599eb79c65723f9",
}
EN = {
    "ami": "4230c8f9922ba036813e8d34f36d82d858ded387e30a4af75e39df91d3f49fef",
    "synthetic": "a1065b1c056c4b449c5536512fd75a2afb7d13a4a2a691bc7e02fe8de5549964",
}
EN_VALIDATION = {
    "ami": "97c1e1277278e48379c7fce67426f4f928966b3a4670647b8ab5b3adcc17d187",
    "synthetic": "a40702cb0592b48e6939d36d42fb6e7bcd0baa49c6cc2837d6edff1d4345460c",
}
ROLES = {
    "Decisions": "decisions", "Решения": "decisions",
    "Tasks": "tasks", "Задачи": "tasks",
}
REF = re.compile(r"\[#(\d{1,9})\]")


def read(path):
    return json.loads(path.read_text(encoding="utf8"))


def key(seed, part):
    return hashlib.sha256(f"{seed}/{part}".encode()).hexdigest()


def row(speaker, text, labels=(), negative=False):
    return {
        "speaker": speaker.replace(":", "：").replace("[#", "［#"),
        "text": " ".join(text.replace("[#", "［#").split()),
        "labels": list(labels), "negative": negative,
    }


def words(text):
    return " " + " ".join(re.findall(r"[а-яa-z0-9]+", text.lower().replace("ё", "е"))) + " "


def russian(root, full):
    transcripts = sorted((root / "data_raw").glob("*/annotations.json"))
    files = []
    for path in transcripts:
        files.extend((path, path.with_name(path.parent.name + ".json")))
    digest = hashlib.sha256()
    for path in sorted(files):
        digest.update(path.relative_to(root).as_posix().encode() + b"\0")
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    if digest.hexdigest() != RU:
        raise ValueError("Use the pinned Veche JSON files")
    for path in transcripts:
        rows = [row(item["speaker_name"], item["text"])
                for item in read(path.with_name(path.parent.name + ".json"))]
        anchors = set()
        for task in read(path)["action_items"]:
            # Only complete, contiguous token sequences of at least five
            # words. Skip short or unalignable evidence instead of guessing.
            evidence = words(task["evidence"])
            for i, turn in enumerate(rows):
                original = words(turn["text"])
                if min(len(original.split()), len(evidence.split())) < 5:
                    continue
                if evidence in original or original in evidence:
                    turn["labels"] = ["tasks"]
                    anchors.add(i)
        name = path.parent.name.split("-")[0].zfill(2)
        if full:
            yield "ru-" + name, rows
            continue
        starts = []
        for anchor in sorted(anchors, key=lambda a: key(name, a)):
            start = max(0, min(anchor - 9, len(rows) - 20))
            if all(abs(start - previous) >= 20 for previous in starts):
                starts.append(start)
            if len(starts) == 2:
                break
        for i, start in enumerate(starts or [(len(rows) - 20) // 2]):
            yield "ru-" + name + chr(97 + i), rows[start:start+20]


def english(root, full, partition=None):
    import pyarrow.parquet as pq
    digests = EN_VALIDATION if partition == "validation" else EN
    for corpus, sha in digests.items():
        path = root / "data" / corpus / "sentences" / f"{partition or 'test'}.parquet"
        if hashlib.sha256(path.read_bytes()).hexdigest() != sha:
            raise ValueError(f"Unexpected {corpus} data")
        groups = defaultdict(list)
        for d in pq.read_table(path, columns=[
            "note_id", "speaker", "sentence_id", "sentence_text", "zone", "hard_negative"
        ]).to_pylist():
            groups[d["note_id"]].append(d)
        ami = corpus == "ami"
        limit = (2 if ami else 8) if full else (20 if ami else 30)
        ordered = sorted(groups, key=lambda n: key(n, "test"))
        for rank, note in enumerate(ordered if partition else ordered[:limit]):
            rows = []
            for d in sorted(groups[note], key=lambda r: r["sentence_id"]):
                label = {"action_item": "tasks", "decision": "decisions"}.get(d["zone"])
                rows.append(row(d["speaker"], d["sentence_text"],
                                [label] if label else [], bool(d["hard_negative"])))
            name = f"{'ami' if ami else 'en'}-{rank:02d}"
            if partition:
                # Reset the offset at each note. Never join two conversations in a window.
                for start in range(0, len(rows) - 19, 20):
                    yield f"{name}-{start}", rows[start:start+20]
                continue
            if not full:
                anchors = [i for i, r in enumerate(rows) if r["labels"]]
                center = (min(anchors, key=lambda a: key(note, a))
                          if ami and anchors else len(rows) // 2)
                start = max(0, min(len(rows) - 20, center - 10))
                rows = rows[start:start+20]
            yield name, rows


def fixtures(veche, notes, full=False):
    return dict(sorted([*russian(veche, full), *english(notes, full)]))


def transcript(rows):
    return "".join(
        f"[#{i}] 00:{i//60:02d}:{i%60:02d} {r['speaker']}: {r['text']}\n"
        for i, r in enumerate(rows, 1)
    )


def normalized(text):
    return " ".join(unicodedata.normalize("NFC", text).split())


def score(rows, summary, family):
    role = None
    selected = defaultdict(set)
    result = Counter(turns=len(rows), clips=1, bullets=0, verbatim=0, hardNegativeLinks=0)
    for line in summary.splitlines():
        if line.startswith("## "):
            role = ROLES.get(line[3:])
        if not line.startswith("- "):
            continue
        ids = {int(n) for n in REF.findall(line)}
        if not ids or min(ids) < 1 or max(ids) > len(rows):
            raise ValueError("Missing or invalid turn number")
        selected[role].update(ids)
        quote = normalized(REF.sub("", line[2:]).split(" · ", 1)[0]).removesuffix("…")
        result["bullets"] += 1
        result["verbatim"] += int(bool(quote) and any(
            quote in normalized(rows[i-1]["text"]) for i in ids))
    anywhere = set().union(*selected.values())
    result["negativeAnywhere"] = sum(rows[i-1]["negative"] for i in anywhere)
    for role in ("tasks", "decisions"):
        if family == "ru" and role == "decisions":
            continue  # Veche annotates assignments only.
        gold = {i for i, r in enumerate(rows, 1) if role in r["labels"]}
        result[role + "Cited"] = len(selected[role])
        result[role + "Gold"] = len(gold)
        result[role + "Hits"] = len(gold & selected[role])
        result[role + "Anywhere"] = len(gold & anywhere)
        result["hardNegativeLinks"] += sum(rows[i-1]["negative"] for i in selected[role])
    return result


def aggregate(fixtures_by_name, readings):
    totals = defaultdict(Counter)
    times = defaultdict(list)
    if set(fixtures_by_name) != set(readings):
        raise ValueError("Missing or extra measurements")
    for name, rows in fixtures_by_name.items():
        family = name.split("-")[0]
        result = readings[name]
        if result["status"] != "ok":
            raise ValueError(f"Generation failed for {name}")
        totals[family].update(score(rows, result["summary"], family))
        totals[family].update(calls=result["calls"])
        times[family].append(result["ms"])
    for family in totals:
        totals[family]["medianMs"] = statistics.median(times[family])
    return dict(totals)


def run(args, cases):
    highlights = args.name == "highlights"
    if not highlights:
        if args.server is None or args.models is None:
            raise ValueError("Provide --server and --models for a model-backed run")
        arch = RU_MEETING if args.name == "ru-meeting" else read(HERE / "chat-candidates.json")[args.name]
        model = args.models / arch["name"]
        verify_model(model, arch)
    jar_sha = read(ROOT / "distribution/test-deps.lock.json")["json"]["sha256"]
    if hashlib.sha256(args.jar.read_bytes()).hexdigest() != jar_sha:
        raise ValueError("Use the project's pinned JSON library")
    src = args.engine / "app/src/main/java/dev/pocketllama"
    names = [
        "core/Digests", "core/SseReader", "core/TextAttachment", "core/HttpConnections",
        "core/LoopbackHttp", "core/GgufMetadata", "core/GenerationProfile", "ChatApi",
        "voice/SummarySource", "voice/MeetingEvidence", "voice/MeetingNotes",
        "voice/VideoSummaryEvidence", "voice/LocalSummary",
    ]
    runners = [ROOT / "tests/MeetingScenario.java", HERE / "mobile/MeetingBench.java"]
    if highlights:
        names.append("voice/TranscriptHighlights")
        runners.append(HERE / "mobile/HighlightsBench.java")
    files = [src / (s + ".java") for s in names]
    args.out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.out) as temp:
        build = Path(temp)
        subprocess.run([
            "javac", "--release", "11", "-encoding", "UTF-8", "-proc:none", "-cp", args.jar,
            "-d", build, *files, *runners,
        ], check=True)
        prompts = build / "input.jsonl"
        with prompts.open("w", encoding="utf8") as stream:
            for name, rows in cases.items():
                stream.write(json.dumps({"name": name, "text": transcript(rows)}) + "\n")
        java = ["java", "-Dfile.encoding=UTF-8", "-XX:-UsePerfData", "-cp",
                str(build) + os.pathsep + str(args.jar)]
        if highlights:
            output = subprocess.check_output([
                *java, "-Xmx32m", "dev.pocketllama.HighlightsBench", prompts,
            ], timeout=180)
            rss = None
        else:
            flags = generation_flags(model, args.context, 4, 128, 32, summary=True)
            with serve(args.server, flags, build / "server.log") as (client, proc):
                output = subprocess.check_output([
                    *java, "dev.pocketllama.MeetingBench", str(client.port), str(args.context), prompts,
                ], input=(client.key + "\n").encode("ascii"), timeout=14400)
                rss = peak_kib(proc)
    readings = {}
    for line in output.splitlines():
        result = json.loads(line)
        if result["case"] in readings:
            raise ValueError("Duplicate case")
        readings[result["case"]] = result
    report = {
        "model": args.name, "context": None if highlights else args.context, "long": args.long, "peakKiB": rss,
        "partition": args.partition,
        "source": {name: hashlib.sha256(path.read_bytes()).hexdigest() for name, path in zip(names, files)},
        "families": aggregate(cases, readings),
    }
    (args.out / "report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf8")
    print(json.dumps(report["families"], indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--veche", type=Path, help="Veche source, required outside --partition")
    parser.add_argument("--notes", type=Path, required=True)
    sizes = parser.add_mutually_exclusive_group()
    sizes.add_argument("--partition", choices=("validation", "test"),
                       help="Every complete English 20-turn window for model-free highlights")
    sizes.add_argument("--long", action="store_true", help="Use whole meetings instead of 20-turn groups")
    parser.add_argument("--engine", type=Path, default=ROOT, help="Trusted source checkout")
    parser.add_argument("--server", type=Path)
    parser.add_argument("--models", type=Path)
    parser.add_argument("--name", choices=("fast", "balanced", "quality", "highlights", "ru-meeting"),
                        default="balanced")
    parser.add_argument("--family", choices=("ru", "ami", "en"), help="Score only one corpus")
    parser.add_argument("--context", type=int, choices=(2048, 4096), default=2048)
    parser.add_argument("--jar", type=Path, default=ROOT / "build/test-deps/json.jar")
    parser.add_argument("--out", type=Path, default=ROOT / "build/bench/meetings")
    args = parser.parse_args()
    if args.partition:
        if args.name != "highlights" or args.family == "ru":
            parser.error("--partition requires --name highlights and English data")
        cases = dict(english(args.notes, False, args.partition))
    else:
        if args.veche is None:
            parser.error("--veche is required outside --partition")
        cases = fixtures(args.veche, args.notes, args.long)
    if args.family:
        cases = {name: rows for name, rows in cases.items() if name.startswith(args.family + "-")}
    if not cases:
        raise ValueError("No matching examples")
    run(args, cases)


if __name__ == "__main__":
    main()
