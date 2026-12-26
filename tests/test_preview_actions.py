"""Window dump variations and ownership checks for the disposable emulator."""
import importlib.util
import os
from pathlib import Path
import unittest
from unittest.mock import Mock, patch

script = Path(__file__).resolve().parents[1] / 'scripts/test-preview-pin.py'
spec = importlib.util.spec_from_file_location('pin_probe', script)
probe = importlib.util.module_from_spec(spec)
spec.loader.exec_module(probe)


window_spec = importlib.util.spec_from_file_location('window_probe', script.with_name('chat_window_probe.py'))
observer = importlib.util.module_from_spec(window_spec)
window_spec.loader.exec_module(observer)


emulator_spec = importlib.util.spec_from_file_location('emulator_probe', script.with_name('emulator_probe.py'))
emulator = importlib.util.module_from_spec(emulator_spec)
with patch.dict(os.environ, ANDROID_HOME='.'):
    emulator_spec.loader.exec_module(emulator)


class PreviewActions(unittest.TestCase):
    def test_only_an_empty_emulator_may_get_the_upgrade_baseline(self):
        for answers in (['0', '0'], ['1', 'package:' + probe.COMMUNITY]):
            with patch.object(probe, 'PACKAGE', probe.COMMUNITY), \
                    patch.object(probe, 'shell', side_effect=answers), patch.object(probe, 'adb') as adb:
                with self.assertRaises(SystemExit):
                    probe.first_launch(probe.BASELINE)
                adb.assert_not_called()

    def test_upgrade_checks_versions_and_uid_before_entering_pin(self):
        candidate = (10123, probe.RELEASE['versionCode'])
        old = (10123, 46)
        self.assertNotEqual(candidate, old)
        self.assertNotEqual(probe.BASELINE, probe.SIGNED_APK)
        for before, after in [(candidate, candidate), (old, old), (old, (10124, candidate[1])),
                              (old, candidate)]:
            memory = Mock()
            memory.identity.side_effect = [before, after]
            with self.subTest(before=before, after=after), \
                    patch.dict('sys.modules', device_memory=memory), \
                    patch.object(probe, 'PACKAGE', probe.COMMUNITY), patch.object(probe, 'APK', probe.SIGNED_APK), \
                    patch.object(probe, 'shell', return_value='1'), \
                    patch.object(probe, 'adb', return_value='Success') as adb, \
                    patch.object(probe, 'launch') as launch, patch.object(probe, 'enter') as enter, \
                    patch.object(probe, 'await_activity') as visit:
                if before == old and after == candidate:
                    probe.replace_community('test', 46)
                    launch.assert_called_once_with('LockActivity')
                    enter.assert_called_once_with('test')
                    visit.assert_called_once_with('VoiceActivity')
                else:
                    with self.assertRaises(AssertionError):
                        probe.replace_community('test', 46)
                    enter.assert_not_called()
                if before == old:
                    adb.assert_called_once_with('install', '-r', '--streaming', '--no-incremental', probe.SIGNED_APK)
                else:
                    adb.assert_not_called()

    def test_wait_is_limited_to_the_same_emulator_launcher_dialog(self):
        dialog = 'mCurrentFocus=Window{123 u0 Application Not Responding: com.google.android.apps.nexuslauncher}'
        xml = ('<hierarchy><node package="android" enabled="true" resource-id="android:id/aerr_wait" '
               'bounds="[30,60][70,120]"/></hierarchy>UI hierarchy dumped to: /dev/tty')
        calls = [dialog, '1', xml, dialog]
        with patch.object(emulator, 'adb', side_effect=calls), patch.object(emulator, 'run') as run:
            self.assertTrue(emulator.wait_for_launcher())
            run.assert_called_once_with('adb', 'shell', 'input', 'tap', 50, 90)
        for response in ([dialog.replace('com.google.android.apps.nexuslauncher', probe.PACKAGE)],
                         [dialog, '0', '0'], [dialog, '1', xml.replace('aerr_wait', 'aerr_close')],
                         [dialog, '1', xml.replace('android"', 'other"')], [dialog, '1', xml, ''],
                         [dialog, '1', xml, dialog.replace('123', '321')]):
            with patch.object(emulator, 'adb', side_effect=response), patch.object(emulator, 'run') as run:
                self.assertFalse(emulator.wait_for_launcher())
                run.assert_not_called()

    def test_observer_installs_only_on_empty_emulator(self):
        with patch.dict('sys.modules', emulator_probe=emulator), \
                patch.object(emulator, 'adb', side_effect=['0', '0', '1', observer.PACKAGE, '1', '']), \
                patch.object(emulator, 'run') as run, patch.object(observer, 'build') as build, \
                patch.object(emulator, 'sign') as sign:
            for _ in range(2):
                with self.assertRaises(RuntimeError):
                    observer.install()
            build.assert_not_called()
            sign.assert_not_called()
            run.assert_not_called()
            observer.install()
            folder = build.call_args.args[0]
            self.assertIsInstance(folder, Path)
            build.assert_called_once_with(folder, emulator.TOOLS, emulator.ANDROID)
            sign.assert_called_once_with(folder, build.return_value)
            run.assert_called_once_with('adb', 'install', '--no-streaming', '--no-incremental', sign.return_value)
            self.assertFalse(folder.exists())

    def test_observer_uses_only_control_bounds_and_expected_state(self):
        report = 'nodes=9 missing=0 web=true input=true\n[84,2300][1220,2540]'
        client = observer.Observer(None, None)
        with patch.object(client, 'request', return_value=report) as request:
            self.assertEqual(probe.chat_editor('chat42x', client),
                             {'bounds': '[84,2300][1220,2540]', 'enabled': 'true'})
            request.assert_called_once_with('full', 'edited')
        for bad in ('', 'error', report.replace('84,', 'wrong,')):
            with patch.object(client, 'request', return_value=bad), self.assertRaises(AssertionError):
                client.locate('saved')
        with self.assertRaises(ValueError):
            client.locate('unexpected')

    @patch('time.sleep')
    def test_mailbox_stays_in_the_test_uid_and_advances_once_per_request(self, pause):
        with patch.object(probe, 'shell') as shell, patch.object(observer.subprocess, 'Popen') as popen:
            process = popen.return_value
            process.poll.return_value = None
            client = observer.Observer(shell, process)
            shell.side_effect = [None, observer.subprocess.CalledProcessError(1, 'not yet'), 'done',
                                 None, 'next']
            self.assertEqual(client.request('full', 'nav'), 'done')
            self.assertEqual(client.request('full', 'new'), 'next')
            self.assertEqual([c.args[2:] for c in shell.call_args_list], [
                ('mkdir', 'files/request-0-full-nav'), ('cat', 'files/answer-0'),
                ('cat', 'files/answer-0'), ('mkdir', 'files/request-1-full-new'),
                ('cat', 'files/answer-1')])
            self.assertTrue(all(c.args[:2] == ('run-as', observer.PACKAGE) for c in shell.call_args_list))
            process.poll.return_value = 1
            shell.side_effect = [None]
            with self.assertRaises(AssertionError):
                client.request('full', 'back')

    @patch('time.sleep')
    def test_webview_must_finish_loading_and_keep_focus(self, pause):
        ready = 'PocketBack calls=0 replies=0 ready=true focus=true ime=false finishing=false'
        for unstable in ('', ready.replace('focus=true', 'focus=false'),
                         ready.replace('ready=true', 'ready=false'),
                         ready.replace('finishing=false', 'finishing=true')):
            with patch.object(probe, 'shell', side_effect=(ready, unstable, ready, ready)) as shell:
                probe.await_chat_window()
                self.assertEqual(shell.call_count, 4)
                self.assertTrue(all(c.args[:2] == ('dumpsys', 'activity') for c in shell.call_args_list))
            with patch.object(probe, 'shell', return_value=unstable), self.assertRaises(AssertionError):
                probe.await_chat_window()

    def test_compact_tree_only_for_an_unpopulated_control(self):
        client = observer.Observer(None, None)
        empty = ('nodes=7 missing=0 web=true nav=false toolbar=false '
                 'composer=false editor=false enabled=false input=false editable=false visible=false\nabsent')
        ready = 'nodes=18 web=true\n[84,2300][1220,2540]'
        for role in ('saved', 'nav', 'back'):
            with patch.object(client, 'request', side_effect=[empty, ready]) as request:
                self.assertEqual(client.locate(role)['bounds'], '[84,2300][1220,2540]')
                self.assertEqual([c.args for c in request.call_args_list], [('full', role), ('compact', role)])
        partial = empty.replace('toolbar=false composer=false', 'toolbar=true composer=true')
        for value, attempts in [(empty, 2), (partial, 2),
                                (partial.replace('input=false', 'input=true'), 1),
                                (partial.replace('editor=false', 'editor=true'), 1),
                                (empty.replace('web=true', 'web=false'), 1), ('probeError', 1)]:
            with patch.object(client, 'request', return_value=value) as request:
                with self.assertRaises(AssertionError):
                    client.locate('edited')
                self.assertEqual(request.call_count, attempts)
        with patch.object(client, 'request', return_value=partial) as request:
            with self.assertRaises(AssertionError):
                client.locate('back')
            request.assert_called_once()

    def test_tab_requires_missing_editor_and_chat_window(self):
        client = observer.Observer(None, None)
        missing = ('nodes=27 web=true toolbar=true composer=true '
                   'editor=false enabled=false input=false\nabsent')
        ready = 'nodes=28 web=true editor=true enabled=true input=true\n[89,100][410,211]'
        with patch.object(probe, 'focused_activity', return_value=True) as focus, \
                patch.object(probe, 'shell') as event, \
                patch.object(client, 'request', side_effect=[missing, missing, ready]) as request:
            self.assertEqual(probe.chat_editor('chat42', client)['bounds'], '[89,100][410,211]')
            event.assert_called_once_with('input', 'keyevent', 'KEYCODE_TAB')
            focus.assert_called_once_with('ChatActivity')
            self.assertEqual(request.call_args.args, ('tab', 'saved'))
        with patch.object(probe, 'focused_activity', return_value=False), \
                patch.object(probe, 'shell') as event, \
                patch.object(client, 'request', return_value=missing):
            with self.assertRaisesRegex(AssertionError, 'lost focus'):
                client.locate('saved', probe.focus_next_chat_control)
            event.assert_not_called()
        for field in ('editor', 'enabled', 'input'):
            with patch.object(client, 'request', return_value=missing.replace(field+'=false', field+'=true')), \
                    patch.object(probe, 'shell') as event:
                with self.assertRaises(AssertionError):
                    client.locate('saved', probe.focus_next_chat_control)
                event.assert_not_called()
        with patch.object(client, 'request', return_value=missing), \
                patch.object(probe, 'focused_activity', return_value=True), patch.object(probe, 'shell') as event:
            with self.assertRaises(AssertionError):
                client.locate('new', probe.focus_next_chat_control)
            self.assertEqual(event.call_count, 12)

    def test_tab_focused_editor_must_not_receive_a_second_tap(self):
        client = observer.Observer(None, None)
        ready = 'nodes=27 web=true focused=true caret=true\n[89,100][410,211]'
        with patch.object(client, 'request', return_value=ready) as request, \
                patch.object(probe, 'shell') as event, patch.object(probe, 'tap') as tap:
            saved = client.locate('saved')
            probe.prepare_chat_input(saved, client, append=True)
            tap.assert_not_called()
            self.assertEqual(request.call_args.args, ('full', 'append'))
            event.assert_not_called()
            request.return_value = ready.replace('caret=true', 'selection=true caret=false')
            probe.prepare_chat_input(saved, client, append=True)
            event.assert_called_once_with('input', 'keyevent', 'KEYCODE_MOVE_END')
            self.assertEqual(request.call_args.args, ('full', 'end'))
            event.reset_mock()
            request.return_value = 'nodes=27 web=true input=true focused=false\nabsent'
            with self.assertRaises(AssertionError):
                probe.prepare_chat_input({'bounds': saved['bounds']}, client, append=True)
            tap.assert_called_once()
            event.assert_not_called()

    def test_editor_must_show_the_saved_draft(self):
        view = {'package': probe.PACKAGE, 'class': 'android.view.View', 'resource-id': 'composer'}
        editor = dict(view, **{'class': 'android.widget.EditText', 'resource-id': 'input',
                             'enabled': 'true', 'text': 'chat42x'})
        with patch.object(probe, 'snapshot', side_effect=([view], [editor])) as snapshots, \
                patch('time.sleep'):
            self.assertEqual(probe.chat_editor('chat42x'), editor)
            self.assertEqual([c.kwargs for c in snapshots.call_args_list],
                             [{'compressed': False}, {'compressed': True}])
        for item, reason in (
            (view, 'Missing chat editor'),
            (dict(editor, package='other'), 'Missing chat editor'),
            (dict(editor, enabled='false'), 'never enabled'),
            (dict(editor, text='chat42'), 'differs'),
            (dict(editor, text='chat42xy'), 'differs'),
        ):
            with patch.object(probe, 'snapshot', return_value=[item]), patch('time.sleep'), \
                    patch.object(probe, 'trace_back') as trace, patch.object(probe, 'shell') as shell:
                with self.assertRaisesRegex(AssertionError, reason):
                    probe.chat_editor('chat42x')
                trace.assert_called_once()
                shell.assert_not_called()

    @patch('time.sleep')
    def test_await_actual_widget_in_focused_webview(self, pause):
        dock = {'package': probe.PACKAGE, 'resource-id': 'notesDock'}
        button = dict(dock, **{'resource-id': 'newNote', 'enabled': 'true'})
        other = dict(button, package='other')
        with patch.object(probe, 'snapshot', side_effect=([dock, other], [button])) as snapshots, \
                patch.object(probe, 'shell') as shell:
            self.assertEqual(probe.find('new note', probe.matches('newNote')), button)
            self.assertEqual([c.kwargs for c in snapshots.call_args_list],
                             [{'compressed': False}, {'compressed': True}])
            shell.assert_not_called()
        with patch.object(probe, 'snapshot', return_value=[dock, other]), \
                patch.object(probe, 'shell') as shell:
            with self.assertRaisesRegex(AssertionError, 'Missing new note'):
                probe.find('new note', probe.matches('newNote'), 2)
            shell.assert_not_called()
        ready = 'mCurrentFocus=Window{abc u0 ' + probe.PACKAGE + '/dev.pocketllama.notes.NotesActivity}'
        for dump in (ready, ready.replace(probe.PACKAGE, 'other'), ready.replace('Notes', 'OtherNotes'),
                     ready.replace('mCurrentFocus', 'mFocusedApp')):
            with patch.object(probe, 'shell', return_value=dump):
                self.assertEqual(probe.focused_activity('NotesActivity'), dump == ready)

    def test_camera_positions(self):
        self.assertTrue(probe.camera_separated('[32,66][700,520]', '[20,660][760,770]', False))
        self.assertTrue(probe.camera_separated('[10,80][500,410]', '[510,260][740,390]', True))
        self.assertFalse(probe.camera_separated('[10,80][565,410]', '[510,260][740,390]', True))
        self.assertFalse(probe.camera_separated('[10,80][500,410]', '[30,215][540,310]', False))
        self.assertFalse(probe.camera_separated('[10,80][10,80]', '[510,260][740,390]', True))

    def test_input_visibility(self):
        for display, method, expected in (
            ("type=ime frame=[1,2] visible=false", "mInputShown=true", False),
            ("type=navigationBars visible=true\ntype=ime frame=[] visible=false", "", False),
            ("mType=ime mFrame=[] mVisible=true", "", True),
            ("mType=imeSomething visible=true", "", None),
            ("", "mInputShown=false", False),
            ("", "mInputShown=true", True),
        ):
            self.assertIs(probe.keyboard_visible(display, method), expected)

    def test_navigation_diagnostics(self):
        report = 'PocketBack calls=7 replies=4 ready=true focus=true ime=false finishing=false'
        self.assertEqual(probe.back_state('private-a\n' + report + ' private-b\n'), {
            'calls': '7', 'replies': '4', 'ready': 'true', 'focus': 'true',
            'ime': 'false', 'finishing': 'false'})
        self.assertEqual(probe.back_state('PocketBack unknown data'), {})
        self.assertEqual(probe.back_owners('   Top Callback: dev.pocketllama.secret@ABC\n'
                                          ' Callback: ImeCallback=ImeOnBackInvokedCallback@2222 Priority=0\n'
                                          ' Callback: org.chromium.webview.foo\n'
                                          ' Callback: redact this'), ['top=app', 'keyboard', 'web', 'other'])

    def test_single_app_back(self):
        for shown in (True, False):
            key_events = []

            def shell(*args):
                if args[0] == 'input':
                    key_events.append(args[-1])
                    return ''
                if args[:2] == ('dumpsys', 'activity'):
                    return ''
                if args == ('dumpsys', 'window'):
                    return 'mCurrentFocus=' + probe.PACKAGE + '/dev.pocketllama.ChatActivity'
                if args == ('dumpsys', 'window', 'displays'):
                    return 'type=ime visible=' + str(shown and not key_events).lower()
                self.fail(args)

            with patch.object(probe, 'shell', shell), patch.object(probe, 'await_activity') as visit, \
                    patch('time.sleep'):
                probe.chat_back()
                self.assertEqual(key_events, ['KEYCODE_BACK'] * (1 + int(shown)))
                visit.assert_called_once_with('VoiceActivity')

    def test_crash_identity(self):
        match, app = probe.is_preview_crash, probe.PACKAGE
        self.assertTrue(match('Process: ' + app + ':speech, PID: 17', '', '23'))
        self.assertTrue(match('>>> ' + app + ' <<<', '', '23'))
        self.assertTrue(match('AndroidRuntime( 23): FATAL EXCEPTION', '', '23'))
        self.assertTrue(match('', 'am_crash: [0,22,' + app + ':video,1]', '23'))
        self.assertFalse(match('Process: ' + app + 'other, PID: 22', '', '23'))
        self.assertFalse(match('AndroidRuntime( 27): FATAL EXCEPTION', '', '23'))


if __name__ == '__main__':
    unittest.main()
