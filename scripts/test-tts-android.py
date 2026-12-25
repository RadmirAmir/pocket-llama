#!/usr/bin/env python3
"""Exercise the production player and packaged assets inside the Android app sandbox."""
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile
import time
import zipfile
from pokka_assets import packaged_name

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/dev/pocketllama'
SDK = Path(os.environ['ANDROID_HOME'])
TOOLS = SDK / 'build-tools/36.0.0'
ANDROID = SDK / 'platforms/android-36/android.jar'
PACKAGE = 'dev.pocketllama.test.pokka'


def run(*args, **kwargs):
    subprocess.run([str(a) for a in args], timeout=180, check=True, **kwargs)


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True, timeout=30).strip()


def build(tmp):
    manifest = tmp / 'AndroidManifest.xml'
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
    <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36"/>
    <application android:extractNativeLibs="true" android:allowBackup="false">
        <activity android:name="dev.pocketllama.tts.PokkaPlaybackActivity" android:exported="true"/>
    </application>
    </manifest>''')
    spec = json.loads((ROOT / 'pokka.lock.json').read_text())
    assets = tmp / 'assets/pokka'
    assets.mkdir(parents=True)
    shutil.copyfile(ROOT / 'pokka.lock.json', assets / 'manifest.json')
    for item in spec['files']:
        name = item['name']
        out = assets / packaged_name(name)
        out.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / '.cache/pokka' / spec['revision'] / name, out)
    # The real session implementation is used without instantiating any vault or PIN screens.
    types = tmp / 'ScreenTypes.java'
    types.write_text('''package dev.pocketllama.security;
    abstract class SecureActivity extends android.app.Activity { abstract void hideForLock(); }
    class LockActivity extends android.app.Activity {}''')
    classes = tmp / 'classes'
    classes.mkdir()
    run('javac', '--release', '11', '-encoding', 'UTF-8', '-cp', ANDROID, '-d', classes, types,
        SRC / 'I18n.java', SRC / 'security/GateSession.java', SRC / 'security/AccessSession.java',
        SRC / 'security/AudioSource.java', SRC / 'security/ChunkedFile.java',
        SRC / 'voice/PcmFile.java', SRC / 'voice/VoiceState.java', SRC / 'voice/RecordingPlayer.java',
        SRC / 'audio/SpeechFocus.java', ROOT / 'tests/RecordingPlaybackTest.java',
        SRC / 'photo/EncryptedFiles.java', SRC / 'models/BundledAssets.java', *sorted((SRC / 'tts').glob('*.java')), ROOT / 'tests/PokkaPlaybackActivity.java')
    run('java', '-cp', TOOLS / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '29',
        '--lib', ANDROID, '--output', tmp, *sorted(classes.rglob('*.class')))
    base = tmp / 'base.apk'
    run(TOOLS / 'aapt2', 'link', '--manifest', manifest, '-I', ANDROID, '-A', tmp / 'assets', '-o', base)
    with zipfile.ZipFile(base, 'a', compression=zipfile.ZIP_DEFLATED) as apk:
        apk.write(tmp / 'classes.dex', 'classes.dex')
        apk.write(ROOT / 'build/pokka-test/pocket-tts', 'lib/x86_64/libpocket_pokka.so')
    apk = tmp / 'test.apk'
    run(TOOLS / 'zipalign', '-f', '4', base, apk)
    env = dict(os.environ, PROBE_KEY_PASS=secrets.token_hex(16))
    keystore = tmp / 'probe.p12'
    run('keytool', '-genkeypair', '-alias', 'probe', '-keyalg', 'RSA', '-keystore', keystore,
        '-storepass:env', 'PROBE_KEY_PASS', '-dname', 'CN=Emulator Probe', '-validity', '2', env=env)
    run(TOOLS / 'apksigner', 'sign', '--ks', keystore, '--ks-pass', 'env:PROBE_KEY_PASS', apk, env=env)
    return apk


def test(tmp):
    if (adb('shell', 'getprop', 'ro.product.cpu.abi') != 'x86_64' or
            not any(adb('shell', 'getprop', key) == '1' for key in ('ro.kernel.qemu', 'ro.boot.qemu'))):
        raise SystemExit('Only a disposable x86_64 emulator is supported')
    if adb('shell', 'pm', 'list', 'packages', PACKAGE):
        raise SystemExit('The test package already exists')
    apk = build(tmp)
    run('adb', 'install', '--no-streaming', '--no-incremental', apk)
    try:
        run('adb', 'shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
        run('adb', 'shell', 'wm', 'dismiss-keyguard')
        run('adb', 'shell', 'am', 'start', '-W', '-n', PACKAGE + '/dev.pocketllama.tts.PokkaPlaybackActivity')
        pid = adb('shell', 'pidof', PACKAGE)
        if not pid.isnumeric():
            raise RuntimeError('No Android playback process')
        end = time.monotonic() + 200
        lines = 0
        while time.monotonic() < end:
            log = adb('logcat', '-d', '--pid=' + pid, '-v', 'brief', 'PocketAudioTest:I', 'AndroidRuntime:E', '*:S')
            new = log.splitlines()[lines:]
            if new:
                print(*new, sep='\n', flush=True)
                lines += len(new)
            if 'FAIL' in log or 'FATAL EXCEPTION' in log:
                raise AssertionError('Playback failed')
            if 'PASS offline Android AudioTrack' in log:
                return
            time.sleep(1)
        raise AssertionError('Playback did not finish')
    finally:
        run('adb', 'uninstall', PACKAGE)


if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as folder:
        test(Path(folder))
