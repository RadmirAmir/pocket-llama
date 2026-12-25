#!/usr/bin/env python3
"""Round-trip fixed, synthetic Pokka reader phrases through the production GigaAM decoder.

A transcription error can come from either model. Optional CAM++ similarity measures
only the separation of two synthetic prompts. No human ratings or personal recordings.
"""
import argparse
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import time
import wave

from host_compare import ASSETS, HERE, JVM, ORT, ROOT, verified


def read(path):
    return json.loads(path.read_text(encoding="utf8"))


def synthesize(worker, bundle, voice, items, out, profile=None):
    request = {"voice": "mine" if profile else voice, "language": "auto", "chunks": [x[1] for x in items]}
    start = time.perf_counter()
    payload = json.dumps(request).encode()
    command = [worker, bundle]
    if profile is not None:
        command.append("personal")
        payload = profile + payload
    response = subprocess.check_output(command, input=payload, timeout=900)
    duration = time.perf_counter() - start
    clips = [bytearray() for _ in items]
    cursor = previous = 0
    while True:
        part, n = struct.unpack_from(">ii", response, cursor)
        cursor += 8
        if part == -1:
            assert n == 0 and cursor == len(response)
            break
        assert previous <= part < len(items) and 0 < n <= 16384 and n % 2 == 0
        assert cursor + n <= len(response)
        clips[part].extend(response[cursor:cursor+n])
        cursor += n
        previous = part
    files = []
    for i, clip in enumerate(clips):
        if len(clip) < 1600:
            raise ValueError(f"Missing audio for sample {i}")
        name = out / f"{voice}-{i:02d}.s16"
        name.write_bytes(clip)
        with wave.open(str(name.with_suffix(".wav")), "wb") as audio:
            audio.setparams((1, 2, 24000, 0, "NONE", "not compressed"))
            audio.writeframes(clip)
        files.append(name)
    print(worker.name, voice, "elapsed", round(duration, 2), "audio", round(sum(map(len, clips))/48000, 2),
          flush=True)
    return files


def enroll(args):
    # Same five seconds for both workers. Use only generated stock sound, no user files.
    # No templates or model embeddings are saved.
    clip = [["ru", "Сегодня утром мы встретились на вокзале и вместе поехали "
                   "смотреть старый город, его прекрасные парки и набережную."]]
    folder = args.out / "prompt"
    folder.mkdir(exist_ok=True, parents=True)
    for voice in ["f", "m"]:
        prompt, = synthesize(args.current, args.pokka, voice, clip, folder)
        data = prompt.read_bytes()[:240000]
        assert len(data) == 240000
        prompt.write_bytes(data)
        with wave.open(str(prompt.with_suffix(".wav")), "wb") as audio:
            audio.setparams((1, 2, 24000, 0, "NONE", "not compressed"))
            audio.writeframes(data)


def encode(worker, args, voice):
    raw = (args.out / "prompt" / f"{voice}-00.s16").read_bytes()
    assert len(raw) == 240000
    # Exercise the phone recorder path, which accepts 16 kHz audio.
    samples = struct.unpack("<120000h", raw)
    mono = struct.pack("<80000h", *(samples[i * 3 // 2] for i in range(80000)))
    result = subprocess.check_output([worker, args.pokka, "encode16"], input=mono, timeout=120)
    assert len(result) == 8 + 63 * 128 and result[:8] == b"PKV1" + struct.pack(">I", 63)
    return result


def words(s):
    # GigaAM applies inverse text normalization (e.g. "15%" and "9:05").
    # Preserve numeric separators and percent signs while ignoring sentence punctuation.
    text = s.lower().replace("ё", "е")
    return re.findall(r"\d+(?:[.:,/]\d+)*|[^\W\d_]+|%", text)


def distance(reference, hypothesis):
    row = list(range(len(hypothesis) + 1))
    for i, token in enumerate(reference, 1):
        nxt = [i]
        for j, other in enumerate(hypothesis, 1):
            nxt.append(min(nxt[-1]+1, row[j]+1, row[j-1]+(token != other)))
        row = nxt
    return row[-1]


def analyze(args, items, files):
    src = ROOT / "app/src/main/java/dev/pocketllama/voice"
    jar = verified(args.ort, ORT)
    classes = args.out / "classes"
    classes.mkdir(exist_ok=True)
    subprocess.run([
        "javac", "--release", "11", "-d", classes, "-cp", jar, "-encoding", "UTF-8",
        *(src / (k + ".java") for k in ["SpeechRecognizer", "SpeechModels", "GigaAmCtc",
                                          "SignalFeatures", "SpeakerClusters"]),
        HERE / "mobile/SpokenProbe.java",
    ], check=True)
    prompts = args.out / "prompt" if args.profiles else "-"
    with (args.out / "ort.log").open("wb") as log:
        lines = subprocess.check_output([
            args.java21, *JVM, "-cp", os.pathsep.join(map(str, [classes, jar])),
            "dev.pocketllama.voice.SpokenProbe", args.speech, prompts, *[r["file"] for r in files]
        ], stderr=log).decode("utf8").splitlines()
    transcriptions = {int(i): text.strip() for _, i, text in
                      (l.split(" ", 2) for l in lines if l.startswith("TEXT "))}
    assert len(transcriptions) == len(files)
    if args.profiles:
        pairs = [line.split() for line in lines if line.startswith("PAIR ")]
        assert len(pairs) == len(files)
        for _, index, f, m in pairs:
            row = files[int(index)]
            pair = {"f": float(f), "m": float(m)}
            row["cosine"] = pair[row["voice"]]
            row["otherCosine"] = pair["m" if row["voice"] == "f" else "f"]
    totals = {}
    for i, row in enumerate(files):
        lang, _, _, reference = items[row["sample"]]
        got = transcriptions[i]
        errors = distance(words(reference), words(got))
        row.update(file=row["file"].name, recognized=got, errors=errors, reference=reference)
        stats = totals.setdefault(row["side"] + "-" + lang, {"words": 0, "errors": 0, "exact": 0, "clips": 0})
        stats["words"] += len(words(reference))
        stats["errors"] += errors
        stats["clips"] += 1
        stats["exact"] += int(errors == 0)
    return {"totals": totals, "results": files}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--reference", type=Path, required=True, help="Previous host pocket-tts executable")
    p.add_argument("--current", type=Path, required=True, help="New host pocket-tts executable")
    p.add_argument("--pokka", type=Path, required=True)
    p.add_argument("--speech", type=Path, required=True)
    p.add_argument("--out", type=Path, default=ROOT / "build/bench/spoken")
    p.add_argument("--voices", nargs="+", choices=["f", "m"], default=["f", "m"])
    p.add_argument("--ort", type=Path, required=True)
    p.add_argument("--java21", default="java")
    p.add_argument("--profiles", action="store_true", help="Use two synthetic five-second RU profiles")
    p.add_argument("--replay", action="store_true")
    p.add_argument("--holdout", action="store_true", help="Use the separately specified second set")
    args = p.parse_args()
    if args.holdout:
        args.out = args.out / "holdout"
    if args.profiles:
        args.out = args.out / "profiles"
    for base, spec in [(args.pokka, ROOT / "pokka.lock.json"), (args.speech, ASSETS / "speech/manifest.json")]:
        for item in read(spec)["files"]:
            verified(base / item["name"], item["sha256"])
    items = read(HERE / ("spoken-holdout.json" if args.holdout else "spoken-values.json"))
    assert len(items) == 20 and all(len(row) == 4 and row[0] in ("ru", "en") for row in items)
    files = []
    if args.profiles and not args.replay:
        enroll(args)
    workers = [("reference", args.reference), ("current", args.current)]
    for voice in args.voices:
        for side, worker in workers:
            out = args.out / side
            out.mkdir(exist_ok=True, parents=True)
            if not args.replay:
                profile = encode(worker, args, voice) if args.profiles else None
                synthesize(worker, args.pokka, voice, items, out, profile)
            for i in range(len(items)):
                files.append({"side": side, "voice": voice, "sample": i, "file": out / f"{voice}-{i:02d}.s16"})
        workers.reverse()
    result = analyze(args, items, files)
    print(result["totals"])
    (args.out / "report.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf8")


if __name__ == "__main__":
    main()
