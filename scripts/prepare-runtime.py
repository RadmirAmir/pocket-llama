#!/usr/bin/env python3
"""Restore reviewed runtime dependencies. Native llama binaries are built separately."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import zipfile

from pinned_download import matches, onnx_archive

ROOT = Path(__file__).resolve().parents[1]


def prepare_onnx():
    lock = json.loads((ROOT / 'speech-runtime.lock.json').read_text())
    if all(matches(ROOT / f['path'], f['sha256'], f['bytes']) for f in lock['files']):
        return
    with zipfile.ZipFile(onnx_archive(ROOT, lock)) as archive:
        for item in lock['files']:
            target = ROOT / item['path']
            name = 'classes.jar' if target.suffix == '.jar' else 'jni/arm64-v8a/' + target.name
            data = archive.read(name)
            if len(data) != item['bytes'] or hashlib.sha256(data).hexdigest() != item['sha256']:
                raise ValueError('ONNX Runtime component mismatch')
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--personal', action='store_true')
    parser.add_argument('--channel', choices=['community', 'play', 'personal'], default='community')
    parser.parse_args()
    prepare_onnx()
    for runtime in ('security', 'ocr', 'speech', 'diarization', 'scanner', 'video', 'search', 'pokka'):
        subprocess.run([sys.executable, str(ROOT / 'scripts' / f'prepare-{runtime}.py')],
                       cwd=ROOT, check=True)
    print('Runtime restored. Build llama and Pokka before Gradle.')


if __name__ == '__main__':
    main()
