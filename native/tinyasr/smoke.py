#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Exercise a native CLI with an uncompressed model and one short PCM speech recording."""
import argparse
import json
import math
import struct
import subprocess
import threading
from pathlib import Path


def frame(data):
    return struct.pack("<I", len(data) // 2) + data


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("executable", type=Path)
    p.add_argument("--model", required=True, type=Path)
    p.add_argument("--vad", required=True, type=Path)
    p.add_argument("--lang", required=True)
    p.add_argument("--pcm", required=True, type=Path)
    args = p.parse_args()
    pcm = args.pcm.read_bytes()
    if not 2 <= len(pcm) <= 3_840_000 or len(pcm) % 2:
        p.error("provide a 16 kHz S16LE mono speech clip of at most 120 seconds")
    cmd = [str(args.executable.resolve()), "--model", str(args.model), "--vad", str(args.vad),
           "--lang", args.lang, "--threads", "2", "--beam", "4"]
    raw = subprocess.run(cmd + ["--raw"], input=pcm, check=True, timeout=120,
                         stdout=subprocess.PIPE)
    reference = json.loads(raw.stdout)
    assert isinstance(reference, list) and reference, "sample needs recognizable speech"
    previous = 0
    for w in reference:
        assert set(w) == {"start", "end", "text", "join"}
        assert isinstance(w["text"], str) and type(w["join"]) is bool
        assert math.isfinite(w["end"]) and previous <= w["start"] < w["end"]
        assert w["end"] <= len(pcm) / 32000 + 1e-5
        previous = w["start"]
    # Keep stdin open when reading each response to ensure the child flushes by itself.
    with subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.PIPE) as child:
        watchdog = threading.Timer(120, child.kill)
        watchdog.start()
        try:
            assert child.stdout.readline() == b"READY\n"
            for payload, expected in ((pcm, reference), (bytes(32000), []), (pcm, reference)):
                packet = frame(payload)
                child.stdin.write(packet[:1])
                child.stdin.flush()
                child.stdin.write(packet[1:])
                child.stdin.flush()
                assert json.loads(child.stdout.readline()) == expected
            child.stdin.close()
            assert child.stdout.read() == b""
            assert child.wait(timeout=15) == 0
        finally:
            watchdog.cancel()
            if child.poll() is None:
                child.kill()
    for extra, payload in (
        ([], b"\x01\x02"),
        ([], bytes(4)),
        ([], struct.pack("<I", 1_920_001)),
        ([], struct.pack("<I", 2) + bytes(3)),
        (["--raw"], b"\x01"),
        (["--unexpected", "1"], b""),
        (["--lang", args.lang], b""),
    ):
        r = subprocess.run(cmd + extra, input=payload, stdout=subprocess.PIPE,
                           stderr=subprocess.PIPE, timeout=45)
        assert r.returncode and r.stderr, "invalid input must fail"
    print("OK: raw, framed, repeated speech, silence, EOF, invalid framing and flags.",
          len(reference), "words")


if __name__ == "__main__":
    main()
