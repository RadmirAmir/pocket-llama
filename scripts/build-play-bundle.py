#!/usr/bin/env python3
"""Build and check an AAB from Gradle's exact module ZIPs and the pinned bundletool."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

import search_bundle
from app_assets import verify
from pokka_assets import packaged_name

ROOT = Path(__file__).resolve().parents[1]


def java_command(name):
    home = os.environ.get('JAVA_HOME')
    return str(Path(home) / 'bin' / name) if home else name


def modules_for(surya):
    intermediate = ROOT / 'app/build/intermediates'
    packs = ['speech_pack', 'ocr_pack']
    if surya:
        packs.extend(['surya_pack', 'surya_vision_pack'])
    directory = intermediate / 'asset_pack_bundle/release/assetPackReleasePreBundleTask'
    return [intermediate / 'module_bundle/release/buildReleasePreBundle/base.zip',
            *(directory / name / (name + '.zip') for name in packs)]


def check_modules(modules, surya):
    seen = set()
    for index, module in enumerate(modules):
        if not module.is_file():
            raise SystemExit('Build the Gradle pre-bundle tasks first: ' + str(module))
        with zipfile.ZipFile(module) as z:
            if not index:
                search_bundle.validate_archive(z, search_bundle.inventory(ROOT))
            for info in z.infolist():
                if info.is_dir():
                    continue
                name = info.filename
                if name.startswith('assets/'):
                    if name in seen:
                        raise SystemExit('Asset appears in multiple modules: ' + name)
                    seen.add(name)
                if index and (name.startswith('lib/') or name.endswith(('.dex', '.so', '.jar'))):
                    raise SystemExit('Executable code is not permitted in AI packs')
    required = ['assets/speech/gigaam-v4.int8.onnx', 'assets/speech/tokens.txt',
                'assets/pokka/manifest.json']
    ocr = json.loads((ROOT / 'app/src/main/assets/ocr/manifest.json').read_text(encoding='utf8'))
    required.extend('assets/ocr/' + item['name'] for item in ocr['files'])
    files = json.loads((ROOT / 'pokka.lock.json').read_text(encoding='utf8'))['files']
    required.extend('assets/pokka/' + packaged_name(f['name']) for f in files)
    if any(name.startswith('assets/moonshine/') for name in seen):
        raise SystemExit('Obsolete speech assets in bundle')
    if any(name not in seen for name in required):
        raise SystemExit('Required RU / EN speech or OCR install-time models missing')
    if not surya and any(n.startswith('assets/surya/') for n in seen):
        raise SystemExit('Restricted OCR weights in public profile')


def build(tool, modules, work):
    # Direct build-bundle does not inherit android.bundle.language from the Gradle DSL.
    config = work / 'BundleConfig.json'
    config.write_text(json.dumps({'optimizations': {'splitsConfig': {
        'splitDimension': [{'value': 'LANGUAGE', 'negate': True}]
    }}}), encoding='utf8')
    bundle = work / 'unsigned.aab'
    command = [java_command('java'), '-jar', str(tool)]
    subprocess.run([*command, 'build-bundle', '--modules=' + ','.join(map(str, modules)),
                    '--config=' + str(config), '--output=' + str(bundle)], check=True)
    subprocess.run([*command, 'validate', '--bundle=' + str(bundle)], check=True)
    final = json.loads(subprocess.check_output(
        [*command, 'dump', 'config', '--bundle=' + str(bundle)]))
    dimensions = final['optimizations']['splitsConfig']['splitDimension']
    if [d.get('negate') for d in dimensions if d.get('value') == 'LANGUAGE'] != [True]:
        raise SystemExit('The in-app language picker requires both locales to be installed')
    print('Verified offline language selection in the final bundle configuration')
    with zipfile.ZipFile(bundle) as archive:
        verify(ROOT, archive, 'play', bundle=True)
    return bundle


def sign(bundle, work):
    required = ['POCKET_KEYSTORE', 'POCKET_KEY_ALIAS', 'POCKET_STORE_PASSWORD', 'POCKET_KEY_PASSWORD']
    if not all(os.environ.get(x) for x in required):
        raise SystemExit('Provide production signing variables; see docs/RELEASE.md')
    signer = java_command('jarsigner')
    signed = work / 'signed.aab'
    subprocess.run([signer, '-keystore', os.environ['POCKET_KEYSTORE'],
                    '-storepass:env', 'POCKET_STORE_PASSWORD', '-keypass:env', 'POCKET_KEY_PASSWORD',
                    '-signedjar', str(signed), str(bundle), os.environ['POCKET_KEY_ALIAS']], check=True)
    subprocess.run([signer, '-verify', str(signed)], check=True)
    return signed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--bundletool', type=Path, required=True)
    parser.add_argument('--output', type=Path)
    parser.add_argument('--sign', action='store_true')
    args = parser.parse_args()
    config = json.loads((ROOT / 'distribution/release.json').read_text(encoding='utf8'))
    stage = json.loads((ROOT / 'build/distribution/play/manifest.json').read_text(encoding='utf8'))
    if stage['channel'] != 'play':
        raise SystemExit('Prepare the play distribution first')
    modules = modules_for(stage['surya'])
    check_modules(modules, stage['surya'])
    suffix = '-play.aab' if args.sign else '-play-unsigned.aab'
    name = 'PocketLlama-' + config['versionName'] + suffix
    output = (args.output or ROOT / 'artifacts' / name).resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent, prefix='play-') as tmp:
        work = Path(tmp)
        bundle = build(args.bundletool.resolve(), modules, work)
        if args.sign:
            bundle = sign(bundle, work)
        bundle.replace(output)
    print('Built:', output, output.stat().st_size)


if __name__ == '__main__':
    main()
