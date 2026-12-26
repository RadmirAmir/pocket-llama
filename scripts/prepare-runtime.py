#!/usr/bin/env python3
"""Restore reviewed runtime dependencies. Native llama binaries are built separately."""
import argparse
import json
from pathlib import Path
import subprocess
import sys

from pinned_download import install_components, onnx_archive

ROOT = Path(__file__).resolve().parents[1]


def prepare_onnx():
    lock = json.loads((ROOT / 'speech-runtime.lock.json').read_text())
    install_components(ROOT, lock['files'], lambda: onnx_archive(ROOT, lock))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--personal', action='store_true')
    parser.add_argument('--channel', choices=['community', 'play', 'personal'], default='community')
    parser.parse_args()
    prepare_onnx()
    for runtime in ('security', 'ocr', 'speech', 'diarization', 'scanner', 'video', 'search', 'pokka', 'streaming', 'zonos'):
        subprocess.run([sys.executable, str(ROOT / 'scripts' / f'prepare-{runtime}.py')],
                       cwd=ROOT, check=True)
    print('Runtime restored. Build llama, diarization, Pokka and Zonos before Gradle.')


if __name__ == '__main__':
    main()
