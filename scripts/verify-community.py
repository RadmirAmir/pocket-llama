#!/usr/bin/env python3
"""Freeze and verify a signed GitHub APK using the public reconstruction format."""
import argparse
from hashlib import file_digest
import json
import mmap
import os
from pathlib import Path
import re
import runpy
import struct
import subprocess
import tempfile
from zipfile import ZipFile

from app_assets import verify

ROOT = Path(__file__).resolve().parents[1]
CONFIG = json.loads((ROOT / 'distribution/release.json').read_bytes())
EDITION = CONFIG['githubApplicationId']
VERSION = CONFIG['versionName']
CODE = CONFIG['versionCode']
BUILD = runpy.run_path(str(ROOT / 'scripts/build-community.py'))
COPY = runpy.run_path(str(ROOT / 'scripts/reconstruct-release-apk.py'))
APK = f'PocketLlama-{VERSION}-arm64.apk'


def check(tool_dir, apk):
    if CONFIG['githubCertificateSha256'] != 'c1826fa2cd23482e12cf46806ce92343e768b8ee000ad9e0141e4426039e77b7':
        raise ValueError('Unexpected community signer pin')
    signature = subprocess.check_output([
        'java', '-jar', tool_dir / 'lib/apksigner.jar', 'verify', '--print-certs',
        '--verbose', '--min-sdk-version', '29', apk], text=True, encoding='utf8')
    if ('Verified using v3 scheme (APK Signature Scheme v3): true' not in signature
            or 'Number of signers: 1' not in signature or
            re.findall(r'certificate SHA-256 digest: ([0-9a-f]{64})', signature)
            != [CONFIG['githubCertificateSha256']]):
        raise ValueError('Invalid signature or signer')
    suffix = '.exe' if os.name == 'nt' else ''
    subprocess.run([tool_dir / ('zipalign' + suffix), '-c', '-P', '16', '4', apk], check=True)
    aapt = tool_dir / ('aapt2' + suffix)
    meta = subprocess.check_output([aapt, 'dump', 'badging', apk], encoding='utf8')
    xml = subprocess.check_output([aapt, 'dump', 'xmltree', '--file', 'AndroidManifest.xml', apk],
                                  encoding='utf8')
    for required in [f"package: name='{EDITION}' versionCode='{CODE}' versionName='{VERSION}'",
                     "application-label:'Pocket Llama 4.0'", "native-code: 'arm64-v8a'",
                     "targetSdkVersion:'36'", "minSdkVersion:'29'",
                     "launchable-activity: name='dev.pocketllama.MainActivity'"]:
        if required not in meta:
            raise ValueError('Missing ' + required)
    if ('application-debuggable' in meta or 'networkSecurityConfig(' not in xml or
            'dataExtractionRules(' not in xml or not re.search(r'allowBackup\([^)]+\)=false', xml)
            or re.search(r'(debuggable|usesCleartextTraffic|testOnly)\([^)]+\)=true', xml)):
        raise ValueError('Unexpected manifest policy')
    with ZipFile(apk) as archive:
        if archive.testzip() or any(x.endswith(('.jks', '.p12', '.keystore', '.pka', '.part'))
                                   for x in archive.namelist()):
            raise ValueError('Invalid archive')
        verify(ROOT, archive, 'community')
        dex = archive.read('classes.dex')
        for required in (b'voice/GigaAmCtc;', b'voice/MeetingNotes;', b'voice/TranscriptHighlights;',
                         b'security/PocketApp;', b'security/Vault;', b'voice/WordSpeakers;'):
            if b'Ldev/pocketllama/' + required not in dex:
                raise ValueError('Missing app class')
        if b'dev.pocketllama.preview.' in dex:
            raise ValueError('Embedded preview ID')
    print('Community APK signed, aligned and verified', APK, COPY['digest'](apk))


def offset(stream, info):
    index = info.header_offset
    if stream[index:index+4] != b'PK\x03\x04':
        raise ValueError('Bad local file header')
    return index + 30 + sum(struct.unpack_from('<HH', stream, index+26))


def metadata(path):
    with path.open('rb') as stream:
        return dict(name=path.name, bytes=path.stat().st_size,
                    sha256=file_digest(stream, 'sha256').hexdigest())


def freeze(base, signed, source, folder):
    if not re.fullmatch('[0-9a-f]{40}', source) or signed.name != APK:
        raise ValueError('Expected an immutable source revision and matching filename')
    if COPY['digest'](base) != BUILD['REFERENCE']:
        raise ValueError('Wrong reference')
    literal, manifest = folder / f'{VERSION}.literal.bin', folder / f'{VERSION}.json'
    if manifest.exists() or literal.exists():
        raise FileExistsError('Keep previous release evidence')
    folder.mkdir(parents=True, exist_ok=True)
    plan = []
    with (base.open('rb') as old, signed.open('rb') as new,
          mmap.mmap(old.fileno(), 0, access=mmap.ACCESS_READ) as ref,
          mmap.mmap(new.fileno(), 0, access=mmap.ACCESS_READ) as res,
          ZipFile(base) as src, ZipFile(signed) as dest, literal.open('xb') as payload):
        positions = []
        for item in dest.infolist():
            if not BUILD['payload'](item) or not item.compress_size:
                continue
            other = src.getinfo(item.filename)
            a, b, size = offset(ref, other), offset(res, item), item.compress_size
            if size != other.compress_size or item.CRC != other.CRC:
                raise ValueError('Changed payload ' + item.filename)
            for start in range(0, size, 1048576):
                end = min(size, start + 1048576)
                if res[b+start:b+end] != ref[a+start:a+end]:
                    raise ValueError('Content differs ' + item.filename)
            positions.append((b, a, size))
        previous = 0
        for target, origin, length in sorted(positions):
            if target < previous:
                raise ValueError('Overlapping sections')
            if previous < target:
                plan.append(['data', payload.tell(), target-previous])
                payload.write(res[previous:target])
            plan.append(['copy', origin, length])
            previous = target + length
        if previous < len(res):
            plan.append(['data', payload.tell(), len(res)-previous])
            payload.write(res[previous:])
    data = dict(format='pocket-apk-copy-v1', sourceCommit=source, tag='v' + VERSION,
                baseline=metadata(base), candidate=metadata(signed), literal=metadata(literal),
                operations=plan)
    manifest.write_text(json.dumps(data, indent=2) + '\n', encoding='utf8', newline='\n')
    with tempfile.TemporaryDirectory() as tmp:
        result = COPY['reconstruct'](manifest, base, Path(tmp)/APK)
    print('PASS exact reconstruction', result['sha256'], literal.stat().st_size, 'new bytes')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--tools', type=Path, required=True)
    cli.add_argument('--apk', type=Path, required=True)
    cli.add_argument('--base', type=Path)
    cli.add_argument('--source-commit')
    cli.add_argument('--out', type=Path, default=ROOT / 'distribution/release-candidates')
    args = cli.parse_args()
    if bool(args.base) != bool(args.source_commit):
        cli.error('--base and --source-commit are required together for freezing')
    check(args.tools, args.apk)
    if args.base:
        freeze(args.base, args.apk, args.source_commit, args.out)
