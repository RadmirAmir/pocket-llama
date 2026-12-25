#!/usr/bin/env python3
"""Restore scanner libraries. Optional Surya weights require a separate setup step."""
import argparse
import json
from pathlib import Path
from pinned_download import install_components, matches, scanner_archive

ROOT = Path(__file__).resolve().parents[1]


def restore(artifact):
    install_components(ROOT, artifact['files'], lambda: scanner_archive(ROOT, artifact))


def main():
    argparse.ArgumentParser(description=__doc__).parse_args()
    lock = json.loads((ROOT / 'scanner-runtime.lock.json').read_bytes())
    for artifact in lock['artifacts']:
        restore(artifact)
    for item in lock['files']:
        if not matches(ROOT / item['path'], item['sha256'], item['bytes']):
            raise SystemExit('Scanner runtime mismatch: ' + item['path'])
    print('Pinned scanner assets and runtime verified')


if __name__ == '__main__':
    main()
