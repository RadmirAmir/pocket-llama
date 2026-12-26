#!/usr/bin/env python3
"""Build and check a Play AAB from Gradle module ZIPs or the Android SDK and bundletool."""
import argparse
import json
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import zipfile

import search_bundle
import video_bundle
from app_assets import verify
from pokka_assets import packaged_name

ROOT = Path(__file__).resolve().parents[1]


def java_command(name):
    home = os.environ.get('JAVA_HOME')
    return str(Path(home) / 'bin' / name) if home else name


def pack_names(surya):
    packs = ['speech_pack', 'ocr_pack', 'zonos_pack']
    if surya:
        packs.extend(['surya_pack', 'surya_vision_pack'])
    return packs


def modules_for(surya):
    intermediate = ROOT / 'app/build/intermediates'
    directory = intermediate / 'asset_pack_bundle/release/assetPackReleasePreBundleTask'
    return [intermediate / 'module_bundle/release/buildReleasePreBundle/base.zip',
            *(directory / name / (name + '.zip') for name in pack_names(surya))]


def sdk_modules(sdk, work, config, stage):
    """Use the SDK APK compiler and adapt its outputs to bundletool's module layout."""
    apk = runpy.run_path(str(ROOT / 'scripts/build-apk.py'))
    tools = sdk / 'build-tools/36.0.0'
    android = sdk / 'platforms/android-36/android.jar'
    aapt = tools / ('aapt2.exe' if os.name == 'nt' else 'aapt2')
    package = config['applicationId']
    for group in ('speech', 'scanner', 'security'):
        lock = json.loads((ROOT / f'{group}-runtime.lock.json').read_bytes())
        for artifact in [lock, *lock.get('artifacts', [])]:
            for item in artifact.get('files', []):
                video_bundle.check_file(ROOT / item['path'], item)
    apk['compile_app'](work, package, config, Path(os.environ['JAVA_HOME']),
                       tools, android, apk['runtime_jars'](ROOT))
    resources = work / 'proto.ap_'
    apk['run'](aapt, 'convert', '--output-format', 'proto', '-o', resources, work / 'resources.ap_')
    modules = [work / 'base.zip']
    with zipfile.ZipFile(resources) as compiled, zipfile.ZipFile(modules[0], 'w') as base:
        for name in compiled.namelist():
            target = 'manifest/' + name if name == 'AndroidManifest.xml' else name
            base.writestr(target, compiled.read(name))
        for dex in sorted((work / 'dex').glob('*.dex')):
            base.write(dex, 'dex/' + dex.name)
        for lib in sorted((ROOT / 'app/src/main/jniLibs/arm64-v8a').glob('*.so')):
            if not lib.name.startswith('libmoonshine'):
                base.write(lib, 'lib/arm64-v8a/' + lib.name)
        apk['package_assets'](base, ROOT / 'build/distribution/play/assets')
    with zipfile.ZipFile(modules[0]) as base:
        video_bundle.validate_archive(base, video_bundle.inventory(ROOT))

    # AI packs have no version code, DEX or resources table. Play installs them with the base.
    for name in pack_names(stage['surya']):
        assets = ROOT / name / 'src/main/assets'
        files = apk['source_files'](assets, '*')
        if sum(p.stat().st_size for p in files) != stage['packs'][name]:
            raise SystemExit('Stale or incomplete Play pack: ' + name)
        manifest = work / (name + '.xml')
        manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:dist="http://schemas.android.com/apk/distribution" package="{package}" split="{name}">
    <dist:module dist:type="ai-pack">
        <dist:delivery><dist:install-time/></dist:delivery>
        <dist:fusing dist:include="true"/>
    </dist:module>
</manifest>''', encoding='utf8')
        linked = work / (name + '.ap_')
        apk['run'](aapt, 'link', '--proto-format', '-I', android, '--manifest', manifest, '-o', linked)
        modules.append(work / (name + '.zip'))
        with zipfile.ZipFile(linked) as compiled, zipfile.ZipFile(modules[-1], 'w') as pack:
            pack.writestr('manifest/AndroidManifest.xml', compiled.read('AndroidManifest.xml'))
            for path in files:
                pack.write(path, 'assets/' + path.relative_to(assets).as_posix())
    return modules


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
    for group, manifest in [('streaming', 'app/src/main/assets/streaming/manifest.json'),
                            ('zonos', 'zonos.lock.json')]:
        required.append('assets/' + group + '/manifest.json')
        required.extend(f"assets/{group}/{item['name']}" for item in json.loads((ROOT / manifest).read_bytes())['files'])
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
    parser.add_argument('--sdk', type=Path, help='Build modules without Gradle. Set JAVA_HOME and run '
                        'scripts/prepare-distribution.py --channel play --without-surya first.')
    parser.add_argument('--output', type=Path)
    parser.add_argument('--sign', action='store_true')
    args = parser.parse_args()
    config = json.loads((ROOT / 'distribution/release.json').read_text(encoding='utf8'))
    stage = json.loads((ROOT / 'build/distribution/play/manifest.json').read_text(encoding='utf8'))
    if stage['channel'] != 'play':
        raise SystemExit('Prepare the play distribution first')
    if args.sdk and not os.environ.get('JAVA_HOME'):
        parser.error('Set JAVA_HOME to a JDK 17 installation for the SDK build')
    suffix = '-play.aab' if args.sign else '-play-unsigned.aab'
    name = 'PocketLlama-' + config['versionName'] + suffix
    output = (args.output or ROOT / 'artifacts' / name).resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent, prefix='play-') as tmp:
        work = Path(tmp)
        modules = (sdk_modules(args.sdk.resolve(), work, config, stage)
                   if args.sdk else modules_for(stage['surya']))
        check_modules(modules, stage['surya'])
        bundle = build(args.bundletool.resolve(), modules, work)
        if args.sign:
            bundle = sign(bundle, work)
        bundle.replace(output)
    print('Built:', output, output.stat().st_size)


if __name__ == '__main__':
    main()
