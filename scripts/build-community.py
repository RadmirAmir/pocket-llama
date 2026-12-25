#!/usr/bin/env python3
"""Assemble the GitHub edition with a fresh manifest, resources and release DEX.

For 4.0.0 the native workers, screens, model files and license notices are
identical to the published 0.17.1 build. Reuse only those checked entries. No
previous signature, executable DEX, manifest, or package metadata is inherited.
The signing key is local. This script only produces an unsigned, aligned APK.
"""
import argparse
import copy
from hashlib import sha256, file_digest
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

from app_assets import verify

ROOT = Path(__file__).resolve().parents[1]
REFERENCE = "c7dc20f82f9f02ec56a0bca4d900b03bdefb6f24bc2c862cf090d44ee8e19aa8"
SDK = runpy.run_path(str(ROOT / 'scripts/build-apk.py'))


def digest(path):
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def verified_jars(folder):
    result = []
    for group in ('speech', 'scanner', 'security'):
        lock = json.loads((ROOT / f'{group}-runtime.lock.json').read_bytes())
        files = list(lock.get('files', []))
        for artifact in lock.get('artifacts', []):
            files.extend(artifact['files'])
        for item in files:
            path = Path(item['path'])
            if path.suffix != '.jar':
                continue
            jar = folder / path.name
            if jar.stat().st_size != item['bytes'] or digest(jar) != item['sha256']:
                raise ValueError(f'Wrong dependency: {path.name}')
            result.append(jar)
    if len(result) != 6 or len(set(result)) != len(result):
        raise ValueError('Unexpected release dependency set')
    return result


def payload(item):
    return item.filename.startswith(('assets/', 'lib/arm64-v8a/')) and not item.is_dir()


def transfer(src, dest, item):
    # Keep compressed bytes identical so that release reconstruction needs only
    # the new code, resource table, ZIP headers and public signature block.
    # ZipFile.open validates the local header and positions the reader at the
    # payload. The reopened destination is fully CRC-checked before signing.
    with src.open(item):
        start = src.fp.tell()
    info = copy.copy(item)
    info.header_offset = dest.fp.tell()
    info.extra = b''
    info.flag_bits = 0
    dest.fp.write(info.FileHeader())
    src.fp.seek(start)
    left = item.compress_size
    while left:
        chunk = src.fp.read(min(1024 * 1024, left))
        if not chunk:
            raise ValueError('Incomplete payload')
        dest.fp.write(chunk)
        left -= len(chunk)
    dest.filelist.append(info)
    dest.NameToInfo[info.filename] = info
    dest.start_dir = dest.fp.tell()


def build(args):
    config = json.loads((ROOT / 'distribution/release.json').read_bytes())
    package = config['githubApplicationId']
    if config['versionName'] != '4.0.0' or package != 'dev.pocketllama.community':
        raise ValueError('Use the corresponding SDK workflow for a different release')
    if args.out.exists() or digest(args.base) != REFERENCE:
        raise ValueError('Expected the published 0.17.1 APK and a new output path')
    jars = verified_jars(args.jars)
    binary = 'zipalign.exe' if os.name == 'nt' else 'zipalign'
    args.out.parent.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=args.out.parent) as tmp, ZipFile(args.base) as src:
        verify(ROOT, src, 'community')
        if len(src.namelist()) != len(set(src.namelist())):
            raise ValueError('Duplicate input')
        runtime = json.loads(src.read('assets/distribution.json'))
        if not runtime['suryaEnabled'] or any(runtime[key] != config['publisher'][key] for key in
                ('catalogUrl', 'supportEmail', 'privacyPolicyUrl', 'reportingUrl')):
            raise ValueError('Changed channel settings require a fresh distribution build')
        folder = Path(tmp)
        SDK['compile_app'](folder, package, config, args.jdk, args.tools, args.android, jars)
        compiled = sorted((folder / 'dex').glob('*.dex'))
        if [p.name for p in compiled] != ['classes.dex']:
            raise ValueError('Unexpected DEX set')
        unsigned = folder / 'unsigned.apk'
        shutil.copyfile(folder / 'resources.ap_', unsigned)
        with ZipFile(unsigned, 'a', compression=ZIP_DEFLATED, compresslevel=9) as dest:
            # Freeze the initial release builder's DOS timestamp and file mode.
            # ZIP metadata is part of the signed APK.
            info = ZipInfo('classes.dex', (2026, 12, 26, 1, 41, 26))
            info.create_system = 0
            info.external_attr = 0o100666 << 16
            dest.writestr(info, compiled[0].read_bytes(), compress_type=ZIP_DEFLATED, compresslevel=9)
            for entry in src.infolist():
                if payload(entry):
                    transfer(src, dest, entry)
        target = folder / 'aligned.apk'
        subprocess.run([args.tools / binary, '-P', '16', '4', unsigned, target], check=True)
        with ZipFile(target) as out:
            if out.testzip() or sha256(out.read('classes.dex')).hexdigest() != digest(compiled[0]):
                raise ValueError('Corrupt aligned output')
            verify(ROOT, out, 'community')
            for name in ('AndroidManifest.xml', 'resources.arsc', 'classes.dex'):
                print(name, sha256(out.read(name)).hexdigest(), out.getinfo(name).compress_size)
        target.rename(args.out)
    print('Aligned unsigned APK', args.out.name, args.out.stat().st_size, digest(args.out))


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--base', type=Path, required=True)
    cli.add_argument('--out', type=Path, required=True)
    cli.add_argument('--jdk', type=Path, required=True)
    cli.add_argument('--tools', type=Path, required=True, help='Android build-tools 36.0.0')
    cli.add_argument('--android', type=Path, required=True, help='Platform 36 android.jar')
    cli.add_argument('--jars', type=Path, default=ROOT / 'app/libs')
    build(cli.parse_args())
