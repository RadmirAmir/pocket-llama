#!/usr/bin/env python3
"""Fetch the mobile GGUF set and two preset embeddings. No reference recordings."""
from concurrent.futures import ThreadPoolExecutor
import json
from pathlib import Path

from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / "zonos.lock.json").read_text(encoding="utf-8"))
CACHE = ROOT / ".cache/zonos" / LOCK["revision"]


def restore(entry):
    name = entry["name"]
    folder = "voices/English/" if name.endswith(".npy") else ""
    base = "https://huggingface.co/{repository}/resolve/{revision}/gguf/".format(**LOCK)
    fetch(base + folder + name, CACHE / name, entry["sha256"], entry["bytes"], timeout=180)
    print("Verified", name, flush=True)


if __name__ == "__main__":
    with ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(restore, LOCK["files"]))
