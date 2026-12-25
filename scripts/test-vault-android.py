#!/usr/bin/env python3
"""Fresh Android sandbox, actual AndroidKeystore, legacy SQLite and pinned SQLCipher."""
import os
import zipfile
from emulator_probe import ANDROID, ROOT, SRC, TOOLS, exercise, run, sign
from security_probe import storage_jars, emulator_sqlcipher

PACKAGE = 'dev.pocketllama.test.vault'
ACTIVITY = 'dev.pocketllama.security.VaultProbeActivity'


def sources():
    return [SRC / 'I18n.java', SRC / 'core/Digests.java', SRC / 'photo/EncryptedFiles.java',
            ROOT / 'tests/VaultProbeActivity.java', ROOT / 'tests/ChatProbe.java',
            *(SRC / (cls + '.java') for cls in ('HistoryQueue', 'UiMessage', 'ChatStore',
                                                 'ChatAttachment', 'core/TextAttachment')),
            *(SRC / 'security' / (cls + '.java') for cls in (
                'PinCrypto', 'PinStore', 'GateSession', 'AccessSession', 'Vault', 'VaultMigration',
                'LegacyWav', 'ChunkedFile'))]


def build(tmp):
    manifest = tmp / 'AndroidManifest.xml'
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{PACKAGE}">
    <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36"/>
    <application android:extractNativeLibs="true" android:allowBackup="false">
        <provider android:name="dev.pocketllama.ChatProbe" android:authorities="{PACKAGE}.fixture" android:exported="false"/>
        <activity android:name="{ACTIVITY}" android:exported="true"/>
    </application>
    </manifest>''')
    classes = tmp / 'classes'
    classes.mkdir()
    jars = storage_jars()
    run('javac', '--release', '11', '-encoding', 'UTF-8', '-cp', os.pathsep.join(map(str, [ANDROID, *jars])),
        '-d', classes, *sources())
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
