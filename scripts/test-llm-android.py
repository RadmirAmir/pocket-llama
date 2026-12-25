#!/usr/bin/env python3
"""Run the production CPU worker in a separate x86_64 emulator test package.
Only the runner downloads the catalog model. No model is published or bundled.
"""
import argparse
import json
import os
import zipfile

from emulator_probe import ANDROID, ROOT, SRC, TOOLS, exercise, run, sign
from pinned_download import fetch, matches
from security_probe import storage_jars, emulator_sqlcipher

PACKAGE = 'dev.pocketllama.test.llm'
ACTIVITY = 'dev.pocketllama.AndroidLlmActivity'
CATALOG = json.loads((ROOT / 'distribution/model-catalog.json').read_text(encoding='utf-8'))
MODEL = next(m for m in CATALOG['models'] if m['id'] == 'qwen35-08b-q5_k_m')
WEIGHTS = ROOT / 'build/llm-fixture' / MODEL['filename']
SERVER = ROOT / 'build/llm-probe/bin/llama-server'


def sources(tmp):
    fixture = tmp / 'LlmFixture.java'
    fixture.write_text(
        'package dev.pocketllama; final class LlmFixture { static final String SHA256 = "'
        + MODEL['sha256'] + '"; }', encoding='utf-8')
    return [
        fixture, SRC / 'ModelImporter.java', ROOT / 'tests/AndroidModelProvider.java',
        ROOT / 'tests/AndroidLlmActivity.java', ROOT / 'tests/MeetingScenario.java', ROOT / 'tests/BilingualChatIntegration.java',
        *sorted((SRC / 'core').glob('*.java')),
        *(SRC / (name + '.java') for name in (
            'I18n', 'LlamaServer', 'ServerMonitor', 'MemorySnapshot', 'RuntimeState', 'ChatApi',
            'ConfigStore', 'DistributionConfig', 'models/ModelCatalog', 'inference/NativeProcess',
            'voice/LocalSummary', 'voice/SummarySource', 'voice/MeetingEvidence', 'voice/MeetingNotes',
            'voice/VideoSummaryEvidence', 'voice/ModelLease', 'photo/EncryptedFiles', 'security/Vault', 'security/EncryptedPreferences',
            'security/VaultMigration', 'security/LegacyWav', 'security/ChunkedFile'))
    ]


def build(tmp):
    manifest = tmp / 'AndroidManifest.xml'
    # Debuggable only to let adb run-as put the reviewed model into this disposable app.
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
    <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36"/>
    <uses-permission android:name="android.permission.INTERNET"/>
    <uses-permission android:name="android.permission.WAKE_LOCK"/>
    <application android:extractNativeLibs="true" android:debuggable="true"
        android:allowBackup="false" android:networkSecurityConfig="@xml/network_security_config">
        <provider android:name="dev.pocketllama.AndroidModelProvider"
            android:authorities="{PACKAGE}.files" android:exported="false" />
        <activity android:name="{ACTIVITY}" android:exported="true"/>
    </application>
    </manifest>''', encoding='utf-8')
    classes = tmp / 'classes'
    classes.mkdir()
    jars = storage_jars()
    run('javac', '--release', '11', '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, [ANDROID, *jars])),
        '-d', classes, *sources(tmp))
    run('java', '-cp', TOOLS / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '29',
        '--lib', ANDROID, '--output', tmp, *sorted(classes.rglob('*.class')), *jars)
    base = tmp / 'base.apk'
    resources = tmp / 'resources.zip'
    run(TOOLS / 'aapt2', 'compile', '--dir', ROOT / 'app/src/main/res', '-o', resources)
    run(TOOLS / 'aapt2', 'link', '--manifest', manifest, '-I', ANDROID, '-o', base, resources)
    with zipfile.ZipFile(base, 'a', compression=zipfile.ZIP_DEFLATED) as apk:
        for dex in sorted(tmp.glob('classes*.dex')):
            apk.write(dex, dex.name)
        apk.write(SERVER, 'lib/x86_64/libllama_cpu.so')
        apk.writestr('lib/x86_64/libsqlcipher.so', emulator_sqlcipher())
    return sign(tmp, base)


def provision(package):
    if package != PACKAGE or not matches(WEIGHTS, MODEL['sha256'], MODEL['bytes']):
        raise ValueError('Expected the verified fixture and a disposable package')
    run('adb', 'shell', 'run-as', PACKAGE, 'mkdir', '-p', 'files')
    with WEIGHTS.open('rb') as gguf:
        run('adb', 'shell', '-T', 'run-as', PACKAGE, 'dd', 'of=files/fixture.gguf', 'bs=65536', stdin=gguf)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--prepare', action='store_true')
    if parser.parse_args().prepare:
        fetch(MODEL['url'], WEIGHTS, MODEL['sha256'], MODEL['bytes'], timeout=300)
    else:
        exercise(PACKAGE, ACTIVITY, build, 'PocketLlmTest', 'PASS Android local inference',
                 timeout=950, provision=provision)
