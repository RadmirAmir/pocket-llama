#!/usr/bin/env python3
"""Restore the reviewed GigaAM v4 CPU export, matching vocabulary, VAD and CAM++.

The INT8 graph ships unchanged. The old v3-specific ConvInteger rewrite is
incompatible with this export. All checks run before an asset is staged.
"""
import hashlib
import json
from pathlib import Path
import shutil
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def valid(path, item):
    if not path.is_file() or path.stat().st_size != item['bytes']:
        return False
    with path.open('rb') as source:
        return hashlib.file_digest(source, 'sha256').hexdigest() == item['sha256']


def restore(assets, item):
    target = assets / item['name']
    if valid(target, item):
        return
    partial = target.with_name(target.name + '.part')
    try:
        with urllib.request.urlopen(item['url'], timeout=180) as response, partial.open('wb') as output:
            shutil.copyfileobj(response, output, 1024 * 1024)
        if not valid(partial, item):
            raise ValueError('Speech checksum failed: ' + item['name'])
        partial.replace(target)
    finally:
        partial.unlink(missing_ok=True)


def main():
    assets = ROOT / 'app/src/main/assets/speech'
    models = json.loads((ROOT / 'speech-models.lock.json').read_text())['models']
    manifest = json.loads((assets / 'manifest.json').read_text())
    expected = [{k: item[k] for k in ('name', 'bytes', 'sha256')} for item in models]
    if manifest['files'] != expected or manifest['version'] != 2:
        raise ValueError('Speech manifest and model lock disagree')
    for item in models:
        restore(assets, item)
        print('Verified', item['name'], item['bytes'], item['sha256'], flush=True)


if __name__ == '__main__':
    main()
