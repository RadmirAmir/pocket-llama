#!/usr/bin/env python3
"""Test the live inference path with a host ORT jar and optional public 16-kHz mono PCM16LE."""
import argparse
from collections import Counter
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import wave
import zipfile

ROOT = Path(__file__).resolve().parents[1]
VOICE = ROOT / "app/src/main/java/dev/pocketllama/voice"
OUT = ROOT / "build/streaming-test"
ASSETS = ROOT / "app/src/main/assets"
CORE = ("FastDiarClusters FastDiarStream GigaAmStream RecurrentGraph LiveTranscript "
        "SpeechModels SpeechRegions SpeechRecognizer SignalFeatures GigaAmCtc SpeakerClusters").split()


def tokenize(text):
    return re.findall(r"[^\W_]+", text.casefold().replace("ё", "е"))


def errors(ref, hyp):
    previous = list(range(len(hyp) + 1))
    for i, word in enumerate(ref, 1):
        row = [i]
        for j, guess in enumerate(hyp, 1):
            row.append(min(row[-1] + 1, previous[j] + 1, previous[j-1] + (word != guess)))
        previous = row
    return previous[-1]


def fleurs(run, root, directory):
    """One continuous stream, no inserted silences. Clip IDs and order are part of the result."""
    clips, pcm, references = [], [], []
    total = 0
    for language in ("ru", "en"):
        source = root / language
        manifest = (source / "manifest.jsonl").read_text(encoding="utf8").splitlines()
        with zipfile.ZipFile(source / "audio.zip") as archive:
            for line in manifest[:3]:
                item = json.loads(line)
                with wave.open(io.BytesIO(archive.read(item["audio"]))) as audio:
                    assert (audio.getnchannels(), audio.getframerate(), audio.getsampwidth()) == (1, 16000, 2)
                    raw = audio.readframes(audio.getnframes())
                path = directory / f"{len(pcm)}.pcm"
                path.write_bytes(raw)
                pcm.append(path)
                references.append(item["text"])
                clips.append(dict(language=language, id=item["id"], start_ms=total // 16,
                                  pcm_sha256=hashlib.sha256(raw).hexdigest()))
                total += len(raw) // 2
    output = subprocess.check_output([*run, *pcm], encoding="utf8").splitlines()
    metrics = {k: float(v) if "." in v else int(v)
               for k, v in (pair.split("=") for pair in output[0].split())}
    assert metrics["samples"] == total
    labels = [tuple(map(int, pair.split(":"))) for pair in output[1].split()]
    for i, clip in enumerate(clips):
        end = clips[i+1]["start_ms"] if i+1 < len(clips) else total // 16
        clip["word_label_counts"] = dict(sorted(Counter(
            speaker for time, speaker in labels if clip["start_ms"] <= time < end).items()))
    ref = tokenize(" ".join(references))
    distance = errors(ref, tokenize(output[2]))
    metrics.update(duration_s=total / 16000, rtf=round(metrics["inference_s"] * 16000 / total, 3),
                   reference_words=len(ref), edits=distance, wer_pct=round(100 * distance / len(ref), 2))
    return dict(dataset="FLEURS, first 3 RU then 3 EN, no added silence",
                scope="Host CPU, stream core only. No microphone, IPC, database or Android. "
                      "Flush includes the last partial packet. Label 0 means unknown. No DER ground truth.",
                results=metrics, clips=clips)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--ort", type=Path, required=True)
    p.add_argument("--java", default="java")
    p.add_argument("--javac", default="javac")
    p.add_argument("--fleurs", type=Path)
    p.add_argument("--report", type=Path)
    p.add_argument("pcm", nargs="*", type=Path)
    args = p.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    subprocess.run([args.javac, "--release", "11", "-encoding", "UTF-8", "-cp", args.ort,
                    "-d", OUT, *(VOICE / (name + ".java") for name in CORE),
                    ROOT / "tests/LiveSpeechTests.java"], check=True)
    run = [args.java, "-Dfile.encoding=UTF-8", f"-Djava.io.tmpdir={OUT}",
           "-cp", os.pathsep.join(map(str, (OUT, args.ort))), "dev.pocketllama.voice.LiveSpeechTests"]
    subprocess.run(run, check=True)
    run.extend([ASSETS / "streaming", ASSETS / "speech"])
    if args.fleurs:
        with tempfile.TemporaryDirectory(dir=OUT) as temp:
            report = fleurs(run, args.fleurs, Path(temp))
        report["runtime_sha256"] = hashlib.sha256(args.ort.read_bytes()).hexdigest()
        data = json.dumps(report, indent=2) + "\n"
        if args.report:
            args.report.write_text(data, encoding="utf8")
        print(data)
    else:
        subprocess.run([*run, *args.pcm], check=True)


if __name__ == "__main__":
    main()
