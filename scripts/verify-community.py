#!/usr/bin/env python3
"""Verify the GitHub edition or reproduce it from the compiled APK and public signature."""
import argparse
import json
import base64
import os
from pathlib import Path
import re
import runpy
import struct
import subprocess
import sys
import tempfile
from zipfile import ZipFile

from app_assets import verify

ROOT = Path(__file__).resolve().parents[1]
CONFIG = json.loads((ROOT / 'distribution/release.json').read_bytes())
EDITION = CONFIG['githubApplicationId']
VERSION = CONFIG['versionName']
CODE = CONFIG['versionCode']
digest = runpy.run_path(str(ROOT / 'scripts/build-community.py'))['digest']
WHEEL_SHA = '0834bb7d6f3607bb0994cf8cd2e26b8f0c9d481e13b75872e0fa9cec052e519b'
RELEASE_SHA = 'da3f573bf911b4a38cb9e756cbbc38511775b05428c714e98f84f0cfce9a00f2'
APK = f'PocketLlama-{VERSION}-community-arm64.apk'


def check(tool_dir, apk):
    if apk.stat().st_size >= 2**31:
        raise ValueError('APK exceeds the GitHub asset limit')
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
                     "application-label:'Pocket Llama 4.1'", "native-code: 'arm64-v8a'",
                     "targetSdkVersion:'36'", "minSdkVersion:'29'",
                     "launchable-activity: name='dev.pocketllama.MainActivity'"]:
        if required not in meta:
            raise ValueError('Missing ' + required)
    if ('application-debuggable' in meta or 'networkSecurityConfig(' not in xml or
            not re.search(r'extractNativeLibs\([^)]+\)=true', xml) or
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
                         b'security/PocketApp;', b'security/Vault;', b'voice/WordSpeakers;',
                         b'voice/LiveSpeechService;', b'voice/FastDiarStream;', b'voice/GigaAmStream;',
                         b'voice/TinyAsrRecognizer;', b'models/TinyAsrModels;',
                         b'photo/OvisPage;', b'photo/OpenOcrEngine;', b'tts/ZonosAssets;'):
            if b'Ldev/pocketllama/' + required not in dex:
                raise ValueError('Missing app class')
        if b'dev.pocketllama.preview.' in dex:
            raise ValueError('Embedded preview ID')
    if digest(apk) != RELEASE_SHA:
        raise ValueError('APK differs from the approved release')
    print('Community APK signed, aligned and verified', APK, RELEASE_SHA)


def align_resources(src, dst):
    """Match build-tools 36 apksigner's padding of the one uncompressed resource.

    Only accept the pinned, already compiled unsigned ZIP. Replace the three
    zipalign padding bytes in its local header with the equivalent Android
    alignment field, then account for the four added bytes in the directory.
    """
    with ZipFile(src) as z, src.open('rb') as old, dst.open('xb') as new:
        off = z.getinfo('resources.arsc').header_offset
        header = old.read(off + 30)
        n, m = struct.unpack_from('<HH', header, off + 26)
        name = old.read(n)
        if name != b'resources.arsc' or m != 3 or old.read(m) != bytes(m):
            raise ValueError('Unexpected zipalign layout')
        extra = struct.pack('<HHH', 0xd935, 3, 4) + bytes(1)
        new.write(header[:-2] + struct.pack('<H', len(extra)) + name + extra)
        if new.tell() % 4:
            raise ValueError('Unaligned resources')
        while old.tell() < z.start_dir:
            data = old.read(min(z.start_dir - old.tell(), 1024 * 1024))
            if not data:
                raise ValueError('Short archive')
            new.write(data)
        delta = new.tell() - z.start_dir
        for item in z.infolist():
            hdr = bytearray(old.read(46))
            if hdr[:4] != b'PK\x01\x02':
                raise ValueError('Unexpected central directory')
            if item.header_offset > off:
                struct.pack_into('<I', hdr, 42, item.header_offset + delta)
            new.write(hdr)
            new.write(old.read(sum(struct.unpack_from('<HHH', hdr, 28))))
        end = bytearray(old.read())
        if len(end) != 22 or end[:4] != b'PK\x05\x06':
            raise ValueError('Unexpected end of directory')
        struct.pack_into('<I', end, 16, z.start_dir + delta)
        new.write(end)


def reproduce(tool_dir, unsigned, wheel, apk):
    """Apply the public signature offline. No signing credentials on the runner."""
    if apk.exists() or digest(wheel) != WHEEL_SHA:
        raise ValueError('Expected a new destination and the pinned apksigcopier 1.1.1 wheel')
    record = ROOT / f'distribution/signatures/{VERSION}.json'
    sig = json.loads(record.read_bytes())
    if (sig['version'] != VERSION or sig['certificateSha256'] != CONFIG['githubCertificateSha256']
            or sig['signedSha256'] != RELEASE_SHA or digest(unsigned) != sig['unsignedSha256']):
        raise ValueError('Compiled output or signature metadata differs from the signed build')
    sys.path.insert(0, str(wheel.resolve()))
    import apksigcopier
    apk.parent.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=apk.parent) as tmp:
        folder = Path(tmp)
        public = folder / 'public'
        public.mkdir()
        for name in ('APKSigningBlockOffset', 'MANIFEST.MF', 'POCKET-C.SF'):
            (public / name).write_bytes(sig['text'][name].encode('ascii'))
        for name in ('APKSigningBlock', 'POCKET-C.RSA'):
            (public / name).write_bytes(base64.b64decode(sig['base64'][name], validate=True))
        aligned, output = folder / 'aligned.apk', folder / APK
        align_resources(unsigned, aligned)
        apksigcopier.do_patch(str(public), str(aligned), str(output))
        check(tool_dir, output)
        output.rename(apk)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--tools', type=Path, required=True)
    cli.add_argument('--apk', type=Path, required=True)
    cli.add_argument('--unsigned', type=Path)
    cli.add_argument('--wheel', type=Path)
    args = cli.parse_args()
    if bool(args.unsigned) != bool(args.wheel):
        cli.error('--unsigned and --wheel are required together for reproduction')
    if args.unsigned:
        reproduce(args.tools, args.unsigned, args.wheel, args.apk)
    else:
        check(args.tools, args.apk)
