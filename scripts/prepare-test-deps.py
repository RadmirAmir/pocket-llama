#!/usr/bin/env python3
import json
from pathlib import Path
from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]
entry = json.loads((ROOT / 'distribution/test-deps.lock.json').read_text())['json']
fetch(entry['url'], ROOT / 'build/test-deps/json.jar', entry['sha256'])
print('Pinned host JSON dependency ready')
