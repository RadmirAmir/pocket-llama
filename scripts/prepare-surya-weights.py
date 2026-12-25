#!/usr/bin/env python3
"""Prepare the pinned optional Surya package on the build machine."""
import argparse
import json
from pathlib import Path
from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--accept-model-license', action='store_true')
    if not parser.parse_args().accept_model_license:
        parser.error('Read notices/Surya-weights.txt. Pass --accept-model-license only for a permitted use. '
                     'This does not grant redistribution rights.')
    lock = json.loads((ROOT / 'scanner-runtime.lock.json').read_bytes())['surya']
    for item in lock['models']:
        name = item['name']
        url = f"https://huggingface.co/{lock['repository']}/resolve/{lock['revision']}/{name}"
        fetch(url, ROOT / '.cache/surya' / name, item['sha256'], item['bytes'])
        print('Verified', name, flush=True)


if __name__ == '__main__':
    main()
