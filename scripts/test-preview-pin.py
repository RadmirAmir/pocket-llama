#!/usr/bin/env python3
"""Exercise the real launcher and native PIN UI on a disposable empty emulator."""
from pathlib import Path
import re
import secrets
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = 'dev.pocketllama.preview.voices2'
APK = Path('app/build/outputs/apk/preview/app-preview.apk')


def adb(*args):
    return subprocess.check_output(['adb', *map(str, args)], text=True, timeout=150).strip()


def shell(*args):
    return adb('shell', *args)


def launch(expect):
    shell('am', 'start', '-W', '-a', 'android.intent.action.MAIN', '-c',
          'android.intent.category.LAUNCHER', '-n', PACKAGE + '/dev.pocketllama.MainActivity')
    await_activity(expect)


def elapsed():
    return float(shell('cat', '/proc/uptime').split()[0])


def background(seconds):
    # A Home input can precede the actual stop callback by several seconds on
    # a heavily loaded emulator. Measure the grace period on Android's clock.
    shell('input', 'keyevent', 'KEYCODE_HOME')
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        events = adb('logcat', '-d', '-b', 'events', '-v', 'brief', 'wm_on_stop_called:I',
                     'wm_on_resume_called:I', 'wm_on_pause_called:I', '*:S')
        session = [line for line in events.splitlines() if 'dev.pocketllama.voice.VoiceActivity' in line]
        if session and 'wm_on_stop_called' in session[-1]:
            break
        time.sleep(0.25)
    else:
        raise AssertionError('VoiceActivity did not receive onStop after Home')
    start = elapsed()
    while True:
        delta = elapsed() - start
        if delta >= seconds:
            break
        time.sleep(min(seconds - delta, 5))
    print(f'Android background interval {delta:.2f}s after onStop', flush=True)


def diagnostics():
    # Report lifecycle and process status only, never input events, PIN or text.
    events = adb('logcat', '-d', '-b', 'events', '-v', 'brief', 'wm_on_stop_called:I',
                 'wm_on_resume_called:I', 'wm_on_pause_called:I', 'wm_on_create_called:I', '*:S')
    for line in events.splitlines():
        if 'dev.pocketllama.' in line:
            print(line[:200], flush=True)
    for line in shell('dumpsys', 'activity', 'activities').splitlines():
        if 'resumedactivity' in line.lower():
            print(line.strip()[:190], flush=True)
    for line in shell('dumpsys', 'power').splitlines():
        if 'mWakefulness=' in line:
            print(line.strip(),flush=True)
    for line in shell('dumpsys','window').splitlines():
        if 'mCurrentFocus=' in line or 'mFocusedApp=' in line:
            print(line.strip()[:170],flush=True)
    for line in adb('logcat', '-d', '-b', 'crash', '-v', 'brief', 'AndroidRuntime:E','*:S').splitlines():
        if 'dev.pocketllama' in line or 'Exception:' in line:
            print(line[:160],flush=True)


def await_activity(name):
    for _ in range(40):
        active = shell('dumpsys', 'activity', 'activities')
        if any('resumedactivity' in line.lower() and PACKAGE + '/' in line and name in line
               for line in active.splitlines()):
            return
        time.sleep(0.5)
    raise AssertionError('Did not reach ' + name)


def tap_widget(kind):
    controls = set()
    waited = False
    for _ in range(14):
        xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
        if '<hierarchy' not in xml or '</hierarchy>' not in xml:
            time.sleep(0.5)
            continue
        root = ET.fromstring(xml[xml.index('<hierarchy'):xml.index('</hierarchy>')+12])
        for node in root.iter('node'):
            resource = node.get('resource-id','')
            controls.add((node.get('package',''),node.get('class',''),resource))
            # System UI sometimes stalls during a cold emulator boot. Only choose
            # Android's explicit wait action, never dismiss permissions or a crash.
            if (node.get('package') == 'android' and resource == 'android:id/aerr_wait'
                    and not waited and node.get('enabled') == 'true'):
                waited = True
                x, y, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
                shell('input','tap',(x+right)//2,(y+bottom)//2)
                print('Waiting for the emulator to finish starting',flush=True)
                break
            if (node.get('package') == PACKAGE and node.get('class') == 'android.widget.' + kind
                    and node.get('enabled') == 'true'):
                x, y, right, bottom = map(int, re.findall(r'\d+', node.get('bounds')))
                shell('input', 'tap', (x + right) // 2, (y + bottom) // 2)
                return
    print('Visible widget types',sorted(controls)[:28],flush=True)
    raise AssertionError('Missing PIN ' + kind)


def enter(pin):
    tap_widget('EditText')
    # No logs, screen captures or fixed credentials.
    for digit in pin:
        shell('input', 'keyevent', 'KEYCODE_' + digit)
    tap_widget('Button')


def main():
    if not any(shell('getprop', key) == '1' for key in ['ro.kernel.qemu', 'ro.boot.qemu']):
        raise SystemExit('Only an Android emulator is allowed')
    if shell('pm', 'list', 'packages', PACKAGE):
        raise SystemExit('The preview is already installed. Use an empty emulator.')
    if 'Success' not in adb('install', '--no-streaming', '--no-incremental', '-g', APK):
        raise AssertionError('Preview installation failed')
    shell('input', 'keyevent', 'KEYCODE_WAKEUP')
    shell('wm', 'dismiss-keyguard')
    shell('settings','put','system','screen_off_timeout','600000')
    launch('LockActivity')
    pin = f'{secrets.randbelow(1000000):06d}'
    enter(pin)
    enter(pin)
    await_activity('VoiceActivity')
    time.sleep(2)
    background(3)
    launch('VoiceActivity')
    print('PASS: fresh install, initial PIN and quick return', flush=True)
    background(63)
    launch('LockActivity')
    enter(pin)
    await_activity('VoiceActivity')
    print('PASS: PIN required after one minute, encrypted storage reopened', flush=True)
    background(2)
    shell('am', 'force-stop', PACKAGE)
    launch('LockActivity')
    print('PASS: process restart requires PIN even during grace', flush=True)


if __name__ == '__main__':
    try:
        main()
    except Exception:
        diagnostics()
        raise
