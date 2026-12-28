#!/usr/bin/env python3
"""Exercise the production player and packaged assets inside the Android app sandbox."""
import json
import shutil
import zipfile
from pokka_assets import packaged_name
from emulator_probe import ANDROID, ROOT, SRC, TOOLS, exercise, run, sign

PACKAGE = 'dev.pocketllama.test.pokka'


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
        SRC / 'AiContentPolicy.java', SRC / 'DistributionConfig.java', SRC / 'models/ModelCatalog.java',
        SRC / 'I18n.java', SRC / 'security/GateSession.java', SRC / 'security/AccessSession.java',
        SRC / 'security/AudioSource.java', SRC / 'security/ChunkedFile.java',
        SRC / 'voice/PcmFile.java', SRC / 'voice/VoiceState.java', SRC / 'voice/RecordingPlayer.java',
        SRC / 'audio/SpeechFocus.java', SRC / 'audio/Microphone.java', ROOT / 'tests/RecordingPlaybackTest.java',
        SRC / 'photo/EncryptedFiles.java', SRC / 'models/BundledAssets.java', *sorted((SRC / 'tts').glob('*.java')), ROOT / 'tests/ForegroundProbe.java', ROOT / 'tests/PokkaPlaybackActivity.java')
    run('java', '-cp', TOOLS / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '29',
        '--lib', ANDROID, '--output', tmp, *sorted(classes.rglob('*.class')))
    base = tmp / 'base.apk'
    run(TOOLS / 'aapt2', 'link', '--manifest', manifest, '-I', ANDROID, '-A', tmp / 'assets', '-o', base)
    with zipfile.ZipFile(base, 'a', compression=zipfile.ZIP_DEFLATED) as apk:
        apk.write(tmp / 'classes.dex', 'classes.dex')
        apk.write(ROOT / 'build/pokka-test/pocket-tts', 'lib/x86_64/libpocket_pokka.so')
    return sign(tmp, base)


if __name__ == '__main__':
    exercise(PACKAGE, 'dev.pocketllama.tts.PokkaPlaybackActivity', build, 'PocketAudioTest',
             'PASS offline Android AudioTrack', requires_focus=True)
