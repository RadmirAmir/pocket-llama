#!/usr/bin/env python3
"""Restore official, pinned PaddleOCR ONNX assets. Build-time only; never runs on the phone."""
import json
from pathlib import Path
from pinned_download import digest, fetch
import yaml

ROOT = Path(__file__).resolve().parents[1]


def main():
    assets = ROOT / 'app/src/main/assets/ocr'
    assets.mkdir(parents=True, exist_ok=True)
    for item in json.loads((ROOT / 'ocr-models.lock.json').read_text())['models']:
        fetch(item['url'], assets / item['name'], item['sha256'], item['bytes'])
    alphabet = yaml.safe_load((assets / 'rec.yml').read_text(encoding='utf8'))['PostProcess']['character_dict']
    if any('\n' in character for character in alphabet): raise ValueError('Invalid dictionary')
    (assets / 'characters.txt').write_bytes(('\n'.join(alphabet) + '\n').encode('utf8'))
    for item in json.loads((assets / 'manifest.json').read_text())['files']:
        path = assets / item['name']
        if path.stat().st_size != item['bytes'] or digest(path) != item['sha256']: raise ValueError('OCR derived asset mismatch: ' + item['name'])
    print('All pinned OCR assets verified')
if __name__ == '__main__': main()
