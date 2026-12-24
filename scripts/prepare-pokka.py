#!/usr/bin/env python3
"""Restore only pinned Russian and US English assets. Never stage partial downloads."""
import concurrent.futures
import hashlib
import json
from pathlib import Path
import shutil
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
LOCK = json.loads((ROOT / "pokka.lock.json").read_text(encoding="utf8"))
CACHE = ROOT / ".cache/pokka" / LOCK["revision"]


def valid(path, spec):
    if not path.is_file() or path.stat().st_size != spec["bytes"]:
        return False
    with path.open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest() == spec["sha256"]


def restore(spec):
    name = spec["name"]
    dest = CACHE / name
    if valid(dest, spec):
        return
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + '.part')
    url = 'https://huggingface.co/{repository}/resolve/{revision}/{variant}/'.format(**LOCK) + name
    for attempt in range(4):
        try:
            with urllib.request.urlopen(url, timeout=150) as response, tmp.open('wb') as out:
                shutil.copyfileobj(response, out, length=1024 * 1024)
            if not valid(tmp, spec):
                raise ValueError("Pokka checksum mismatch for " + name)
            tmp.replace(dest)
            return
        except (OSError, ValueError):
            if attempt == 3:
                raise
            time.sleep(2 ** attempt)
        finally:
            tmp.unlink(missing_ok=True)


if __name__ == "__main__":
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        list(pool.map(restore, LOCK["files"]))
    print("PASS: verified Pokka Mini weights, frontends and four preset voices")
