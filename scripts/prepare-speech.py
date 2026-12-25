#!/usr/bin/env python3
"""Restore the reviewed GigaAM v4 CPU export, matching vocabulary, VAD and CAM++.

The INT8 graph ships unchanged. The old v3-specific ConvInteger rewrite is
incompatible with this export. All checks run before an asset is staged.
"""
import json
from pathlib import Path
from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]


def main():
    assets = ROOT / 'app/src/main/assets/speech'
    models = json.loads((ROOT / 'speech-models.lock.json').read_text())['models']
    manifest = json.loads((assets / 'manifest.json').read_text())
    expected = [{k: item[k] for k in ('name', 'bytes', 'sha256')} for item in models]
    if manifest['files'] != expected or manifest['version'] != 2:
        raise ValueError('Speech manifest and model lock disagree')
    for item in models:
        fetch(item['url'], assets / item['name'], item['sha256'], item['bytes'], timeout=180)
        print('Verified', item['name'], item['bytes'], item['sha256'], flush=True)


if __name__ == '__main__':
    main()
