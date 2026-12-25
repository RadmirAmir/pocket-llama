#!/usr/bin/env python3
"""Restore the pinned official SQLCipher/AndroidX/Kotlin runtime and verify every component."""
import hashlib
import json
from pathlib import Path
import zipfile
from pinned_download import fetch, matches

ROOT = Path(__file__).resolve().parents[1]
for artifact in json.loads((ROOT / 'security-runtime.lock.json').read_text())['artifacts']:
    files = artifact['files']
    if all(matches(ROOT / f['path'], f['sha256'], f['bytes']) for f in files):
        continue
    target = ROOT / '.cache/security' / artifact['url'].rsplit('/', 1)[-1]
    fetch(artifact['url'], target, artifact['sha256'])
    with zipfile.ZipFile(target) as archive:
        for f in files:
            content = archive.read(f['entry']) if f['entry'] else target.read_bytes()
            if len(content) != f['bytes'] or hashlib.sha256(content).hexdigest() != f['sha256']:
                raise ValueError('Runtime component checksum mismatch')
            path = ROOT / f['path']
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(content)
    print('Restored', target.name)
print('Security runtime verified')
