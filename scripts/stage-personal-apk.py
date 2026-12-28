"""Compatibility command. The Play APK already contains the direct video importer."""
import argparse
from pathlib import Path
import shutil
from zipfile import ZipFile

import app_assets

ROOT = Path(__file__).resolve().parents[1]


def stage(source, target):
    with ZipFile(source) as original:
        # Accept only unsigned universal APKs, never patch an installed release.
        if any(n.upper().startswith('META-INF/') for n in original.namelist()):
            raise ValueError('Expected unsigned bundletool output')
        with source.open('rb') as stream:
            stream.seek(original.start_dir - 16)
            if stream.read(16) == b'APK Sig Block 42':
                raise ValueError('Already signed')
        app_assets.verify(ROOT, original, 'play')
    # The APK is already complete. Never append a second copy of an adapter.
    with source.open('rb') as src, target.open('xb') as dst:
        shutil.copyfileobj(src, dst, length=1024 * 1024)
    print('Verified universal APK copied for signing:', target)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    stage(args.source, args.output)
