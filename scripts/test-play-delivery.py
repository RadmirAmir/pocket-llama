#!/usr/bin/env python3
"""Check the ARM64 install-time APKs selected by bundletool. No device, upload or publisher key."""
import argparse
from contextlib import ExitStack
import json
import os
import re
from pathlib import Path
import secrets
import subprocess
import tempfile
from zipfile import ZipFile

from app_assets import verify

ROOT = Path(__file__).resolve().parents[1]


class InstalledFiles:
    """View the APKs as one inventory, ignoring per-split manifests and signatures."""

    def __init__(self, stack, paths):
        self.files = {}
        for path in paths:
            archive = stack.enter_context(ZipFile(path))
            for entry in archive.infolist():
                name = entry.filename
                if not entry.is_dir() and name.startswith(('assets/', 'lib/')):
                    if name in self.files:
                        raise ValueError('Multiple installed copies of ' + name)
                    self.files[name] = archive

    def namelist(self):
        return self.files.keys()

    def getinfo(self, name):
        return self.files[name].getinfo(name)

    def open(self, name):
        return self.files[name].open(name)

    def read(self, name):
        return self.files[name].read(name)


def generate(tool, aapt, bundle, work):
    keystore = work / 'test.p12'
    password = work / 'test.txt'
    secret = secrets.token_hex(16)
    password.write_text(secret, encoding='ascii')
    subprocess.run(['keytool', '-genkeypair', '-alias', 'delivery', '-keyalg', 'RSA',
                    '-keystore', str(keystore), '-storetype', 'PKCS12', '-validity', '2',
                    '-dname', 'CN=Disposable delivery test', '-storepass:env', 'TEST_STORE_PASSWORD'],
                   env={**os.environ, 'TEST_STORE_PASSWORD': secret}, check=True)
    apks = work / 'test.apks'
    subprocess.run([*tool, 'build-apks', '--max-threads=2', '--bundle=' + str(bundle),
                    '--output=' + str(apks), '--aapt2=' + str(aapt), '--ks=' + str(keystore),
                    '--ks-key-alias=delivery', '--ks-pass=file:' + str(password),
                    '--key-pass=file:' + str(password)], check=True)
    return apks


def select(tool, apks, work, sdk, locale, density):
    spec = work / f'device-{sdk}.json'
    out = work / f'installed-{sdk}'
    spec.write_text(json.dumps({'supportedAbis': ['arm64-v8a'], 'sdkVersion': sdk,
                               'supportedLocales': [locale], 'screenDensity': density}), encoding='utf8')
    args = ['--apks=' + str(apks), '--device-spec=' + str(spec)]
    # No --modules override. Missing install-time packs must actually fail the check.
    subprocess.run([*tool, 'extract-apks', *args, '--output-dir=' + str(out)], check=True)
    paths = sorted(out.rglob('*.apk'))
    print('ARM64 selection', sdk, locale, {p.name: p.stat().st_size for p in paths}, flush=True)
    subprocess.run([*tool, 'get-size', 'total', *args], check=True)
    return paths


def verify_base(aapt, paths, config, sdk):
    master, = (p for p in paths if p.name.startswith('base-master'))
    report = subprocess.check_output([str(aapt), 'dump', 'badging', str(master)]).decode('utf8')
    identity = (f"package: name='{config['applicationId']}' versionCode='{config['versionCode']}' "
                f"versionName='{config['versionName']}'")
    # Newer Android versions can get a separate sparse-resource variant
    # whose generated minSdk is higher than the app's minSdk.
    minimum, = (int(row.split("'")[1]) for row in report.splitlines()
                if row.startswith(("minSdkVersion:'", "sdkVersion:'")))
    if (identity not in report or 'application-debuggable' in report or
            not 29 <= minimum <= sdk or
            "targetSdkVersion:'36'" not in report.splitlines()):
        raise ValueError('Unexpected Play identity, SDK or debuggable base APK')
    manifest = subprocess.check_output([str(aapt), 'dump', 'xmltree', str(master),
                                        '--file', 'AndroidManifest.xml']).decode('utf8')
    components = re.split(r'(?m)^\s*E: (?:activity|service|receiver|provider)\s', manifest)
    def component(name, exported):
        entry, = (s for s in components if '.' + name + '"' in s)
        if not re.search(r'android:exported\([^)]*\)=' + ('true' if exported else 'false'), entry):
            raise ValueError('Unexpected export policy for ' + name)
        return entry
    component('VoiceActivity', False)
    shared = component('ShareVideoActivity', True)
    service = component('VideoImportService', False)
    if ('android.intent.action.SEND' not in shared or 'text/plain' not in shared or
            not re.search(r'android:foregroundServiceType\([^)]*\)=0x0*1\b', service) or
            'android.permission.MANAGE_EXTERNAL_STORAGE' in manifest):
        raise ValueError('Unexpected components or external access')
    print('Verified release package, targetSdk 36, selected base minSdk', minimum)
    align = aapt.with_name('zipalign.exe' if os.name == 'nt' else 'zipalign')
    for apk in paths:
        subprocess.run([str(align), '-c', '-P', '16', '4', str(apk)], check=True)
    sizes = {p.name: p.stat().st_size for p in paths}
    if (sum(sizes.values()) > 4_000_000_000 or
            sum(size for name, size in sizes.items() if name.startswith('base-')) > 500_000_000 or
            any(sum(size for name, size in sizes.items() if name.startswith(pack + '-')) > 1_500_000_000
                for pack in ('speech_pack', 'zonos_pack', 'ocr_pack'))):
        raise ValueError('Conservative Play size budget exceeded')
    print('Verified zipalign -P 16, installed split size budgets:', len(paths), 'APKs', flush=True)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--bundletool', type=Path, required=True)
    cli.add_argument('--aapt2', type=Path, required=True)
    cli.add_argument('--work-dir', type=Path, default=ROOT / 'build',
                     help='Scratch directory with room for the APK set and extracted splits')
    cli.add_argument('bundle', type=Path)
    args = cli.parse_args()
    import play_profile
    config = play_profile.config(ROOT)
    args.work_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.work_dir.resolve(), prefix='split-test-') as tmp:
        work = Path(tmp)
        tool = ['java', '-Xmx2g', '-Djava.io.tmpdir=' + str(work), '-jar', str(args.bundletool.resolve())]
        apks = generate(tool, args.aapt2.resolve(), args.bundle.resolve(), work)
        for sdk, locale, density in ((29, 'ru-RU', 320), (36, 'en-US', 420)):
            with tempfile.TemporaryDirectory(dir=work, prefix='device-') as selection:
                paths = select(tool, apks, Path(selection), sdk, locale, density)
                verify_base(args.aapt2, paths, config, sdk)
                with ExitStack() as stack:
                    verify(ROOT, InstalledFiles(stack, paths), 'play')


if __name__ == '__main__':
    main()
