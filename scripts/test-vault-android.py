#!/usr/bin/env python3
"""Fresh Android sandbox, actual AndroidKeystore, legacy SQLite and pinned SQLCipher."""
import hashlib
import os
from pathlib import Path
import zipfile
from emulator_probe import ANDROID, ROOT, SRC, TOOLS, exercise, run, sign
from security_probe import storage_jars, emulator_sqlcipher

PACKAGE = 'dev.pocketllama.test.vault'
ACTIVITY = 'dev.pocketllama.security.VaultProbeActivity'


def sources():
    return [ROOT / 'tests/AndroidGgufProbe.java', ROOT / 'tests/bench/GgufRead.java',
            SRC / 'core/GgufMetadata.java', SRC / 'core/GgufReader.java', SRC / 'I18n.java', SRC / 'core/Digests.java', SRC / 'photo/EncryptedFiles.java',
            ROOT / 'tests/VaultProbeActivity.java', ROOT / 'tests/ChatProbe.java',
            *(SRC / (cls + '.java') for cls in ('HistoryQueue', 'UiMessage', 'ChatStore',
                                                 'ChatAttachment', 'core/TextAttachment')),
            *(SRC / 'security' / (cls + '.java') for cls in (
                'PocketApp', 'PinCrypto', 'PinStore', 'GateSession', 'AccessSession', 'Vault', 'VaultMigration',
                'LegacyWav', 'ChunkedFile'))]


def reference(tmp):
    """Compile the hash-checked previous reader under a test-only class name."""
    baseline = os.environ.get('POCKET_BENCH_REFERENCE')
    options = tmp / 'GgufTestOptions.java'
    enabled = 'true' if baseline else 'false'
    options.write_text('package dev.pocketllama; public final class GgufTestOptions {'
                       'public static final boolean COMPARE = ' + enabled + ';}', encoding='utf-8')
    if not baseline:
        return [options]
    origin = Path(baseline) / 'app/src/main/java/dev/pocketllama/core/GgufReader.java'
    source = origin.read_bytes().replace(b'\r\n', b'\n')
    if hashlib.sha256(source).hexdigest() != 'db8dcd129bcc0f4b416395191569945b99e4e98a8b85696594c8ca2458bde1ee':
        raise ValueError('Unexpected GGUF reference')
    prior = tmp / 'LegacyGgufReader.java'
    prior.write_bytes(source.replace(b'class GgufReader ', b'class LegacyGgufReader ', 1))
    return [options, prior]


def build(tmp):
    manifest = tmp / 'AndroidManifest.xml'
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
    <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36"/>
    <application android:name="dev.pocketllama.security.PocketApp" android:extractNativeLibs="true" android:allowBackup="false">
        <provider android:name="dev.pocketllama.ChatProbe" android:authorities="{PACKAGE}.fixture" android:exported="false"/>
        <activity android:name="{ACTIVITY}" android:exported="true"/>
    </application>
    </manifest>''')
    classes = tmp / 'classes'
    classes.mkdir()
    jars = storage_jars()
    run('javac', '--release', '11', '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, [ANDROID, *jars])),
        '-d', classes, *sources(), *reference(tmp))
    run('java', '-cp', TOOLS / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '29',
        '--lib', ANDROID, '--output', tmp, *sorted(classes.rglob('*.class')), *jars)
    base = tmp / 'base.apk'
    run(TOOLS / 'aapt2', 'link', '--manifest', manifest, '-I', ANDROID, '-o', base)
    with zipfile.ZipFile(base, 'a', compression=zipfile.ZIP_DEFLATED) as apk:
        apk.write(ROOT / 'app/src/main/assets/i18n-en.json', 'assets/i18n-en.json')
        for dex in sorted(tmp.glob('classes*.dex')):
            apk.write(dex, dex.name)
        apk.writestr('lib/x86_64/libsqlcipher.so', emulator_sqlcipher())
    return sign(tmp, base)


if __name__ == '__main__':
    exercise(PACKAGE, ACTIVITY, build, 'PocketVaultTest', 'PASS interrupted vault migration',
             restart='PASS cold vault reopen')
