#!/usr/bin/env python3
"""Rebuild frozen signed APKs in private scratch space. Never installs, signs, or publishes."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PLANS = ROOT / 'distribution/release-candidates'
CERT = 'ef3cea40110c13d179cc7e1f1e570aeb2f870cb7d46f16273eb5d733cf9b2ed0'
STABLE = '06a5b7af6b851b4dc68dd788af4ca47ae85374ac1f53ab856d92074ec3664374'
MODEL = 'assets/diarization/Nemotron-3-Diarization.q8_0.gguf'
SERIES = {
    'community': ['0.13.2', '0.13.3', '0.13.4'],
    'nemotron': ['0.14.0-nemotron.1', '0.14.1-nemotron.1'],
}


def digest(file):
    with file.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def check_file(file, expected):
    if file.stat().st_size != expected['bytes'] or digest(file) != expected['sha256']:
        raise ValueError('File does not match the frozen version: ' + file.name)


def stage(plan_file, temp):
    plan = json.loads(plan_file.read_bytes())
    literal = plan['literal']
    expected = plan_file.with_suffix('.literal.bin').name
    if literal['name'] != expected or not 0 < literal['bytes'] <= 32 * 1024**2:
        raise ValueError('Unexpected recovery payload')
    base = plan_file.parent
    # Some earlier releases listed the fragments explicitly, others used
    # a zero-padded numeric suffix. Prefer committed fragments to local joins.
    parts = sorted(base.glob(plan_file.stem + '.literal.part*'))
    if 'literalParts' in plan and [p.name for p in parts] != plan['literalParts']:
        raise ValueError('Missing or reordered release fragments')
    parts = parts or [base / expected]
    if (any(p.resolve().parent != base.resolve() for p in parts)
            or sum(p.stat().st_size for p in parts) != literal['bytes']):
        raise ValueError('Invalid recovery fragments')
    payload = temp / expected
    with payload.open('xb') as target:
        for fragment in parts:
            with fragment.open('rb') as source:
                shutil.copyfileobj(source, target, length=1024 * 1024)
    check_file(payload, literal)
    return plan, shutil.copyfile(plan_file, temp / plan_file.name)


def speaker_model(source, expected, temp):
    if source is None:
        raise ValueError('The Nemotron series needs --model with the pinned GGUF or an APK containing it')
    if zipfile.is_zipfile(source):
        target = temp / 'nemotron.gguf'
        with zipfile.ZipFile(source) as bundle:
            if bundle.namelist().count(MODEL) != 1 or bundle.getinfo(MODEL).file_size != expected['bytes']:
                raise ValueError('Missing or unexpected speaker model')
            with bundle.open(MODEL) as src, target.open('xb') as out:
                shutil.copyfileobj(src, out, length=1024 * 1024)
        source = target
    check_file(source, expected)
    return source


def inspect_apk(apk, version, tools):
    def read(*args):
        return subprocess.check_output(args, encoding='utf-8', errors='replace', stderr=subprocess.STDOUT)
    report = read('java', '-jar', tools / 'lib/apksigner.jar', 'verify', '--print-certs', apk)
    signers = re.findall(r'^Signer #\d+ certificate SHA-256 digest:\s*([0-9a-fA-F]{64})', report, re.M)
    if [digest.lower() for digest in signers] != [CERT]:
        raise ValueError('Unexpected signing certificate: ' + version)
    suffix = '.exe' if os.name == 'nt' else ''
    package = read(tools / ('aapt2' + suffix), 'dump', 'badging', apk).splitlines()[0]
    if not package.startswith("package: name='dev.pocketllama' ") or f"versionName='{version}'" not in package:
        raise ValueError('Unexpected package identity: ' + package)
    with zipfile.ZipFile(apk) as bundle:
        if len(set(bundle.namelist())) != len(bundle.infolist()) or bundle.testzip() is not None:
            raise ValueError('Invalid APK inventory')
    return package


def recover(baseline, tools, model=None):
    """Start with any recognized predecessor. The refactor and stable 0.13.4 APKs differ."""
    original = digest(baseline)
    chain = []
    for versions in SERIES.values():
        for i, version in enumerate(versions):
            metadata = json.loads((PLANS / (version + '.json')).read_bytes())
            if metadata['baseline']['sha256'] == original:
                chain = versions[i:]
    if not chain:
        raise ValueError('No checked-in copy plan starts at this APK digest')
    with tempfile.TemporaryDirectory() as scratch:
        temp = Path(scratch)
        previous = baseline
        for version in chain:
            plan, manifest = stage(PLANS / (version + '.json'), temp)
            candidate = plan['candidate']
            if version == '0.13.4' and candidate['sha256'] != STABLE:
                raise ValueError('The protected rollback point changed')
            output = temp / (version + '.apk')
            args = dict(manifest=manifest, baseline=previous, output=output)
            script = 'reconstruct-release-apk.py'
            if plan['format'] == 'pocket-diar-apk-copy-v1':
                args['model'] = speaker_model(model, plan['model'], temp)
                script = 'reconstruct-diarization-apk.py'
            runpy.run_path(str(ROOT / 'scripts' / script))['reconstruct'](**args)
            check_file(output, candidate)
            identity = inspect_apk(output, version, tools)
            print(json.dumps(dict(version=version, identity=identity, signer=CERT,
                                  bytes=candidate['bytes'], sha256=candidate['sha256'])), flush=True)
            if previous != baseline:
                previous.unlink()
            previous = output


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', type=Path, required=True)
    parser.add_argument('--build-tools', type=Path, required=True)
    parser.add_argument('--model', type=Path)
    cli = parser.parse_args()
    recover(cli.baseline, cli.build_tools, cli.model)
