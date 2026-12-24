#!/usr/bin/env python3
"""Verify v1 files in both directions with an unmodified older source checkout."""
from pathlib import Path
import argparse
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def compile_at(source, output):
    base = source / 'app/src/main/java/dev/pocketllama'
    output.mkdir()
    subprocess.run(['javac', '--release', '11', '-encoding', 'UTF-8', '-d', output,
                    base / 'security/ChunkedFile.java', base / 'voice/PcmFile.java',
                    ROOT / 'tests/MediaCompatibilityTests.java'], check=True)


def run(classes, action, path):
    subprocess.run(['java', '-XX:-UsePerfData', '-cp', classes, 'MediaCompatibilityTests',
                    action, path], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('baseline', type=Path)
    source = parser.parse_args().baseline.resolve()
    if source == ROOT:
        parser.error('Choose a separate reference checkout')
    (ROOT / 'build').mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=ROOT / 'build') as tmp:
        folder = Path(tmp)
        old, new = folder / 'baseline', folder / 'candidate'
        compile_at(source, old)
        compile_at(ROOT, new)
        for writer, reader in ((old, new), (new, old)):
            path = folder / f'{writer.name}-to-{reader.name}.pka'
            run(writer, 'write', path)
            run(reader, 'verify', path)


if __name__ == '__main__':
    main()
