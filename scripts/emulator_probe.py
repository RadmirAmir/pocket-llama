"""Run only disposable test packages on a clean x86_64 emulator."""
import os
import re
import xml.etree.ElementTree as ET
from pathlib import Path
import secrets
import subprocess
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/dev/pocketllama'
SDK = Path(os.environ['ANDROID_HOME'])
TOOLS = SDK / 'build-tools/36.0.0'
ANDROID = SDK / 'platforms/android-36/android.jar'


def run(*args, **kwargs):
    subprocess.run([str(a) for a in args], timeout=180, check=True, **kwargs)


def adb(*args):
    return subprocess.check_output(['adb', *args], text=True, timeout=45).strip()


def sign(tmp, base):
    apk = tmp / 'test.apk'
    run(TOOLS / 'zipalign', '-f', '4', base, apk)
    env = dict(os.environ, PROBE_KEY_PASS=secrets.token_hex(16))
    keystore = tmp / 'probe.p12'
    run('keytool', '-genkeypair', '-alias', 'probe', '-keyalg', 'RSA', '-keystore', keystore,
        '-storepass:env', 'PROBE_KEY_PASS', '-dname', 'CN=Emulator Probe', '-validity', '2', env=env)
    run(TOOLS / 'apksigner', 'sign', '--ks', keystore, '--ks-pass', 'env:PROBE_KEY_PASS', apk, env=env)
    return apk


def foreground(package, activity):
    run('adb', 'shell', 'input', 'keyevent', 'KEYCODE_WAKEUP')
    run('adb', 'shell', 'wm', 'dismiss-keyguard')
    run('adb', 'shell', 'am', 'start', '-W', '--activity-single-top', '-n', package + '/' + activity)


def focus():
    lines = [line.strip()[:150] for line in adb('shell', 'dumpsys', 'window').splitlines()
             if 'mCurrentFocus=' in line or 'mFocusedApp=' in line]
    print('Emulator window state', lines, flush=True)
    return lines


def wait_for_launcher():
    """Allow an emulator launcher to finish booting. Never handle a Pocket ANR or crash."""
    def launcher():
        return next((line.strip() for line in adb('shell', 'dumpsys', 'window').splitlines()
                     if 'mCurrentFocus=Window{' in line
                     and line.strip().endswith(' Application Not Responding: com.google.android.apps.nexuslauncher}')), None)

    dialog = launcher()
    if not dialog or not any(adb('shell', 'getprop', key) == '1'
                             for key in ('ro.kernel.qemu', 'ro.boot.qemu')):
        return False
    xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
    if '<hierarchy' not in xml or '</hierarchy>' not in xml:
        return False
    root = ET.fromstring(xml[xml.index('<hierarchy'):xml.index('</hierarchy>') + 12])
    for node in root.iter('node'):
        if (node.get('package') == 'android' and node.get('resource-id') == 'android:id/aerr_wait'
                and node.get('enabled') == 'true'):
            bounds = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds', ''))
            if not bounds:
                return False
            left, top, right, bottom = map(int, bounds.groups())
            if right <= left or bottom <= top or launcher() != dialog:
                return False
            print('Waiting for the Pixel emulator launcher during boot', flush=True)
            run('adb', 'shell', 'input', 'tap', (left + right) // 2, (top + bottom) // 2)
            return True
    return False


def observe(package, activity, tag, success, timeout, requires_focus):
    pid = adb('shell', 'pidof', package)
    if not pid.isnumeric():
        raise RuntimeError('No Android probe process')
    start = time.monotonic()
    lines = 0
    report = 15
    waited = False
    while time.monotonic() - start < timeout:
        log = adb('logcat', '-d', '--pid=' + pid, '-v', 'brief', tag + ':I', 'AndroidRuntime:E', '*:S')
        new = log.splitlines()[lines:]
        if new:
            print(*new, sep='\n', flush=True)
            lines += len(new)
        if 'FAIL' in log or 'FATAL EXCEPTION' in log:
            if requires_focus and tag == 'PocketAudioTest':
                focus()
                # Only report the disposable package's own focus decisions, not system audio logs.
                events = adb('shell', 'dumpsys', 'audio')
                for entry in events.splitlines():
                    if package in entry and 'focus' in entry.lower():
                        print(entry.strip()[:220], flush=True)
            raise AssertionError(package + ' failed')
        if success in log:
            return
        if time.monotonic() - start >= report:
            if adb('shell', 'pidof', package) != pid:
                raise AssertionError('Test process stopped or restarted')
            window = focus()
            # Only restore focus before the first action. Never restart
            # an in-progress scenario or retry a failed test.
            if (requires_focus and 'Foreground probe started' not in log
                    and not any('mCurrentFocus=' in line and package in line for line in window)):
                if not waited and wait_for_launcher():
                    waited = True
                else:
                    foreground(package, activity)
            report += 30
        time.sleep(1)
    focus()
    raise AssertionError(package + ' did not finish')


def exercise(package, activity, build, tag, success, *, timeout=200, requires_focus=False, restart=None, provision=None):
    if (not package.startswith('dev.pocketllama.test.')
            or adb('shell', 'getprop', 'ro.product.cpu.abi') != 'x86_64'
            or not any(adb('shell', 'getprop', key) == '1' for key in ('ro.kernel.qemu', 'ro.boot.qemu'))):
        raise SystemExit('Only a disposable test package on an x86_64 emulator is supported')
    if adb('shell', 'pm', 'list', 'packages', package):
        raise SystemExit('The test package already exists')
    with tempfile.TemporaryDirectory() as folder:
        apk = build(Path(folder))
        run('adb', 'install', '--no-streaming', '--no-incremental', apk)
        try:
            if provision is not None:
                provision(package)
            foreground(package, activity)
            observe(package, activity, tag, success, timeout, requires_focus)
            if restart:
                run('adb', 'shell', 'am', 'force-stop', package)
                foreground(package, activity)
                observe(package, activity, tag, restart, timeout, requires_focus)
        finally:
            run('adb', 'uninstall', package)
