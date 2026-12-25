#!/usr/bin/env python3
"""Restore the pinned, bundled Nemotron Q8 model; inference needs no network."""
from pathlib import Path
import json
from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]


def prepare():
    lock = json.loads((ROOT / 'diarization.lock.json').read_text())
    item = lock['model']
    dest = ROOT / 'app/src/main/assets/diarization' / item['name']
    fetch(item['source'], dest, item['sha256'], item['bytes'], timeout=180)
    manifest = {'engine': lock['engine'], 'files': [item]}
    (dest.parent / 'manifest.json').write_bytes((json.dumps(manifest, indent=2) + '\n').encode('utf8'))
    print('Pinned Nemotron Q8 model verified', flush=True)


if __name__ == '__main__':
    prepare()
