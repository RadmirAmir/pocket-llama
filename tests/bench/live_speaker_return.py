"""Optional offline host probe for repeated FLEURS sources in the Android live recognizer."""
import argparse
from collections import Counter
import hashlib
import io
import json
import os
from pathlib import Path
import platform
import runpy
import struct
import subprocess
import tempfile
import wave
import zipfile

ROOT = Path(__file__).resolve().parents[2]
STREAM = runpy.run_path(str(ROOT / "scripts/test-streaming.py"))
ORDER = "ABCACB"


def sources(root):
    result = {}
    for key, language, row in [("A", "ru", 0), ("B", "ru", 1), ("C", "en", 0)]:
        folder = root / language
        line = (folder / "manifest.jsonl").read_text(encoding="utf8").splitlines()[row]
        with zipfile.ZipFile(folder / "audio.zip") as archive:
            wav = archive.read(json.loads(line)["audio"])
        with wave.open(io.BytesIO(wav)) as audio:
            if (audio.getframerate(), audio.getnchannels(), audio.getsampwidth()) != (16000, 1, 2):
                raise ValueError("Expected mono 16 kHz PCM16")
            raw = audio.readframes(audio.getnframes())
        # Choose a quiet boundary near the middle without consulting any labels.
        center = len(raw) // 64
        if center < 4700:
            raise ValueError("Source too short for two four-second excerpts")

        def energy(ms):
            window = raw[(ms - 50) * 32:(ms + 50) * 32]
            return sum(x * x for (x,) in struct.iter_unpack("<h", window))

        cut = min(range(center - 700, center + 701, 10), key=energy)
        result[key] = (raw, cut, dict(language=language, manifest_row=row + 1,
                                      pcm_sha256=hashlib.sha256(raw).hexdigest(),
                                      samples=len(raw) // 2, split_ms=cut))
    return result


def score(run, audio, split):
    timeline, chunks, samples = [], [], 0
    for index, key in enumerate(ORDER):
        raw, cut, _ = audio[key]
        if split:
            raw = raw[:cut * 32] if index < 3 else raw[cut * 32:]
        timeline.append(dict(source=key, start_sample=samples, samples=len(raw) // 2))
        samples += len(raw) // 2
        chunks.append(raw)
    # Reuse the production stream probe. One JVM and a fresh speaker history per sequence.
    with tempfile.TemporaryDirectory(dir=STREAM["OUT"]) as folder:
        pcm = Path(folder) / "sequence.pcm"
        pcm.write_bytes(b"".join(chunks))
        lines = subprocess.check_output([*run, pcm], encoding="utf8").splitlines()
        frames = subprocess.check_output(
            [*run[:-3], "dev.pocketllama.voice.LiveSpeakerFrames", *run[-2:], pcm], encoding="utf8")
    metrics = dict(pair.split("=") for pair in lines[0].split())
    assert int(metrics["samples"]) == samples
    return dict(duration_s=samples / 16000,
                words=compare(timeline, lines[1], int(metrics["words"])),
                speaker_lookup_80ms=compare(timeline, frames, (samples + 1279) // 1280))


def compare(boundaries, line, expected):
    timeline = [dict(turn) for turn in boundaries]
    labels = [tuple(map(int, pair.split(":"))) for pair in line.split()]
    first, matches = {}, []
    for index, turn in enumerate(timeline):
        start = turn["start_sample"]
        counts = Counter(label for ms, label in labels if start <= ms * 16 < start + turn["samples"])
        turn["label_counts"] = dict(sorted(counts.items()))
        counts.pop(0, None)
        modes = [key for key in counts if counts[key] == max(counts.values())]
        winner = modes[0] if len(modes) == 1 else None
        turn["dominant_id"] = winner
        if index < 3:
            first[turn["source"]] = winner
        elif winner is not None and winner == first[turn["source"]]:
            matches.append(turn["source"])
    assert sum(sum(turn["label_counts"].values()) for turn in timeline) == expected
    return dict(matched_sources=sorted(matches), matches=len(matches),
                returns=3, distinct_dominant_ids=[len({t["dominant_id"] for t in group} - {None})
                                               for group in (timeline[:3], timeline[3:])],
                turns=timeline)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ("ort", "fleurs", "report"):
        parser.add_argument("--" + option, required=True, type=Path)
    parser.add_argument("--java", default="java")
    parser.add_argument("--javac", default="javac")
    args = parser.parse_args()
    out = STREAM["OUT"]
    out.mkdir(parents=True, exist_ok=True)
    subprocess.run([args.javac, "--release", "11", "-encoding", "UTF-8", "-cp", args.ort,
                    "-d", out, *(STREAM["VOICE"] / (name + ".java") for name in STREAM["CORE"]),
                    ROOT / "tests/LiveSpeechTests.java", ROOT / "tests/bench/LiveSpeakerFrames.java"],
                   check=True)
    run = [args.java, "-Dfile.encoding=UTF-8", f"-Djava.io.tmpdir={out}",
           "-cp", os.pathsep.join(map(str, (out, args.ort))), "dev.pocketllama.voice.LiveSpeechTests",
           STREAM["ASSETS"] / "streaming", STREAM["ASSETS"] / "speech"]
    audio = sources(args.fleurs)
    report = dict(dataset="FLEURS", order=ORDER, host=platform.system() + " CPU",
                  runtime_sha256=hashlib.sha256(args.ort.read_bytes()).hexdigest(),
                  scope="Source recurrence proxy only. No verified speaker identities or DER. "
                        "Use word starts and separate 80 ms speaker lookups at frame centers. "
                        "Unique nonzero mode required. "
                        "Distinct dominant IDs counted separately before and after return.",
                  sources={key: value[2] for key, value in audio.items()})
    for name, split in [("exact_repeat", False), ("disjoint_excerpts", True)]:
        report[name] = score(run, audio, split)
        for metric in ("words", "speaker_lookup_80ms"):
            print(name, metric, report[name][metric]["matches"], "of 3", flush=True)
    args.report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    main()
