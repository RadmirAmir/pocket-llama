#!/usr/bin/env python3
"""Restore the archived Moonshine runtime for maintenance of older releases."""
import json
from pathlib import Path
from pinned_download import fetch, install_components

ROOT = Path(__file__).resolve().parents[1]


def main():
    runtime = json.loads((ROOT / 'moonshine-runtime.lock.json').read_bytes())
    archive = ROOT / '.cache/runtime/moonshine-voice.aar'
    install_components(ROOT, runtime['files'],
                       lambda: fetch(runtime['source'], archive, runtime['aar_sha256']))
    models = json.loads((ROOT / 'moonshine-models.lock.json').read_bytes())
    assets = ROOT / 'app/src/main/assets/moonshine'
    for item in models['files']:
        fetch(item['url'], assets / item['name'], item['sha256'], item['bytes'])
    (assets / 'manifest.json').write_bytes((json.dumps(models, indent=2) + '\n').encode('utf-8'))
    print('Pinned Moonshine Streaming Medium runtime and English assets verified', flush=True)


if __name__ == '__main__':
    main()
