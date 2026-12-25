#!/usr/bin/env python3
"""Restore only pinned Russian and US English assets. Never stage partial downloads."""
import concurrent.futures
import json
from pathlib import Path
from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / "pokka.lock.json").read_text(encoding="utf8"))
CACHE = ROOT / ".cache/pokka" / LOCK["revision"]


def restore(spec):
    name = spec['name']
    url = 'https://huggingface.co/{repository}/resolve/{revision}/{variant}/'.format(**LOCK) + name
    fetch(url, CACHE / name, spec['sha256'], spec['bytes'], timeout=150)


if __name__ == "__main__":
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(restore, LOCK["files"]))
    print("PASS: verified Pokka Mini weights, frontends and four preset voices")
