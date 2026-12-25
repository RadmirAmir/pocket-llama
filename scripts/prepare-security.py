#!/usr/bin/env python3
"""Restore the pinned SQLCipher, AndroidX and Kotlin components."""
import json
from pathlib import Path
from pinned_download import fetch, install_components

ROOT = Path(__file__).resolve().parents[1]


def restore(artifact):
    url = artifact['url']
    target = ROOT / '.cache/security' / url.rsplit('/', 1)[-1]
    install_components(ROOT, artifact['files'], lambda: fetch(url, target, artifact['sha256']))


if __name__ == '__main__':
    for item in json.loads((ROOT / 'security-runtime.lock.json').read_bytes())['artifacts']:
        restore(item)
    print('Security runtime verified')
