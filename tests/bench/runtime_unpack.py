"""Compare host Python allocations for the same pinned OpenCV archive, with no network."""
import argparse
import json
from pathlib import Path
import statistics
import sys
from tempfile import TemporaryDirectory
import tracemalloc
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
from pinned_download import install_components, matches


def baseline(root, archive, items):
    # Keep the former scanner extraction here only, for a reproducible reference.
    with ZipFile(archive) as z:
        for item in items:
            target = root / item['path']
            target.parent.mkdir(parents=True, exist_ok=True)
            name = 'classes.jar' if target.suffix == '.jar' else 'jni/arm64-v8a/' + target.name
            target.write_bytes(z.read(name))


def current(root, archive, items):
    install_components(root, items, lambda: archive)


def measure(loader, archive, items):
    with TemporaryDirectory() as temp:
        out = Path(temp)
        tracemalloc.start()
        try:
            loader(out, archive, items)
            peak = tracemalloc.get_traced_memory()[1]
        finally:
            tracemalloc.stop()
        for item in items:
            if not matches(out / item['path'], item['sha256'], item['bytes']):
                raise ValueError('Unexpected library content')
        return peak


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('archive', nargs='?', type=Path)
    args = parser.parse_args()
    lock = json.loads((ROOT / 'scanner-runtime.lock.json').read_bytes())
    entry = next(a for a in lock['artifacts'] if '/opencv/' in a['source'])
    path = args.archive or ROOT / 'build/scanner-download' / entry['source'].rsplit('/', 1)[-1]
    if not matches(path, entry['sha256'], entry['bytes']):
        raise SystemExit('Pass the pinned OpenCV AAR or run scripts/prepare-scanner.py')
    samples = {baseline: [], current: []}
    for trial in range(4):
        for loader in (list(samples) if trial % 2 == 0 else reversed(samples)):
            samples[loader].append(measure(loader, path, entry['files']))
    for loader, values in samples.items():
        print(loader.__name__, 'tracemalloc peak bytes', values, 'median', statistics.median(values))


if __name__ == '__main__':
    main()
