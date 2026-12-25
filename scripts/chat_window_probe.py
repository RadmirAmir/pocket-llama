"""A separate, self-instrumented Android 14+ observer for the disposable preview test."""
import re
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED

PACKAGE = 'dev.pocketllama.test.window'
COMPONENT = PACKAGE + '/.ChatWindowProbe'


def build(tmp, tools, android):
    from emulator_probe import ROOT, run
    manifest = tmp / 'AndroidManifest.xml'
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        package="{PACKAGE}">
        <uses-sdk android:minSdkVersion="34" android:targetSdkVersion="36" />
        <application android:allowBackup="false" />
        <instrumentation android:name="{PACKAGE}.ChatWindowProbe" android:targetPackage="{PACKAGE}" />
    </manifest>''', encoding='utf-8')
    run('javac', '--release', '11', '-encoding', 'UTF-8', '-cp', android,
        '-d', tmp, ROOT / 'tests/ChatWindowProbe.java')
    run('java', '-cp', tools / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release',
        '--min-api', '34', '--lib', android, '--output', tmp, *sorted(tmp.rglob('*.class')))
    base = tmp / 'window.apk'
    run(tools / 'aapt2', 'link', '--manifest', manifest, '-I', android, '-o', base)
    with ZipFile(base, 'a', compression=ZIP_DEFLATED) as apk:
        apk.write(tmp / 'classes.dex', 'classes.dex')
    return base


def install():
    from emulator_probe import ANDROID, TOOLS, adb, run, sign
    if not any(adb('shell', 'getprop', key) == '1' for key in ('ro.kernel.qemu', 'ro.boot.qemu')):
        raise RuntimeError('Only for a fresh preview on an emulator')
    if adb('shell', 'pm', 'list', 'packages', PACKAGE):
        raise RuntimeError('The observer is already installed')
    with TemporaryDirectory() as tmp:
        folder = Path(tmp)
        apk = sign(folder, build(folder, TOOLS, ANDROID))
        run('adb', 'install', '--no-streaming', '--no-incremental', apk)


def locate(shell, state):
    if state not in ('new', 'saved', 'edited', 'back'):
        raise ValueError('Unknown chat step')
    # A newly attached WebView can expose its parent or just the landmarks.
    # Reconnect once only if the target control never appeared. A hidden,
    # disabled or wrong-value editor is a hard failure. Do not replay actions.
    for mode in ('full', 'compact'):
        report = shell('am', 'instrument', '-w', '-r', '-e', 'tree', mode, '-e', 'state', state, COMPONENT)
        trace = re.search(r'^INSTRUMENTATION_RESULT: pocketTrace=([a-z0-9= ]+)$', report, re.M)
        if trace:
            print('Chat window', state, mode, trace[1], flush=True)
        absent = 'toolbar=false' if state == 'back' else 'editor=false enabled=false input=false'
        if (not trace or 'probeError=' in report
                or not re.search(r'^INSTRUMENTATION_CODE: 0$', report, re.M)
                or 'web=true' not in trace[1] or absent not in trace[1]):
            break
    bounds = re.search(r'^INSTRUMENTATION_RESULT: pocketBounds=(\[-?\d+,-?\d+\]\[-?\d+,-?\d+\])$',
                       report, re.M)
    if not bounds or not re.search(r'^INSTRUMENTATION_CODE: -1$', report, re.M):
        raise AssertionError('Accessible chat control or exact draft unavailable at step ' + state)
    return {'bounds': bounds[1], 'enabled': 'true'}
