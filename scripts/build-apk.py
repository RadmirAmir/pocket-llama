#!/usr/bin/env python3
"""Build this Android-framework + ONNX Runtime app with official SDK tools, without Maven or Gradle.

Prerequisites: JDK 17, Android SDK platform 36 and build-tools 36.0.0;
build native servers first. GitHub releases require the pinned community certificate.
"""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]

def source_files(directory, pattern):
    return sorted(p for p in directory.rglob(pattern) if p.is_file() and not any(part.startswith(".") for part in p.relative_to(directory).parts))

def run(*args):
    subprocess.run([str(a) for a in args], check=True)

def package_classes(build):
    # Keep D8 below the CreateProcessW limit even on long Windows workspaces.
    # This JAR is temporary and contains only the fresh application classes.
    classes = build / 'classes'
    target = build / 'app-classes.jar'
    with zipfile.ZipFile(target, 'w', compression=zipfile.ZIP_STORED) as archive:
        for path in source_files(classes, '*.class'):
            archive.write(path, path.relative_to(classes).as_posix())
    return target


def package_assets(archive, assets):
    from app_assets import retired_speech
    # Check each actual ZIP input, including files that appear after staging.
    for asset in source_files(assets, '*'):
        relative = asset.relative_to(assets)
        if 'line-detector' in relative.name or relative.name.startswith('Surya-detector-'):
            raise SystemExit('Retired scanner asset in APK input: ' + str(relative))
        name = 'assets/' + relative.as_posix()
        if retired_speech(name):
            raise SystemExit('Retired speech asset in APK input: ' + str(relative))
        archive.write(asset, name, compress_type=(zipfile.ZIP_STORED if asset.suffix == '.gguf'
                                                 else zipfile.ZIP_DEFLATED))

def runtime_jars(root):
    speech = json.loads((root / 'speech-runtime.lock.json').read_bytes())
    files = list(speech['files'])
    for name in ('scanner', 'security'):
        lock = json.loads((root / f'{name}-runtime.lock.json').read_bytes())
        for artifact in lock['artifacts']:
            files.extend(artifact['files'])
    return [root / item['path'] for item in files if item['path'].endswith('.jar')]


def compile_app(build, package, info, jdk, tools, android, jars):
    """Compile the same resources, app sources and DEX for the SDK build and minSdk probe."""
    suffix = '.exe' if os.name == 'nt' else ''
    build.mkdir(parents=True, exist_ok=True)
    # Regenerate staging directories to avoid silently including stale classes or dex files.
    for subdir in ('generated', 'classes', 'dex'):
        target = build / subdir
        if target.exists(): shutil.rmtree(target)
        target.mkdir()
    manifest = build / 'AndroidManifest.xml'
    manifest_src = 'play' if info.get('play') else 'main'
    manifest_text = (ROOT / f'app/src/{manifest_src}/AndroidManifest.xml').read_text(encoding='utf-8')
    manifest_text = manifest_text.replace('<manifest ', '<manifest package="'+package+'" ', 1)
    if package.endswith('.preview.local'):
        manifest_text = manifest_text.replace('android:label="Pocket Llama 4.1"', 'android:label="Pocket Llama Local Preview"')
    manifest.write_text(manifest_text, encoding='utf-8')
    aapt = tools / ('aapt2'+suffix)
    run(aapt, 'compile', '--dir', ROOT / 'app/src/main/res', '-o', build / 'resources.zip')
    run(aapt, 'link', '-o', build / 'resources.ap_', '-I', android, '--manifest', manifest,
        '--java', build / 'generated', '--custom-package', 'dev.pocketllama', '--min-sdk-version', '29', '--target-sdk-version', '36',
        '--version-code', str(info['versionCode']), '--version-name', info['versionName'], build / 'resources.zip')
    classpath = os.pathsep.join([str(android), *map(str, jars)])
    java, javac = jdk / 'bin' / ('java'+suffix), jdk / 'bin' / ('javac'+suffix)
    sources = source_files(ROOT / 'app/src/main/java', '*.java') + source_files(build / 'generated', '*.java')
    run(javac, '--release', '11', '-encoding', 'UTF-8', '-cp', classpath, '-d', build / 'classes', *sources)
    classes = package_classes(build)
    run(java, '-cp', tools / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '29',
        '--lib', android, '--output', build / 'dex', classes, *jars)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sdk', default=os.environ.get('ANDROID_SDK_ROOT') or os.environ.get('ANDROID_HOME'))
    parser.add_argument('--jdk', default=os.environ.get('JAVA_HOME'))
    parser.add_argument('--output')
    parser.add_argument('--work-dir', type=Path, default=ROOT / 'build',
                        help='Parent of the SDK staging directory on the output volume')
    parser.add_argument('--channel',choices=['personal','community'],default='personal')
    parser.add_argument('--no-bundled-surya',action='store_true',help='Compact personal update: retain Surya support and existing weights, bundle GigaAM and PaddleOCR.')
    parser.add_argument('--github-release', action='store_true',
                        help='Sign the stable GitHub application ID with the pinned community key.')
    parser.add_argument('--keystore',default=os.environ.get('POCKET_KEYSTORE'))
    parser.add_argument('--key-alias',default=os.environ.get('POCKET_KEY_ALIAS','androiddebugkey'))
    parser.add_argument('--preview', action='store_true', help='Isolate a community test install from existing vaults.')
    parser.add_argument('--debug-key',action='store_true',help='Explicitly allow the legacy/test key. Not a production signature.')
    args = parser.parse_args()
    if not args.sdk or not args.jdk:
        parser.error('Set ANDROID_HOME and JAVA_HOME, or provide --sdk and --jdk')
    sdk, jdk = Path(args.sdk).resolve(), Path(args.jdk).resolve()
    info=json.loads((ROOT/'distribution/release.json').read_text())
    spec=importlib.util.spec_from_file_location('distribution_prepare',ROOT/'scripts/prepare-distribution.py')
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
    stage=module.prepare(args.channel,bundle_surya=False if args.no_bundled_surya else None)
    package=info['legacyApplicationId'] if args.channel=='personal' else info['applicationId']
    artifact_channel='personal-update' if args.channel=='personal' and args.no_bundled_surya else args.channel
    if args.github_release:
        if args.preview or args.debug_key or args.channel != 'community' or args.key_alias == 'androiddebugkey':
            parser.error('--github-release requires --channel community and the release signing alias')
        package = info['githubApplicationId']
        if package != 'dev.pocketllama.community':
            parser.error('Refusing to change the GitHub application ID')
        if not args.output:
            args.output = str(ROOT / 'artifacts' / ('PocketLlama-' + info['versionName'] + '-community-arm64.apk'))
        if Path(args.output).exists():
            parser.error('Choose a new path. Never overwrite a release artifact.')
    if args.preview:
        if args.channel != 'community' or not args.debug_key:
            parser.error('--preview requires --channel community and --debug-key')
        package += '.preview.local'
        artifact_channel = 'local-preview'
    if not args.output:args.output=str(ROOT/'artifacts'/('PocketLlama-'+info['versionName']+'-'+artifact_channel+'-arm64.apk'))
    if not args.keystore:parser.error('Provide --keystore; signing keys never belong in the source tree')
    if not args.debug_key and not (os.environ.get('POCKET_STORE_PASSWORD') and os.environ.get('POCKET_KEY_PASSWORD')):
        parser.error('Set POCKET_STORE_PASSWORD and POCKET_KEY_PASSWORD, or explicitly use --debug-key for a personal preview')
    suffix = '.exe' if os.name == 'nt' else ''
    tools = sdk / 'build-tools' / '36.0.0'
    android = sdk / 'platforms' / 'android-36' / 'android.jar'
    for path in [tools / ('aapt2'+suffix), tools / ('zipalign'+suffix), tools / 'lib/d8.jar', tools / 'lib/apksigner.jar', android, jdk / 'bin' / ('javac'+suffix)]:
        if not path.is_file(): parser.error('Missing SDK / JDK component: ' + str(path))
    libs = ROOT / 'app/src/main/jniLibs/arm64-v8a'
    if not (libs / 'libllama_cpu.so').is_file(): parser.error('Run scripts/build-native.sh cpu first')
    if not (libs / 'libpocket_nemotron.so').is_file(): parser.error('Run python3 scripts/build-diarization.py first')
    if not (libs / 'libpocket_pokka.so').is_file(): parser.error('Run bash scripts/build-pokka.sh aarch64-linux-android first')
    if not (libs / 'libpocket_zonos.so').is_file(): parser.error('Build ZONOS3-Mini with scripts/build-zonos.py first')
    speech = ROOT / 'app/src/main/assets/speech'
    manifest_path = speech / 'manifest.json'
    if not manifest_path.is_file(): parser.error('Missing speech manifest; restore sources')
    for item in json.loads(manifest_path.read_text())['files']:
        asset = speech / item['name']
        if not asset.is_file() or asset.stat().st_size != item['bytes']:
            parser.error('Run python3 scripts/prepare-speech.py first: missing ' + item['name'])
        with asset.open('rb') as f:
            if hashlib.file_digest(f, 'sha256').hexdigest() != item['sha256']:
                parser.error('Speech model checksum mismatch: ' + item['name'])
    ocr = ROOT / 'app/src/main/assets/ocr'
    for item in json.loads((ocr / 'manifest.json').read_text())['files']:
        asset = ocr / item['name']
        if not asset.is_file() or asset.stat().st_size != item['bytes'] or hashlib.sha256(asset.read_bytes()).hexdigest() != item['sha256']:
            parser.error('OCR model mismatch: run python3 scripts/prepare-ocr.py')
    for artifact in json.loads((ROOT / 'security-runtime.lock.json').read_text())['artifacts']:
        for item in artifact['files']:
            path = ROOT / item['path']
            if not path.is_file() or path.stat().st_size != item['bytes'] or hashlib.sha256(path.read_bytes()).hexdigest() != item['sha256']:
                parser.error('Security runtime mismatch: run python3 scripts/prepare-security.py: ' + item['path'])
    for item in json.loads((ROOT / 'speech-runtime.lock.json').read_text())['files']:
        path = ROOT / item['path']
        if not path.is_file() or path.stat().st_size != item['bytes'] or hashlib.sha256(path.read_bytes()).hexdigest() != item['sha256']:
            parser.error('Speech runtime checksum mismatch: run python3 scripts/prepare-runtime.py: ' + item['path'])
    video = module.video_bundle.inventory(ROOT)
    search = module.search_bundle.inventory(ROOT)
    scanner = json.loads((ROOT / 'scanner-runtime.lock.json').read_text())
    for item in scanner['files'] + [f for a in scanner['artifacts'] for f in a['files']]:
        if not json.loads((stage/'manifest.json').read_text())['surya'] and item['path'].startswith('app/src/main/assets/surya/'):continue
        path = ROOT / item['path']
        if not path.is_file() or path.stat().st_size != item['bytes'] or hashlib.sha256(path.read_bytes()).hexdigest() != item['sha256']:
            parser.error('Scanner runtime mismatch: run python3 scripts/prepare-scanner.py: ' + item['path'])
    build = args.work_dir.resolve() / ('sdk-apk-'+args.channel)
    compile_app(build, package, info, jdk, tools, android, runtime_jars(ROOT))
    aapt = tools / ('aapt2'+suffix)
    java = jdk / 'bin' / ('java'+suffix)
    unsigned = build / 'unsigned.apk'
    shutil.copyfile(build / 'resources.ap_', unsigned)
    with zipfile.ZipFile(unsigned, 'a', compression=zipfile.ZIP_DEFLATED) as z:
        for dex in sorted((build / 'dex').glob('*.dex')): z.write(dex, dex.name)
        libraries = [p for p in libs.glob('*.so') if p.name != module.tinyasr_assets.LIB]
        if args.channel == 'community':
            libraries.append(module.tinyasr_assets.native(ROOT))
        for library in sorted(libraries, key=lambda p: p.name):
            if library.name.startswith('libmoonshine'): continue
            entry = zipfile.ZipInfo('lib/arm64-v8a/' + library.name)
            entry.external_attr = 0o100755 << 16
            entry.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(entry, library.read_bytes())
        # The staged assets include notices and channel-specific model capabilities.
        assets = stage / 'assets'
        if assets.is_dir():
            module.video_bundle.validate_assets(assets, video)
            package_assets(z, assets)
    # Validate the completed central directory. On Windows the writer can
    # retain platform separators until a newly added file is read back.
    with zipfile.ZipFile(unsigned) as z:
        module.video_bundle.validate_archive(z, video)
        module.search_bundle.validate_archive(z, search)
    aligned = build / 'aligned.apk'
    run(tools / ('zipalign'+suffix), '-P', '16', '-f', '4', unsigned, aligned)
    keystore=Path(args.keystore).resolve()
    if not keystore.is_file():parser.error('Signing key not found')
    output = Path(args.output).resolve(); output.parent.mkdir(parents=True, exist_ok=True)
    staged_output = build / 'signed-final.part'
    run(java, '-jar', tools / 'lib/apksigner.jar', 'sign', '--ks', keystore, '--ks-key-alias', args.key_alias,
        '--ks-pass', 'pass:android' if args.debug_key else 'env:POCKET_STORE_PASSWORD', '--key-pass', 'pass:android' if args.debug_key else 'env:POCKET_KEY_PASSWORD', '--out', staged_output, aligned)
    result = subprocess.check_output([java, '-jar', tools / 'lib/apksigner.jar', 'verify',
                                      '--verbose', '--print-certs', staged_output], text=True)
    if args.github_release:
        if staged_output.stat().st_size >= 2**31:
            raise SystemExit('Signed community APK exceeds the GitHub asset limit')
        cert = 'Signer #1 certificate SHA-256 digest: ' + info['githubCertificateSha256']
        if (cert not in result.splitlines() or 'Number of signers: 1' not in result.splitlines()
                or 'Verified using v3 scheme (APK Signature Scheme v3): true' not in result):
            raise SystemExit('Release signing identity mismatch')
    print(result)
    from app_assets import verify
    with zipfile.ZipFile(staged_output) as archive:
        verify(ROOT, archive, args.channel)
    os.replace(staged_output, output)
    run(aapt, 'dump', 'badging', output)
    print('Built:', output)
    return 0

if __name__ == '__main__':
    sys.exit(main())
