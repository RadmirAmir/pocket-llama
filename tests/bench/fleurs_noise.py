#!/usr/bin/env python3
"""Pair a clean FLEURS clip with a 10 dB CHiME-3 mixture. Keep only aggregate measurements.

CHiME-3 by Jon Barker, Ricard Marxer, Emmanuel Vincent and Shinji Watanabe (CC BY 4.0).
See the ASRU 2015 paper and https://doi.org/10.5281/zenodo.23571515 for the background recordings.
"""
import argparse
import contextlib
import json
from pathlib import Path
import struct
import subprocess
import sys
import wave
import zipfile

import numpy as np

import fleurs
from host_compare import ASSETS, ROOT, verified

REV = "e3299f82e941b0403ebb497b277865a5862d4646"
BASE = f"https://huggingface.co/datasets/chimechallenge/chime3-background-noise/resolve/{REV}/"
PINS = {
    "BGD_150203_010_STR.CH1.wav": "5da7b93b77a84cd038f18e0e709ae1944eaf53ebb021bc54f613c9a7c6270ff7",
    "BGD_150204_010_BUS.CH1.wav": "1b992065dfa621a125d266185fa233b0791dead609902a79ae8e99e7358d3b7f",
}


def background(args, stack):
    files = []
    for name, sha in PINS.items():
        target = args.noise / name
        if args.prepare:
            sys.path.insert(0, str(ROOT / "scripts"))
            from pinned_download import fetch
            fetch(BASE + "CHiME3/data/audio/16kHz/backgrounds/" + name, target, sha, timeout=240)
        stream = stack.enter_context(wave.open(str(verified(target, sha)), "rb"))
        if stream.getparams()[:3] != (1, 2, 16000):
            raise ValueError("Expected CHiME-3 channel 1 at 16 kHz")
        files.append(stream)
    return files


def mix(clean, noise, snr=10):
    """Use full-clip RMS, including pauses. Attenuate the sum together to avoid clipping."""
    voice, bed = (np.frombuffer(buf, dtype="<i2").astype(np.float64) for buf in (clean, noise))
    if not voice.size or bed.shape != voice.shape:
        raise ValueError("Expected equal nonempty PCM blocks")
    vv, bb = (np.mean(x * x) for x in (voice, bed))
    if min(vv, bb) <= 0:
        raise ValueError("Silent voice or noise")
    combined = voice + bed * np.sqrt(vv / bb) * 10 ** (-snr / 20)
    combined /= max(1., np.max(np.abs(combined)) / 32767.)
    return np.rint(combined).astype("<i2").tobytes()


def locale_probe(proc, root, files):
    # A fixed one-sixth sample of each set. These IDs were excluded from VAD calibration.
    source = [json.loads(line) for line in (root / "manifest.jsonl").read_text(encoding="utf8").splitlines()]
    clean, noisy = [], []
    with zipfile.ZipFile(root / "audio.zip") as archive:
        for i, item in enumerate(source[1::6]):
            stream = files[i % len(files)]
            length = item["samples"]
            offset = (i // len(files) * 23 * 16000) % (stream.getnframes() - length)
            stream.setpos(offset)
            clip = fleurs.audio(archive, item)
            mixed = mix(clip, stream.readframes(length))
            clean.append(fleurs.score_pcm(proc, clip, item["text"]))
            noisy.append(fleurs.score_pcm(proc, mixed, item["text"]))
    return {"clean": fleurs.summarize(clean), "mixed": fleurs.summarize(noisy),
            **{name: fleurs.summarize(noisy[k::len(files)]) for k, name in enumerate(PINS)}}


def ambient_probe(proc, files):
    # Field recordings may include distant conversation. Report detections,
    # without assuming every detected word must be a false positive.
    result = {}
    for name, stream in zip(PINS, files, strict=True):
        stream.rewind()
        step = 45 * 16000
        rows = [fleurs.score_pcm(proc, stream.readframes(step), "")
                for _ in range(stream.getnframes() // step)]
        result[name] = {"seconds": 45 * len(rows), "segments": sum(r["spans"] for r in rows),
                        "recognizedWords": sum(r["errors"] for r in rows)}
    return result


def evaluate(args):
    cmd = fleurs.inputs(args)
    report = {"fleurs": fleurs.REV, "chime3": REV, "snrDb": 10}
    with contextlib.ExitStack() as stack:
        files = background(args, stack)
        log = stack.enter_context((args.out / "ort.log").open("wb"))
        with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log) as proc:
            try:
                report["ambient"] = ambient_probe(proc, files)
                print(report["ambient"], flush=True)
                for lang in ("ru", "en"):
                    report[lang] = locale_probe(proc, args.data / lang, files)
                    print(lang, report[lang]["clean"], report[lang]["mixed"], flush=True)
                proc.stdin.write(struct.pack(">i", 0))
                proc.stdin.close()
                if proc.wait(timeout=30):
                    raise RuntimeError("ASR worker failed")
            finally:
                if proc.poll() is None:
                    proc.kill()
    (args.out / "report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--engine", type=Path, default=ROOT)
    parser.add_argument("--ort", type=Path, required=True)
    parser.add_argument("--speech", type=Path, default=ASSETS / "speech")
    parser.add_argument("--java21", default="java")
    parser.add_argument("--data", type=Path, default=ROOT / "build/bench/fleurs")
    parser.add_argument("--noise", type=Path, default=ROOT / "build/bench/chime3")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--prepare", action="store_true", help="Fetch and verify the public test sets")
    parser.set_defaults(mode="windows")
    evaluate(parser.parse_args())
