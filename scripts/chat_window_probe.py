"""A separate, self-instrumented observer for disposable API 29 and API 36 tests."""
from contextlib import contextmanager
import re
import subprocess
import time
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
        <uses-sdk android:minSdkVersion="29" android:targetSdkVersion="36" />
        <application android:allowBackup="false" android:debuggable="true" />
        <instrumentation android:name="{PACKAGE}.ChatWindowProbe" android:targetPackage="{PACKAGE}" />
    </manifest>''', encoding='utf-8')
    run('javac', '--release', '11', '-encoding', 'UTF-8', '-cp', android,
        '-d', tmp, ROOT / 'tests/ChatWindowProbe.java')
    run('java', '-cp', tools / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release',
        '--min-api', '29', '--lib', android, '--output', tmp, *sorted(tmp.rglob('*.class')))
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


class Observer:
    """One automation connection from the first Chat tab through every reopen."""

    def __init__(self, shell, process):
        self.shell = shell
        self.process = process
        self.serial = 0

    def signal(self, command):
        self.shell('run-as', PACKAGE, 'mkdir', f'files/request-{self.serial}-{command}')
        self.serial += 1

    def request(self, mode, state):
        path = f'files/answer-{self.serial}'
        self.signal(mode + '-' + state)
        deadline = time.monotonic() + 45
        while time.monotonic() < deadline and self.process.poll() is None:
            try:
                return self.shell('run-as', PACKAGE, 'cat', path)
            except subprocess.CalledProcessError:
                # The observer atomically publishes one answer per explicit request.
                time.sleep(.2)
        raise AssertionError('Observer stopped or stalled during ' + state)

    def locate(self, state, focus_next=None):
        if state not in ('nav', 'new', 'saved', 'edited', 'back', 'typing', 'append', 'end'):
            raise ValueError('Unknown chat step')
        # An Android WebView can expose its landmarks before individual fields.
        # For a missing editor only, also exercise the real hardware keyboard
        # path. Never navigate past a disabled, hidden or incorrect draft.
        tabs = 12 if focus_next and state in ('new', 'saved', 'edited') else 0
        for mode in ('full', 'compact') + ('tab',) * tabs:
            if mode == 'tab':
                focus_next()
            report = self.request(mode, state)
            trace, _, bounds = report.partition('\n')
            if not re.fullmatch(r'[a-z0-9= ]+', trace):
                break
            print('Chat window', state, mode, trace, flush=True)
            if re.fullmatch(r'\[-?\d+,-?\d+\]\[-?\d+,-?\d+\]', bounds):
                node = {'bounds': bounds, 'enabled': 'true'}
                if 'focused=true' in trace.split():
                    node['focused'] = 'true'
                if 'caret=true' in trace.split():
                    node['caret'] = 'true'
                return node
            absent = {'back': 'toolbar=false', 'nav': 'nav=false'}.get(
                state, 'editor=false enabled=false input=false')
            if bounds != 'absent' or 'web=true' not in trace or absent not in trace:
                break
        raise AssertionError('Accessible chat control or exact draft unavailable at step ' + state)


@contextmanager
def session(shell, *, community=False):
    # Only the test UID is debuggable. The signed Pocket APK is unchanged.
    install()
    try:
        shell('run-as', PACKAGE, 'mkdir', '-p', 'files')
        edition = ['-e', 'edition', 'community'] if community else []
        with subprocess.Popen(['adb', 'shell', 'am', 'instrument', '-w', '-r', *edition, COMPONENT],
                              stdout=subprocess.PIPE, text=True) as worker:
            try:
                observer = Observer(shell, worker)
                yield observer
                observer.signal('stop')
                report, _ = worker.communicate(timeout=30)
                if worker.returncode or not re.search(r'^INSTRUMENTATION_CODE: -1\s*$', report, re.M):
                    raise AssertionError('Window observer did not finish cleanly')
            finally:
                if worker.poll() is None:
                    worker.kill()
    finally:
        # install() refuses existing packages and non-emulators.
        shell('am', 'force-stop', PACKAGE)
        subprocess.run(['adb', 'uninstall', PACKAGE], check=True, timeout=30)
