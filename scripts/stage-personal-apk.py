"""Build an unsigned private APK from a verified unsigned bundletool universal APK.

This is separate from the Play and community build jobs. Never submit this APK
to a store. Only the private video adapter is added, before alignment/signing.
"""
import argparse
from pathlib import Path
import shutil
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

import app_assets

ROOT = Path(__file__).resolve().parents[1]
ADAPTER = 'assets/video/personal.py'


def stage(source, target):
    data = (ROOT / 'distribution/personal/video/personal.py').read_bytes()
    if not 0 < len(data) < 128 * 1024:
        raise ValueError('Unexpected adapter size')
    compile(data, ADAPTER, 'exec')
    with ZipFile(source) as original:
        # Accept only unsigned universal APKs, never patch an installed release.
        if any(n.upper().startswith('META-INF/') for n in original.namelist()):
            raise ValueError('Expected unsigned bundletool output')
        with source.open('rb') as stream:
            stream.seek(original.start_dir - 16)
            if stream.read(16) == b'APK Sig Block 42':
                raise ValueError('Already signed')
        app_assets.verify(ROOT, original, 'play')
        entries = {i.filename: (i.file_size, i.CRC, i.header_offset) for i in original.infolist()}
    with source.open('rb') as src, target.open('xb') as dst:
        shutil.copyfileobj(src, dst, length=1024 * 1024)
    with ZipFile(target, 'a') as output:
        info = ZipInfo(ADAPTER)
        info.compress_type = ZIP_DEFLATED
        info.create_system = 3
        info.external_attr = 0o100644 << 16
        output.writestr(info, data)
    with ZipFile(target) as apk:
        if len(apk.infolist()) != len(entries) + 1 or apk.read(ADAPTER) != data:
            raise ValueError('Unexpected personal adapter')
        for name, spec in entries.items():
            item = apk.getinfo(name)
            if spec != (item.file_size, item.CRC, item.header_offset):
                raise ValueError('Changed original entry: ' + name)
    print('Personal APK ready for zipalign and signing:', target)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    stage(args.source, args.output)
