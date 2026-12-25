#!/usr/bin/env python3
"""Pin the detector, three recognizers and their respective CTC alphabets."""
import json
from pathlib import Path

import yaml

from pinned_download import fetch, matches

ROOT = Path(__file__).resolve().parents[1]
GRAPHS = ('det', 'rec', 'standard', 'english')
DICTIONARIES = ['characters.txt', 'english-characters.txt']


def alphabet(path):
    data = yaml.safe_load(path.read_text(encoding='utf8'))['PostProcess']
    chars = data['character_dict']
    if (data['name'] != 'CTCLabelDecode' or not chars or
            any(not isinstance(c, str) or not c or '\n' in c or '\r' in c for c in chars)):
        raise ValueError('Invalid dictionary in ' + path.name)
    return ('\n'.join(chars) + '\n').encode('utf8')


def main():
    assets = ROOT / 'app/src/main/assets/ocr'
    assets.mkdir(parents=True, exist_ok=True)
    items = json.loads((ROOT / 'ocr-models.lock.json').read_text(encoding='utf8'))['models']
    if [s['name'] for s in items] != [g + ext for g in GRAPHS for ext in ('.onnx', '.yml')]:
        raise ValueError('Unexpected OCR lock')
    files = json.loads((assets / 'manifest.json').read_text(encoding='utf8'))['files']
    graphs = [{k: s[k] for k in ('name', 'bytes', 'sha256')} for s in items if s['name'].endswith('.onnx')]
    if files[:-2] != graphs or [item['name'] for item in files[-2:]] != DICTIONARIES:
        raise ValueError('OCR manifest and model lock disagree')
    for item in items:
        fetch(item['url'], assets / item['name'], item['sha256'], item['bytes'])
    data = alphabet(assets / 'rec.yml')
    if data != alphabet(assets / 'standard.yml'):
        raise ValueError('Incompatible OCR alphabets')
    decoder = yaml.safe_load((assets / 'det.yml').read_text(encoding='utf8'))['PostProcess']
    if (decoder['name'], decoder['thresh'], decoder['box_thresh'], decoder['unclip_ratio']) != (
            'DBPostProcess', .2, .4, 1.4):
        raise ValueError('Check DB thresholds in OcrComponents and OcrGeometry')
    for item, content in zip(files[-2:], (data, alphabet(assets / 'english.yml'))):
        dictionary = assets / item['name']
        if not dictionary.exists() or dictionary.read_bytes() != content:
            dictionary.write_bytes(content)
        if not matches(dictionary, item['sha256'], item['bytes']):
            raise ValueError('OCR dictionary and manifest disagree')
    print('Verified OCR detector, three recognizers and two alphabets')


if __name__ == '__main__':
    main()
