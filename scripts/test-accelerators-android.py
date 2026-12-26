#!/usr/bin/env python3
"""Compare CPU and NNAPI using FASTDIAR Medium on a connected Android 10+ device.

Requires Python 3.11+, JDK 17, SDK 36, Build Tools 36.0.0 and staged speech
runtime + streaming assets. Only synthetic audio is used. app_process runs
without an installed app. Results go to build/accelerators-android/report.json.

Timing covers session.run after warm-up. A separate ORT trace must show NNAPI
kernel events to confirm delegation. The NNAPI reference CPU driver is disabled.
ORT cannot identify the physical NPU/GPU/DSP and CPU fallback is possible.
Unsupported devices are reported normally. A parity failure returns exit 1.
"""
import argparse
from collections import Counter
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import tempfile
import uuid
import zipfile

from pinned_download import matches, onnx_archive

ROOT = Path(__file__).resolve().parents[1]
WORK = ROOT / 'build/accelerators-android'
MODEL = ROOT / 'app/src/main/assets/streaming/encoder.onnx'
SHA256 = '838a81f6dc1f202bdf8609c2d527aa714e66e666b66f1c9e9726e6b8a1d30ce9'
JAR = WORK / 'probe.jar'


def run(*cmd, **kwargs):
    return subprocess.run(list(map(str, cmd)), check=True, **kwargs)


def compile_probe(sdk, jdk, lock, temp):
    android = sdk / 'platforms/android-36/android.jar'
    jar = next(f for f in lock['files'] if f['path'].endswith('.jar'))
    ort = ROOT / jar['path']
    if lock['version'] != '1.32.0' or not matches(ort, jar['sha256'], jar['bytes']):
        raise SystemExit('Stage the pinned ONNX Runtime 1.32.0 jar first.')
    classes, dex = temp / 'classes', temp / 'dex'
    classes.mkdir()
    dex.mkdir()
    run(jdk / 'bin/javac', '--release', '11', '-encoding', 'UTF-8', '-cp',
        os.pathsep.join(map(str, (android, ort))), '-d', classes,
        ROOT / 'tests/AndroidAcceleratorProbe.java')
    run(jdk / 'bin/java', '-cp', sdk / 'build-tools/36.0.0/lib/d8.jar',
        'com.android.tools.r8.D8', '--release', '--min-api', '29', '--lib', android,
        '--output', dex, *sorted(classes.rglob('*.class')), ort)
    with zipfile.ZipFile(JAR, 'w') as z:
        for path in dex.glob('*.dex'):
            z.write(path, path.name)


def libraries(abi, lock, temp):
    native = [f for f in lock['files'] if f['path'].endswith('.so')]
    if abi == 'arm64-v8a' and all(matches(ROOT / f['path'], f['sha256'], f['bytes'])
                                 for f in native):
        return [ROOT / f['path'] for f in native]
    paths = []
    with zipfile.ZipFile(onnx_archive(ROOT, lock)) as z:
        for f in native:
            path = temp / Path(f['path']).name
            path.write_bytes(z.read(f'jni/{abi}/{path.name}'))
            paths.append(path)
    return paths


def profile_counts(path):
    """Count completed kernel calls only. Placement metadata alone is insufficient."""
    events = json.loads(path.read_text(encoding='utf-8'))
    if not isinstance(events, list):
        raise ValueError('Missing ORT event array')
    return dict(Counter(e['args']['provider'] for e in events
                        if e.get('cat') == 'Node' and e.get('ph') == 'X'
                        and e.get('name', '').endswith('_kernel_time')
                        and e.get('args', {}).get('provider')))


def classify(report):
    nnapi = report['nnapi']
    counts = nnapi.get('kernel_calls', {})
    if not nnapi['available']:
        return 'unsupported'
    if 'error' in nnapi:
        return 'session_failed'
    if counts.get('NnapiExecutionProvider', 0):
        return 'nnapi_observed'
    if counts and set(counts) == {'CPUExecutionProvider'}:
        return 'cpu_only'
    return 'unproven'


def device_probe(adb, lock, temp):
    def shell(*args):
        return run(*adb, 'shell', *args, capture_output=True, text=True,
                   encoding='utf-8', errors='replace', timeout=600).stdout.strip()

    abi = shell('getprop', 'ro.product.cpu.abi')
    api = int(shell('getprop', 'ro.build.version.sdk'))
    if api < 29 or abi not in ('arm64-v8a', 'x86_64'):
        raise SystemExit(f'Android API 29+ arm64-v8a or x86_64 required, got API {api} {abi}')
    libs = libraries(abi, lock, temp)
    remote = '/data/local/tmp/pocket-accelerator-' + uuid.uuid4().hex
    shell('mkdir', '-m', '700', remote)
    try:
        shell('mkdir', remote + '/native')
        for path in (JAR, MODEL):
            run(*adb, 'push', path, remote + '/' + path.name)
        for path in libs:
            run(*adb, 'push', path, remote + '/native/' + path.name)
        shell('chmod', '444', remote + '/probe.jar')
        output = shell('env', 'LD_LIBRARY_PATH=' + remote + '/native',
                       'CLASSPATH=' + remote + '/probe.jar', 'app_process',
                       '-Djava.library.path=' + remote + '/native',
                       '/system/bin', 'AndroidAcceleratorProbe', remote)
        line = next((s for s in output.splitlines() if s.startswith('FASTDIAR ')), None)
        if not line:
            raise RuntimeError('Missing probe output: ' + output[-1000:])
        report = json.loads(line.removeprefix('FASTDIAR '))
        report.update(abi=abi, android_api=api, ort_version=lock['version'],
                      model_sha256=SHA256, timestamp=datetime.now(timezone.utc).isoformat(),
                      physical_accelerator='unverified')
        for provider in ('cpu', 'nnapi'):
            info = report[provider]
            if info.get('profile'):
                name = provider + '-profile.json'
                try:
                    run(*adb, 'pull', remote + '/' + name, temp / name, timeout=120)
                    info['kernel_calls'] = profile_counts(temp / name)
                    (temp / name).replace(WORK / name)
                except (OSError, ValueError, TypeError, KeyError, AttributeError,
                        subprocess.SubprocessError) as exc:
                    info['profile_error'] = str(exc)
        report['delegation'] = classify(report)
        return report
    finally:
        run(*adb, 'shell', 'rm', '-rf', remote, timeout=30)


def main():
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--sdk', required=True, type=Path, help='Android SDK root')
    parser.add_argument('--jdk', required=True, type=Path, help='JDK 17 root')
    parser.add_argument('--serial', help='adb device serial, required with multiple devices')
    parser.add_argument('--compile-only', action='store_true',
                        help='build the DEX jar offline without contacting adb')
    args = parser.parse_args()
    sdk = args.sdk.resolve()
    lock = json.loads((ROOT / 'speech-runtime.lock.json').read_text(encoding='utf-8'))
    WORK.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=WORK) as tmp:
        temp = Path(tmp)
        compile_probe(sdk, args.jdk.resolve(), lock, temp)
        if args.compile_only:
            print('Compiled', JAR)
            return 0
        if not matches(MODEL, SHA256, 19634003):
            raise SystemExit('Stage the pinned FASTDIAR Medium encoder.onnx first.')
        adb = [sdk / 'platform-tools/adb']
        if args.serial:
            adb.extend(['-s', args.serial])
        try:
            report = device_probe(adb, lock, temp)
        except subprocess.CalledProcessError as exc:
            raise SystemExit(exc.stderr or str(exc)) from exc
        text = json.dumps(report, indent=2, sort_keys=True)
        (WORK / 'report.json').write_text(text + '\n', encoding='utf-8')
        print(text)
        return int('error' in report['nnapi'] or not report.get('parity', {}).get('passed', True))


if __name__ == '__main__':
    raise SystemExit(main())
