#!/usr/bin/env python3
"""Exercise the real launcher and native PIN UI on a disposable empty emulator."""
import argparse
import json
from pathlib import Path
import re
import secrets
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = 'dev.pocketllama.preview.ci410'
APK = Path('app/build/outputs/apk/preview/app-preview.apk')
COMMUNITY = 'dev.pocketllama.community'
RELEASE = json.loads((Path(__file__).resolve().parents[1] / 'distribution/release.json').read_bytes())
SIGNED_APK = Path('build/accepted') / f"PocketLlama-{RELEASE['versionName']}-community-arm64.apk"
BASELINE = Path('build/accepted/PocketLlama-4.1.0-arm64.apk')


def adb(*args):
    return subprocess.check_output(['adb', *map(str, args)], text=True,
                                   timeout=360 if args[0] == 'install' else 150).strip()


def shell(*args):
    return adb('shell', *args)


def launch(expect):
    report = shell('am', 'start', '-W', '-a', 'android.intent.action.MAIN', '-c',
                   'android.intent.category.LAUNCHER', '-n', PACKAGE + '/dev.pocketllama.MainActivity')
    await_activity(expect)
    # Include emulator launch observations, never the PIN, intents or view contents.
    for label in ('TotalTime', 'WaitTime'):
        match = re.search(r'^' + label + r':\s*(\d+)\s*$', report, re.M)
        if match:
            print(f'Launcher {expect} {label}={match.group(1)}ms', flush=True)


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


def is_preview_crash(crashes, events, pid):
    # AndroidRuntime reports every process in the system-wide crash buffer,
    # including shell UI automation. Match this install and its named services.
    package = re.escape(PACKAGE) + r'(?::[a-zA-Z0-9_.]+)?'
    return (re.search(r'Process:\s*' + package + r',\s*PID:', crashes) is not None
            or re.search(r'>>>\s*' + package + r'\s*<<<', crashes) is not None
            or re.search(r'AndroidRuntime\(\s*' + re.escape(pid) + r'\): FATAL EXCEPTION', crashes) is not None
            or re.search(r'am_crash[^\n]*,' + package + r',', events) is not None)


def assert_healthy(pid):
    if shell('pidof', PACKAGE) != pid:
        raise AssertionError('The preview process died or restarted')
    crashes = adb('logcat', '-d', '-b', 'crash', '-v', 'brief')
    events = adb('logcat', '-d', '-b', 'events', '-v', 'brief', 'am_crash:I', '*:S')
    if is_preview_crash(crashes, events, pid):
        raise AssertionError('Android reported a preview crash')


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
                from emulator_probe import wait_for_launcher
                waited = wait_for_launcher()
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


def snapshot(compressed=False):
    options = ['--compressed'] if compressed else []
    for attempt in range(4):
        xml = adb('exec-out', 'uiautomator', 'dump', *options, '/dev/tty')
        if '<hierarchy' in xml and '</hierarchy>' in xml:
            root = ET.fromstring(xml[xml.index('<hierarchy'):xml.index('</hierarchy>')+12])
            return [n.attrib for n in root.iter('node')]
        time.sleep(.25)
    raise AssertionError('Could not inspect UI on the empty test emulator')


def strings(n):
    return (n.get('resource-id','').split('/')[-1].lower(), n.get('text','').strip().lower(),
            n.get('content-desc','').strip().lower())


def tap(node):
    x,y,r,b=map(int,re.findall(r'-?\d+',node['bounds']))
    assert r>x and b>y and node.get('enabled')=='true', node.get('class')
    shell('input','tap',(x+r)//2,(y+b)//2)
    time.sleep(.35)


def find(label, match, tries=7):
    waited = False
    # A WebView may expose a group before its virtual controls. The compact
    # tree asks for actionable descendants without decorative parents. Never
    # infer a control's location from its container or retry an input event.
    for attempt in range(tries):
        nodes = snapshot(compressed=attempt % 2 == 1)
        for node in nodes:
            if node.get('package')==PACKAGE and match(node):
                return node
        wait=next((n for n in nodes if n.get('package')=='android' and
                  n.get('resource-id')=='android:id/aerr_wait' and n.get('enabled')=='true'),None)
        if wait and not waited:
            from emulator_probe import wait_for_launcher
            waited = wait_for_launcher()
        time.sleep(.45)
    # The emulator is a private throwaway with no supplied text. Exclude all
    # input contents, screenshots and native PIN controls from diagnostics.
    print('UI roles and bounds',[(n.get('class','').split('.')[-1],n.get('resource-id','').split('/')[-1],n.get('bounds'))
          for n in nodes if n.get('package')==PACKAGE][:55],flush=True)
    raise AssertionError('Missing '+label)


def matches(*labels):
    allowed={name.lower() for name in labels}
    return lambda n: any(v in allowed for v in strings(n))


def open_reader_and_back():
    assert any(shell('getprop', key)=='1' for key in ('ro.kernel.qemu','ro.boot.qemu'))
    tap(find('standalone editor',matches('openSpeech','Read aloud','Озвучить текст')))
    # An EditText alone could also be the search box on an uninitialized library.
    find('speech reader', matches('ZONOS3-Mini · Pokka', 'Pokka Mini', 'speechTitle', 'speechInput'))
    find('reader text input', lambda n: matches('speechInput', 'Text to read aloud', 'Текст для озвучки')(n)
         or n.get('class', '').endswith('EditText') and strings(n)[0] != 'librarysearch')
    print('PASS installed WebView library -> standalone reader',flush=True)
    shell('input','keyevent','KEYCODE_BACK')
    find('library after system back',matches('openSpeech','Read aloud','Озвучить текст'))
    await_activity('VoiceActivity')
    print('PASS Android system Back returned to library on API',shell('getprop','ro.build.version.sdk'),flush=True)


def reader():
    open_reader_and_back()
    tap(find('reader after system back',matches('openSpeech','Read aloud','Озвучить текст')))
    tap(find('add voice',matches('Create my voice','Создать мой голос','+ Mine','+ Мой','+Mine','+Мой')))
    button=matches('voiceCreate','Record 5 seconds','Записать 5 секунд')
    assert find('inactive capture',button).get('enabled')=='false'
    checkbox=find('voice consent', lambda n: n.get('checkable')=='true' or matches(
        'voiceConsent','This is my voice or I have permission to use it.',
        'Это мой голос или у меня есть разрешение на его использование.')(n))
    # No host microphone or human sample. The emulator has audio disabled.
    tap(checkbox)
    ready=find('capture after consent',lambda n:button(n) and n.get('enabled')=='true')
    print('PASS installed consent required before microphone enrollment',flush=True)
    tap(ready)
    for _ in range(8):
        nodes=snapshot()
        allowed={'com.android.permissioncontroller','com.google.android.permissioncontroller'}
        system=[n for n in nodes if n.get('package') in allowed]
        permission=next((n for n in system if strings(n)[0]=='permission_allow_foreground_only_button'),None)
        if permission is not None:
            message=' '.join(' '.join(strings(n)) for n in system)
            assert any(s in message for s in ('record audio','microphone','микрофон','записывать аудио','записывать звук'))
            tap(permission)
            break
        time.sleep(.4)
    else:raise AssertionError('Expected first Android microphone permission prompt')
    print('PASS real Android microphone permission dialog in the isolated preview',flush=True)
    find('enrollment started',lambda n:any(
        s.startswith(('starting in','начало через','speak ·','говорите ·','приготовьтесь','get ready'))
        for s in strings(n)) or matches('Запись образца','Recording sample','Cancel','Отмена')(n),tries=3)
    print('PASS Android foreground countdown after permission callback',flush=True)
    shell('input','keyevent','KEYCODE_HOME')
    time.sleep(2)
    launch('VoiceActivity')
    find('reader restored after cancellation',matches('Create my voice','Создать мой голос','+ Mine','+ Мой','+Mine','+Мой'))
    assert not any(button(n) for n in snapshot() if n.get('package')==PACKAGE)
    print('PASS stopped enrollment on background and returned to empty reader, no saved voice',flush=True)


def camera_separated(frame, button, sideways):
    x, y, right, bottom = map(int, re.findall(r'-?\d+', frame))
    l, t, r, b = map(int, re.findall(r'-?\d+', button))
    if min(right-x, bottom-y, r-l, b-t) < 48:
        return False
    return right <= l if sideways else bottom <= t


def camera_layout(sideways, pages):
    preview = matches('Camera preview', 'Предпросмотр камеры')
    capture = matches('Capture page', 'Снять страницу')
    done = matches('Done · ' + str(pages), 'Готово · ' + str(pages))
    bounds = {}
    for attempt in range(10):
        nodes = [n for n in snapshot() if n.get('package') == PACKAGE]
        frame = next((n for n in nodes if preview(n)), None)
        button = next((n for n in nodes if capture(n) and n.get('enabled') == 'true'), None)
        if frame and button and any(done(n) for n in nodes):
            bounds = {'frame': frame['bounds'], 'shutter': button['bounds']}
            if camera_separated(bounds['frame'], bounds['shutter'], sideways):
                print('Camera layout', 'side' if sideways else 'bottom', pages, bounds, flush=True)
                return button
        time.sleep(.3)
    raise AssertionError(f'Camera layout mismatch, side={sideways}, pages={pages}, bounds={bounds}')


def scanner():
    # The runner explicitly uses the software camera, without a host webcam.
    assert any(shell('getprop', key)=='1' for key in ('ro.kernel.qemu','ro.boot.qemu'))
    shell('input','keyevent','KEYCODE_BACK')
    tap(find('scanner tab',matches('navPhotos','Scanner','Сканер')))
    await_activity('PhotoActivity')
    tap(find('new document',matches('camera','Scan a document','Сканировать документ')))
    for _ in range(9):
        system=[n for n in snapshot() if n.get('package') in (
            'com.android.permissioncontroller','com.google.android.permissioncontroller')]
        permission=next((n for n in system if strings(n)[0]=='permission_allow_foreground_only_button'),None)
        if permission is not None:
            message=' '.join(' '.join(strings(n)) for n in system)
            assert any(s in message for s in ('camera','камер','фото','take pictures'))
            tap(permission)
            break
        time.sleep(.4)
    else:raise AssertionError('Expected first Android camera permission prompt')
    await_activity('PhotoCameraActivity')
    shutter=matches('Capture page','Снять страницу')
    can_capture=lambda n: shutter(n) and n.get('enabled')=='true'
    find('first live camera preview',can_capture,12)
    tap(camera_layout(False, 0))
    find('first encrypted page',matches('Done · 1','Готово · 1'),10)
    print('PASS installed Camera2 permission and first encrypted page',flush=True)
    shell('input','keyevent','KEYCODE_HOME')
    time.sleep(3)
    launch('PhotoCameraActivity')
    find('reopened camera preview',can_capture,12)
    edges = matches('Document edges', 'Границы документа')
    tap(find('document edges', edges))
    previous = shell('wm', 'user-rotation')
    assert re.fullmatch(r'free|lock [0-3]', previous), 'Unexpected emulator rotation'
    try:
        shell('wm', 'user-rotation', 'lock', '1')
        camera_layout(True, 1)
        find('document edges remain enabled', lambda n: edges(n) and n.get('checked') == 'true')
        tap(camera_layout(True, 1))
        find('second encrypted page', matches('Done · 2', 'Готово · 2'), 10)
        # A half-turn changes display orientation without resizing the surface.
        shell('wm', 'user-rotation', 'lock', '3')
        camera_layout(True, 2)
        shell('wm', 'user-rotation', 'lock', '0')
        camera_layout(False, 2)
        print('PASS rotated Camera2, unobstructed preview, shutter, edge setting and page count', flush=True)
    finally:
        shell('wm', 'user-rotation', *previous.split())
    shell('input','keyevent','KEYCODE_BACK')
    await_activity('PhotoActivity')
    find('document after Back',matches('addCamera','＋ Снять страницу','＋ Capture page','＋ Capture a page'))
    shell('input','keyevent','KEYCODE_BACK')
    find('gallery after Back',matches('camera','Scan a document','Сканировать документ'))
    shell('input','keyevent','KEYCODE_BACK')
    await_activity('VoiceActivity')
    print('PASS Camera2 resume, page 2 with edges, document, gallery and Back',flush=True)


def focused_activity(name):
    window = shell('dumpsys', 'window')
    return any('mCurrentFocus=' in line and PACKAGE + '/' in line and line.rstrip('} ').endswith('.' + name)
               for line in window.splitlines())


def notes(*, baseline=False):
    tap(find('notes tab',matches('navNotes','Notes','Заметки')))
    await_activity('NotesActivity')
    # onResume may run before the previous Activity loses focus.
    for _ in range(32):
        if focused_activity('NotesActivity'):
            break
        time.sleep(.25)
    else:
        raise AssertionError('Notes did not take focus')
    new_note=matches('newNote','New note','Новая заметка')
    tap(find('new note',new_note))
    def body(node):
        return node.get('class','').endswith('EditText') and matches(
            'noteBody','Note text','Текст заметки','Начните писать…','Start writing…')(node)
    # The new-note screen first focuses the title and resizes for the IME.
    # Tap the upper part of the body, away from the moving keyboard edge.
    editor = find('editor body', body)
    left, top, right, bottom = map(int, re.findall(r'-?\d+', editor['bounds']))
    assert right > left and bottom > top and editor.get('enabled') == 'true'
    shell('input', 'tap', (left + right) // 2, top + min(36, (bottom - top) // 3))
    find('focused note body', lambda node: body(node) and node.get('focused') == 'true')
    shell('input','text','pocket42')
    if baseline:
        # Seed a confirmed 4.1.0 record before attempting the package upgrade.
        # The independent 4.1.3 cold-install case still presses Home immediately.
        find('baseline editor input', lambda n: n.get('class', '').endswith('EditText')
             and any('pocket42' in value for value in strings(n)))
    shell('input','keyevent','KEYCODE_HOME')
    time.sleep(2)
    launch('NotesActivity')
    find('retained note text',lambda n:any('pocket42' in s for s in strings(n)))
    tap(find('end editing',matches('doneEditing','Готово','Done')))
    time.sleep(.6)
    shell('input','keyevent','KEYCODE_BACK')
    find('note list after Back',new_note)
    saved=find('encrypted note preview',lambda n:any('pocket42' in s for s in strings(n)))
    tap(saved)
    find('saved note body',lambda n:n.get('class','').endswith('EditText')
         and any('pocket42' in s for s in strings(n)))
    shell('input','keyevent','KEYCODE_BACK')
    find('notes after reopen',new_note)
    shell('input','keyevent','KEYCODE_BACK')
    await_activity('VoiceActivity')
    print('PASS installed WebView note typing, Home, resume, Back, saved preview and reopen',flush=True)


def keyboard_visible(display, input_method):
    # Match the IME source itself, never a navigation bar or gesture inset.
    visibility = []
    for line in display.splitlines():
        if re.search(r'\b(?:mType|type)=ime\b', line):
            visible = re.search(r'\b(?:mVisible|visible)=(true|false)\b', line)
            if visible:
                visibility.append(visible[1] == 'true')
    if visibility:
        return any(visibility)
    state = re.search(r'\bmInputShown=(true|false)\b', input_method)
    return state[1] == 'true' if state else None


def back_state(dump):
    # Do not log unsanitized dumps. The platform also prints view contents.
    summary = re.search(r'PocketBack calls=([0-9]+) replies=([0-9]+) ready=(true|false) '
                        r'focus=(true|false) ime=(true|false) finishing=(true|false)', dump)
    return dict(zip(('calls', 'replies', 'ready', 'focus', 'ime', 'finishing'), summary.groups())) if summary else {}


def back_owners(dump):
    # Restrict output to a fixed vocabulary. Platform class names may carry extra context.
    owners = []
    for line in dump.splitlines():
        match = re.fullmatch(r'\s*(Top )?Callback: (.+)', line)
        if not match:
            continue
        kind = next((value for part, value in (
            ('dev.pocketllama', 'app'), ('Ime', 'keyboard'), ('chromium', 'web'),
            ('WebView', 'web'), ('DecorView', 'decor'), ('ViewRootImpl', 'compat'),
            ('android.app.', 'activity'), ('android.view.', 'view'), ('android.widget.', 'widget')
        ) if part in match[2]), 'other')
        owners.append(('top=' if match[1] else '') + kind)
    return owners[:10]


def trace_back():
    dump = shell('dumpsys', 'activity', PACKAGE + '/dev.pocketllama.ChatActivity')
    print('Chat navigation', back_state(dump), 'dispatcher', 'WindowOnBackDispatcher:' in dump,
          'owners', back_owners(dump), 'view root', 'ViewRootImpl' in dump,
          'back gesture', 'mBackGestureInProgress=true' in dump, flush=True)


def chat_back():
    # A toolbar navigation and WebView attachment can precede system window
    # focus. Never send a second app Back after an unexplained failed attempt.
    stable = 0
    hid_keyboard = False
    for _ in range(20):
        if not focused_activity('ChatActivity'):
            stable = 0
            time.sleep(.25)
            continue
        visible = keyboard_visible(shell('dumpsys', 'window', 'displays'), '')
        if visible is None:
            visible = keyboard_visible('', shell('dumpsys', 'input_method'))
        if visible:
            if not hid_keyboard:
                shell('input', 'keyevent', 'KEYCODE_BACK')
                hid_keyboard = True
            stable = 0
        else:
            stable += 1
            if stable >= 2:
                print('Chat system Back, keyboard visible', visible, 'initial IME dismissed', hid_keyboard, flush=True)
                trace_back()
                shell('input', 'keyevent', 'KEYCODE_BACK')
                try:
                    await_activity('VoiceActivity')
                except AssertionError:
                    trace_back()
                    raise
                return
        time.sleep(.25)
    raise AssertionError('Chat did not take focus with a closed keyboard')


def await_chat_window():
    # onResume can precede decryption, textarea enablement and the first frame.
    # Attach the observer to the settled window so that it never seeds Chromium's
    # accessibility cache with a partially constructed form.
    stable = 0
    for _ in range(32):
        state = back_state(shell('dumpsys', 'activity', PACKAGE + '/dev.pocketllama.ChatActivity'))
        if (state.get('ready') == 'true' and state.get('focus') == 'true'
                and state.get('finishing') == 'false'):
            stable += 1
            if stable == 2:
                return
        else:
            stable = 0
        time.sleep(.25)
    raise AssertionError('Chat window did not finish loading with focus')


def focus_next_chat_control():
    if not focused_activity('ChatActivity'):
        raise AssertionError('Chat lost focus during keyboard traversal')
    shell('input', 'keyevent', 'KEYCODE_TAB')


def chat_editor(expected=None, observer=None):
    if observer:
        step = {None: 'new', 'chat42': 'saved', 'chat42x': 'edited'}[expected]
        try:
            return observer.locate(step, focus_next_chat_control)
        except AssertionError:
            trace_back()
            raise
    # A WebView can present its landmarks before it exposes the virtual form
    # controls. Inspect both accessibility trees and distinguish a missing editor
    # from an editor with the wrong draft. Never type over a failed assertion.
    seen = False
    enabled = False
    for attempt in range(8):
        nodes = [n for n in snapshot(compressed=attempt % 2 == 1) if n.get('package') == PACKAGE]
        for n in nodes:
            if not n.get('class', '').endswith('EditText') or strings(n)[0] not in ('input', ''):
                continue
            seen = True
            if n.get('enabled') != 'true':
                continue
            enabled = True
            if expected is None or any(s == expected or s.startswith(expected + ', ') for s in strings(n)):
                return n
        time.sleep(.35)
    trace_back()
    if enabled:
        raise AssertionError('Chat draft differs from the saved text')
    if seen:
        raise AssertionError('Chat editor never enabled')
    print('Chat landmarks', [strings(n)[0] for n in nodes if strings(n)[0] in (
        'app', 'back', 'feed', 'composer', 'input', 'send', 'tools')], flush=True)
    raise AssertionError('Missing chat editor in the Android accessibility hierarchy')


def prepare_chat_input(node, observer, *, append=False):
    # Traversing a WebView with Tab can already place focus in the textarea
    # and select its value. A second tap during IME resize can move the caret.
    if node.get('focused') != 'true':
        tap(node)
    if observer:
        node = observer.locate('append' if append else 'typing')
    if append and node.get('caret') != 'true':
        # At the right edge DPAD_RIGHT can move focus out of the WebView
        # field. Use End only for a selection or a misplaced caret.
        shell('input', 'keyevent', 'KEYCODE_MOVE_END')
        if observer:
            observer.locate('end')


def chat():
    # Keep the automation service registered during all editor transitions.
    # This avoids repeatedly registering a shell uiautomator client with
    # the legacy system accessibility service as WebView and the IME change.
    api = int(shell('getprop', 'ro.build.version.sdk'))
    if api >= 34 or (api == 29 and PACKAGE == 'dev.pocketllama.test.minapi'):
        import chat_window_probe
        with chat_window_probe.session(shell, community=PACKAGE == COMMUNITY) as observer:
            exercise_chat(observer)
    else:
        exercise_chat(None)


def exercise_chat(observer):
    open_chat = matches('navChat', 'Chat', 'Чат')
    tap(observer.locate('nav') if observer else find('chat tab', open_chat))
    await_activity('ChatActivity')
    if observer:
        await_chat_window()
    prepare_chat_input(chat_editor(observer=observer), observer)
    shell('input', 'text', 'chat42')
    chat_editor('chat42', observer)
    shell('input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(2)
    launch('ChatActivity')
    draft = 'chat42'
    chat_editor(draft, observer)
    # The keyboard may own the first Back. Use the app button first, then
    # check the system handler without a keyboard after a fresh reopen.
    if observer:
        tap(observer.locate('back'))
    else:
        tap(find('chat back', matches('back', 'Back to recordings', 'Назад к записям')))
    await_activity('VoiceActivity')
    for iteration in range(3):
        tap(observer.locate('nav') if observer else find('chat tab after Back', open_chat))
        await_activity('ChatActivity')
        if observer:
            await_chat_window()
        saved = chat_editor(draft, observer)
        if iteration == 1:
            prepare_chat_input(saved, observer, append=True)
            shell('input', 'text', 'x')
            draft = 'chat42x'
            chat_editor(draft, observer)
        chat_back()
        print('PASS chat system Back on reopen', iteration + 1, flush=True)
    print('PASS installed chat, encrypted draft, Home, toolbar and system Back', flush=True)


def first_launch(apk=None):
    if not any(shell('getprop', key) == '1' for key in ['ro.kernel.qemu', 'ro.boot.qemu']):
        raise SystemExit('Only an Android emulator is allowed')
    if shell('pm', 'list', 'packages', PACKAGE):
        raise SystemExit('The preview is already installed. Use an empty emulator.')
    # Stream the large APK straight to PackageInstaller. Avoid a second copy in /data/local/tmp.
    if 'Success' not in adb('install', '--streaming', '--no-incremental', apk or APK):
        raise AssertionError('Preview installation failed')
    shell('input', 'keyevent', 'KEYCODE_WAKEUP')
    shell('wm', 'dismiss-keyguard')
    shell('settings','put','system','screen_off_timeout','600000')
    info = shell('dumpsys', 'webviewupdate')
    provider = re.search(r'Current WebView package[^\n]*?([0-9]+(?:\.[0-9]+){2,3})', info)
    if provider:
        print('Android WebView', provider[1], flush=True)
    launch('LockActivity')
    pin = f'{secrets.randbelow(1000000):06d}'
    enter(pin)
    enter(pin)
    await_activity('VoiceActivity')
    pid = shell('pidof', PACKAGE)
    if not pid.isdecimal():
        raise AssertionError('Missing app process')
    return pid, pin


def replace_community(pin, previous_code):
    from device_memory import identity
    if PACKAGE != COMMUNITY or not any(shell('getprop', key) == '1'
                                       for key in ('ro.kernel.qemu', 'ro.boot.qemu')):
        raise RuntimeError('Community replacement requires the disposable emulator')
    uid, code = identity(PACKAGE)
    print('Emulator space before package replacement:', shell('df', '-k', '/data'), flush=True)
    if code != previous_code:
        raise AssertionError('Unexpected installed community version')
    shell('am', 'force-stop', PACKAGE)
    if 'Success' not in adb('install', '-r', '--streaming', '--no-incremental', APK):
        raise AssertionError('Community replacement failed')
    if identity(PACKAGE) != (uid, RELEASE['versionCode']):
        raise AssertionError('Community UID changed or candidate version not installed')
    launch('LockActivity')
    enter(pin)
    await_activity('VoiceActivity')


def upgrade():
    pid, pin = first_launch(BASELINE)
    notes(baseline=True)
    assert_healthy(pid)
    replace_community(pin, 47)
    updated_pid = shell('pidof', PACKAGE)
    if not updated_pid.isdecimal():
        raise AssertionError('Missing updated app process')
    tap(find('notes tab after upgrade', matches('navNotes', 'Notes', 'Заметки')))
    await_activity('NotesActivity')
    tap(find('pre-upgrade note', lambda n: any('pocket42' in s for s in strings(n))))
    find('decrypted note body', lambda n: n.get('class', '').endswith('EditText')
         and any('pocket42' in s for s in strings(n)))
    assert_healthy(updated_pid)
    print('PASS: 4.1.0 update retained UID, PIN and encrypted note', flush=True)


def main():
    pid, pin = first_launch()
    time.sleep(2)
    background(3)
    launch('VoiceActivity')
    print('PASS: fresh install, initial PIN and quick return', flush=True)
    background(63)
    launch('LockActivity')
    enter(pin)
    await_activity('VoiceActivity')
    print('PASS: PIN required after one minute, encrypted storage reopened', flush=True)
    reader()
    assert_healthy(pid)
    scanner()
    notes()
    chat()
    assert_healthy(pid)
    print('PASS process identity and app/service crash checks', flush=True)
    background(2)
    shell('am', 'force-stop', PACKAGE)
    launch('LockActivity')
    print('PASS: process restart requires PIN even during grace', flush=True)
    if PACKAGE == COMMUNITY:
        replace_community(pin, RELEASE['versionCode'])
        print('PASS: retained PIN and encrypted storage after signed reinstall', flush=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--community', action='store_true', help='Fresh install and reinstall the signed candidate')
    mode.add_argument('--upgrade', action='store_true', help='Upgrade from the verified 4.1.0 release')
    args = parser.parse_args()
    if args.community or args.upgrade:
        PACKAGE, APK = COMMUNITY, SIGNED_APK
    try:
        if args.upgrade:
            upgrade()
        else:
            main()
    except Exception:
        diagnostics()
        raise
