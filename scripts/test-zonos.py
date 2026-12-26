#!/usr/bin/env python3
"""Exercise an actual CPU worker with synthetic speech, entirely in memory."""
from array import array
import argparse
import json
import os
from pathlib import Path
import struct
import subprocess
from threading import Timer
import time

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / "zonos.lock.json").read_text(encoding="utf-8"))
CACHE = ROOT / ".cache/zonos" / LOCK["revision"]


def encode(cmd, pcm, status):
    p = subprocess.run([*cmd, "encode16"], input=pcm, capture_output=True, timeout=60)
    assert p.returncode == status, p.returncode
    if status:
        assert not p.stdout
    else:
        assert len(p.stdout) == 776 and p.stdout[:8] == b"Z3V1\x00\x00\x00\xc0"
    return p.stdout


def speak(cmd, phrases, profile=b""):
    request = profile + json.dumps({"voice": "mine" if profile else "f",
                                    "chunks": phrases}, ensure_ascii=False).encode()
    start = time.monotonic()
    first = None
    parts = [bytearray() for _ in phrases]
    last, packets = -1, 0
    with subprocess.Popen([*cmd, *(["personal"] if profile else [])], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, stderr=subprocess.DEVNULL) as child:
        timeout = Timer(240, child.kill)
        timeout.start()
        try:
            child.stdin.write(request)
            child.stdin.close()
            while True:
                packet = child.stdout.read(8)
                assert len(packet) == 8, "unexpected EOF before synthesis completed"
                part, size = struct.unpack(">ii", packet)
                if (part, size) == (-1, 0):
                    break
                assert 0 <= part < len(parts) and last <= part <= last + 1
                assert 0 < size <= 16384 and size % 2 == 0
                pcm = child.stdout.read(size)
                assert len(pcm) == size
                if first is None:
                    first = time.monotonic() - start
                    assert child.poll() is None, "no audio before process exit"
                packets += 1
                parts[part].extend(pcm)
                last = part
            assert child.stdout.read(1) == b"" and child.wait() == 0
        finally:
            timeout.cancel()
            if child.poll() is None:
                child.kill()
    assert packets > len(parts) and all(len(p) >= 8820 and any(p) for p in parts)
    duration = sum(map(len, parts)) / 88200
    wall = time.monotonic() - start
    print(f"PASS host streamed {len(parts)} parts in {packets} packets. "
          f"Cold first PCM {first:.2f}s, audio {duration:.2f}s, wall {wall:.2f}s, RTF {wall/duration:.2f}.")
    return array("h", b"".join(parts))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--worker", type=Path, default=ROOT / "build/zonos-host" /
                        ("pocket_zonos.exe" if os.name == "nt" else "pocket_zonos"))
    args = parser.parse_args()
    cmd = [args.worker, CACHE]
    encode(cmd, bytes(15999), 1)
    encode(cmd, bytes(96000), 2)
    encode(cmd, b"\xff\x7f\x00\x80" * 24000, 3)
    for op, payload in [("personal", b"PKV1"), ("personal", b"Z3V1\x00\x00\x00\xc0" + bytes(768)),
                        ("", b"{}"), ("", b'{"voice":"mine","chunks":["a"]}')]:
        p = subprocess.run([*cmd, op], input=payload, capture_output=True, timeout=5)
        assert p.returncode == 1 and not p.stdout
    audio = speak(cmd, ["Hello! This is a test.", "Привет, как дела?"])
    # This is a test fixture only. The production microphone already provides 16 kHz mono.
    pcm = array("h", (audio[i * 44100 // 16000 % len(audio)] for i in range(64000)))
    profile = encode(cmd, pcm.tobytes(), 0)
    speak(cmd, ["Добрый день!"], profile)
    print("PASS private MECT-B2 enrollment, profile reuse, malformed input and signal checks.")


if __name__ == "__main__":
    main()
