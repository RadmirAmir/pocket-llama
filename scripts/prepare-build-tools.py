#!/usr/bin/env python3
import json
from pathlib import Path
from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]
entry = json.loads((ROOT / 'distribution/build-tools.lock.json').read_text())['bundletool']
fetch(entry['url'], ROOT / 'build/tools/bundletool.jar', entry['sha256'])
print('Pinned official bundletool ready')
