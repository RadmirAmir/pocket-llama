#!/usr/bin/env python3
"""Verify mobile CPU variants and model delivery in a community preview APK."""
import hashlib
import json
from pathlib import Path
import sys
import zipfile
from pokka_assets import packaged_name

ROOT = Path(__file__).resolve().parents[1]


def digest(stream):
    return hashlib.file_digest(stream, 'sha256').hexdigest()


def check(apk):
    with apk.open('rb') as source:
        checksum = digest(source)
    print('Preview APK bytes', apk.stat().st_size, 'SHA-256', checksum)
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        assert not any('assets/moonshine/' in name or '/libmoonshine' in name or
                       name.endswith(('/tokens.tsv', '/gigaam.int8.onnx')) for name in names)
        variants = set()
        for flavor in ('cpu', 'cpu_generic', 'cpu_fast'):
            name = 'lib/arm64-v8a/libllama_' + flavor + '.so'
            assert names.count(name) == 1, name
            with archive.open(name) as binary:
                variants.add(digest(binary))
                print('Packaged', name, archive.getinfo(name).file_size)
        assert len(variants) == 3, 'CPU binaries must be distinct'
        worker = 'lib/arm64-v8a/libpocket_pokka.so'
        assert names.count(worker) == 1 and archive.getinfo(worker).file_size > 100000
        with archive.open(worker) as binary:
            header = binary.read(20)
            assert header[:6] == b'\x7fELF\x02\x01' and header[16:20] == b'\x03\x00\xb7\x00', 'Android ARM64 PIE required'
        for asset in ('studio.html', 'studio.js', 'studio-settings.js', 'refresh.js', 'photos.js', 'speech.js', 'voice-profile.js', 'speech.css', 'i18n-en.json'):
            assert archive.read('assets/' + asset) == (ROOT / 'app/src/main/assets' / asset).read_bytes(), asset
        for group in ('speech', 'ocr', 'diarization', 'pokka'):
            folder = 'assets/' + group + '/'
            manifest = (ROOT / 'pokka.lock.json' if group == 'pokka' else ROOT / 'app/src/main' / folder / 'manifest.json').read_bytes()
            assert archive.read(folder + 'manifest.json') == manifest
            for item in json.loads(manifest)['files']:
                name = folder + (packaged_name(item['name']) if group == 'pokka' else item['name'])
                assert names.count(name) == 1 and archive.getinfo(name).file_size == item['bytes'], name
                with archive.open(name) as stream:
                    assert digest(stream) == item['sha256'], name
    apk.with_suffix('.apk.sha256').write_text(checksum + '  ' + apk.name + '\n')
    print('PASS: both CPU profiles, dispatcher, ARM64 Pokka, reader UI and offline model digests')


if __name__ == '__main__':
    check(Path(sys.argv[1]))
