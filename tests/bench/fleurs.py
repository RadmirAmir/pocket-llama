#!/usr/bin/env python3
"""Local bilingual ASR check. Use the public Google FLEURS test split only."""
import argparse
import io
import json
import os
from pathlib import Path
import re
import shutil
import statistics
import struct
import subprocess
import sys
import tempfile
import unicodedata
import wave
import zipfile

from host_compare import ASSETS, HERE, JVM, ORT, ROOT, verified
from spoken import distance

# Google FLEURS, CC BY 4.0, packaged by istupakov. No audio or transcripts distributed.
DATA = "https://huggingface.co/datasets/istupakov/onnx-asr-benchmarks/resolve/"
REV = "a4b70608005214db589e104bb813c181dc42bc5a"
PINS = {
    "ru/manifest.jsonl": "978d4ab6bd12a3106837cd1843470d6c19ccd5a05480799cdf98ecd206fa6454",
    "ru/audio.zip": "8daae66d4baa0af189b75f506a53715ebc357f17a1a15c30b158150ec07d2384",
    "en/manifest.jsonl": "8910824476480c5899db030887e1b26e5a18b99869b6e19b57c2f1dc3de22a83",
    "en/audio.zip": "14f4e0433fc4b6096b22834b5b89660b803f358e233b498487cc2f822863e4f8",
}


# Same CTC E2E architecture and vocabulary. Never swap an app asset or alter its manifest.
CTC = "https://huggingface.co/ai-babai/gigaam-v4-onnx/resolve/b383b237364db47ff2e0682cde51be5396c97b7b/ctc-e2e/"
VARIANTS = {
    "int4": (151972923, "35670961667f8cd01a02a07245384225d993e86591688b37d2c2a722c92db220"),
    "fp16": (487691905, "4471c8b3b0c4001e3b566d3383a5e8c15bd4695ae1d7477296815a7aaeebb420"),
}


def inputs(args):
    if args.prepare:
        sys.path.insert(0, str(ROOT / "scripts"))
        from pinned_download import fetch
        for name, sha in PINS.items():
            fetch(f"{DATA}{REV}/datasets/fleurs/{name}", args.data / name, sha, timeout=300)
    for name, sha in PINS.items():
        verified(args.data / name, sha)
    for item in json.loads((ASSETS / "speech/manifest.json").read_text(encoding="utf8"))["files"]:
        if item["name"] in {"gigaam-v4.int8.onnx", "tokens.txt", "silero.onnx"}:
            verified(args.speech / item["name"], item["sha256"])
    jar = verified(args.ort, ORT)
    classes = args.out / "classes"
    classes.mkdir(parents=True, exist_ok=True)
    src = args.engine / "app/src/main/java/dev/pocketllama/voice"
    names = ["SpeechRecognizer", "SpeechModels", "GigaAmCtc", "SignalFeatures",
             "SpeakerClusters", "Transcription", "SpeechRegions"]
    subprocess.run(["javac", "--release", "11", "-encoding", "UTF-8", "-proc:none",
                    "-cp", jar, "-d", classes, *(src / (k + ".java") for k in names),
                    args.engine / "tests/bench/mobile/FleursProbe.java"], check=True)
    return [args.java21, *JVM, "-cp", os.pathsep.join(map(str, [classes, jar])),
            "dev.pocketllama.voice.FleursProbe", args.speech, args.mode]


def tokens(text):
    text = unicodedata.normalize("NFKC", text).casefold().replace("ё", "е")
    text = text.replace("’", "'").replace("ʼ", "'")
    return re.findall(r"[^\W_]+(?:'[^\W_]+)*", text)


def summarize(rows):
    result = {key: sum(r[key] for r in rows) for key in ("words", "errors", "seconds", "parts")}
    result["seconds"] = round(result["seconds"], 3)
    if all("calls" in r for r in rows):
        result.update(calls=sum(r["calls"] for r in rows),
                      decodedSamples=sum(r["decodedSamples"] for r in rows))
    result.update(clips=len(rows), exact=sum(r["errors"] == 0 for r in rows),
                  empty=sum(r["empty"] for r in rows),
                  wer=round(100 * result["errors"] / result["words"], 3),
                  medianRtf=round(statistics.median(r["rtf"] for r in rows), 4))
    return result


def audio(archive, item):
    with wave.open(io.BytesIO(archive.read(item["audio"]))) as wav:
        if (wav.getnchannels(), wav.getsampwidth(), wav.getframerate(), wav.getnframes()) != (
                1, 2, 16000, item["samples"]):
            raise ValueError("Unexpected FLEURS WAV")
        pcm = wav.readframes(wav.getnframes())
    if len(pcm) != 2 * item["samples"]:
        raise ValueError("Truncated FLEURS WAV")
    return pcm


def concatenate(blocks):
    # Keep quiet speakers and the source recordings' own pauses. A fixed
    # amplitude cut can discard nearly an entire low-level clip. Insert
    # 80 ms of digital silence between the complete 16 kHz PCM streams.
    return bytes(2 * 1280).join(blocks)


def group(source, series, mode):
    # Keep every third clip separate for development. The series use only
    # the other two thirds and fit the same 60 s public probe on both trees.
    if series:
        items = [r for i, r in enumerate(source) if i % 3 and r["samples"] <= 19 * 16000]
        return [(True, items[k:k+3]) for k in range(0, len(items) - 2, 3)]
    return [(i % 3 != 0, [r]) for i, r in enumerate(source)
            if mode != "whole" or r["samples"] <= 480000]


def recognize(proc, archive, batch):
    if len(batch) == 1:
        pcm = audio(archive, batch[0])
    else:
        pcm = concatenate(audio(archive, item) for item in batch)
    return score_pcm(proc, pcm, " ".join(r["text"] for r in batch))


def score_pcm(proc, pcm, text):
    samples = len(pcm) // 2
    proc.stdin.write(struct.pack(">i", samples) + pcm)
    proc.stdin.flush()
    line = proc.stdout.readline().decode("utf8").rstrip("\r\n").split("\t")
    if len(line) not in (7, 9) or line[0] != "FLEURS" or int(line[1]) != samples:
        raise ValueError("Unexpected ASR response, inspect ort.log")
    reference, actual = tokens(text), tokens(line[-1])
    duration = samples / 16000
    extra = {} if len(line) == 7 else dict(calls=int(line[6]), decodedSamples=int(line[7]))
    return dict(words=len(reference), errors=distance(reference, actual), empty=not actual,
                seconds=duration, parts=int(line[3]), spans=int(line[2]),
                numbers=any(c.isdecimal() for c in text), **extra,
                rtf=(int(line[4]) + int(line[5])) / 1e9 / duration)


def evaluate(args):
    cmd = inputs(args)
    with tempfile.TemporaryDirectory(dir=args.out) as scratch:
        if args.ctc != "int8":
            size, sha = VARIANTS[args.ctc]
            name = f"model.{args.ctc}.onnx"
            path = args.variants / name
            if args.prepare:
                from pinned_download import fetch
                fetch(CTC + name, path, sha, size, timeout=300)
            # The Java worker expects a fixed name. Give it a disposable directory
            # with the original VAD and vocabulary and a freshly verified copy.
            root = Path(scratch)
            for resource in ("tokens.txt", "silero.onnx"):
                shutil.copyfile(args.speech / resource, root / resource)
            target = root / "gigaam-v4.int8.onnx"
            shutil.copyfile(verified(path, sha), target)
            verified(target, sha)
            cmd[-2] = root
        run(args, cmd)


def run(args, cmd):
    report = {"dataset": REV, "mode": args.mode, "series": args.series, "ctc": args.ctc,
              "calibrationOnly": args.calibration_only}
    if args.series:
        report["seriesInput"] = "three intact clips, 80 ms inserted between clips"
    with (args.out / "ort.log").open("wb") as log, subprocess.Popen(
            cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log) as proc:
        try:
            for locale in ("ru", "en"):
                root = args.data / locale
                rows = []
                source = (root / "manifest.jsonl").read_text(encoding="utf8").splitlines()
                source = [json.loads(line) for line in source]
                calibration_text = {tuple(tokens(r["text"])) for i, r in enumerate(source) if i % 3 == 0}
                eligible = group(source, args.series, args.mode)
                if args.calibration_only:
                    eligible = [item for item in eligible if not item[0]]
                if args.limit:
                    eligible = eligible[:args.limit]
                with zipfile.ZipFile(root / "audio.zip") as archive:
                    if len(source) != len(archive.namelist()) or len({s["audio"] for s in source}) != len(source):
                        raise ValueError("FLEURS clip count differs")
                    with (args.out / (locale + ".jsonl")).open("w", encoding="utf8") as out:
                        for held, batch in eligible:
                            result = recognize(proc, archive, batch)
                            result["held"] = held
                            result["unseenText"] = held and all(
                                tuple(tokens(r["text"])) not in calibration_text for r in batch)
                            rows.append(result)
                            print(json.dumps(result), file=out, flush=True)
                            if len(rows) % 100 == 0:
                                print(locale, len(rows), summarize(rows), flush=True)
                stats = {"all": summarize(rows), "excluded": len(source) - sum(len(b) for _, b in eligible)}
                for name, test in (("long", lambda row: row["seconds"] > 12),
                                   ("short", lambda row: row["seconds"] <= 12),
                                   ("digits", lambda row: row["numbers"]),
                                   ("plain", lambda row: not row["numbers"]),
                                   ("held", lambda row: row["held"]),
                                   ("unseenText", lambda row: row["unseenText"])):
                    selected = [r for r in rows if test(r)]
                    if selected:
                        stats[name] = summarize(selected)
                report[locale] = stats
                print(locale, stats["all"], flush=True)
            proc.stdin.write(struct.pack(">i", 0))
            proc.stdin.close()
            if proc.wait(timeout=30):
                raise RuntimeError("ASR worker failed")
        finally:
            if proc.poll() is None:
                proc.kill()
    (args.out / "report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--ort", type=Path, required=True)
    cli.add_argument("--speech", type=Path, default=ASSETS / "speech")
    cli.add_argument("--engine", type=Path, default=ROOT)
    cli.add_argument("--java21", default="java")
    cli.add_argument("--out", type=Path, required=True)
    cli.add_argument("--data", type=Path, default=ROOT / "build/bench/fleurs")
    cli.add_argument("--mode", choices=["windows", "whole"], default="windows")
    cli.add_argument("--prepare", action="store_true", help="First fetch and verify the public test sets")
    cli.add_argument("--series", action="store_true", help="Join three unmodified held-out clips with 80 ms of extra silence")
    cli.add_argument("--ctc", choices=["int8", *VARIANTS], default="int8")
    cli.add_argument("--variants", type=Path, default=ROOT / "build/bench/asr-variants")
    cli.add_argument("--calibration-only", action="store_true", help="Compare quantizations on every third clip")
    cli.add_argument("--limit", type=int, help="First N eligible clips per language for a quick smoke test")
    args = cli.parse_args()
    if args.limit is not None and args.limit < 1:
        cli.error("Expected a positive limit")
    if args.series and args.calibration_only:
        cli.error("The series test never uses calibration inputs")
    if args.series and args.mode != "windows":
        cli.error("The continuous test requires windowing")
    evaluate(args)
