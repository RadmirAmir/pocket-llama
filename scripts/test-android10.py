#!/usr/bin/env python3
"""Exercise the actual app and SQLCipher at minSdk on an empty Android 10 emulator.

This x86_64 test package has no model weights, inference libraries or publisher keys.
The separate ARM64 preview installation remains the release test.
"""
import importlib.util
import json
import os
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZIP_DEFLATED

import chat_window_probe
from app_assets import STATIC
from emulator_probe import ROOT, ANDROID, TOOLS, sign
from security_probe import emulator_sqlcipher

PACKAGE = 'dev.pocketllama.test.minapi'
SDK_BUILD = runpy.run_path(str(ROOT / 'scripts/build-apk.py'))


def build(folder, jars, library, tools=TOOLS, android=ANDROID):
    config = json.loads((ROOT / 'distribution/release.json').read_bytes())
    SDK_BUILD['compile_app'](folder, PACKAGE, config, Path(os.environ['JAVA_HOME']), tools, android, jars)
    apk = folder / 'resources.ap_'
    assets = ROOT / 'app/src/main/assets'
    with ZipFile(apk, 'a', compression=ZIP_DEFLATED) as z:
        for dex in sorted((folder / 'dex').glob('*.dex')):
            z.write(dex, dex.name)
        z.writestr('lib/x86_64/libsqlcipher.so', library)
        for name in sorted(STATIC | {'speech/manifest.json', 'ocr/manifest.json', 'diarization/manifest.json'}):
            z.write(assets / name, 'assets/' + name)
        z.write(ROOT / 'pokka.lock.json', 'assets/pokka/manifest.json')
        z.writestr('assets/distribution.json', json.dumps({'channel': 'community', 'suryaEnabled': False}))
    return apk


def main():
    spec = importlib.util.spec_from_file_location('pin', ROOT / 'scripts/test-preview-pin.py')
    pin = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(pin)
    if (pin.shell('getprop', 'ro.build.version.sdk') != '29'
            or pin.shell('getprop', 'ro.product.cpu.abi') != 'x86_64'
            or not any(pin.shell('getprop', p) == '1' for p in ('ro.kernel.qemu', 'ro.boot.qemu'))):
        raise SystemExit('Requires a disposable x86_64 Android 10 emulator')
    pin.PACKAGE = PACKAGE
    with TemporaryDirectory() as temp:
        folder = Path(temp)
        unsigned = build(folder, SDK_BUILD['runtime_jars'](ROOT), emulator_sqlcipher())
        pin.APK = sign(folder, unsigned)
        try:
            pid, code = pin.first_launch()
            pin.open_reader_and_back()
            pin.chat()
            pin.assert_healthy(pid)
            pin.shell('am', 'force-stop', PACKAGE)
            pin.launch('LockActivity')
            pin.enter(code)
            pin.await_activity('VoiceActivity')
            pin.open_reader_and_back()
            with chat_window_probe.session(pin.shell) as observer:
                pin.tap(observer.locate('nav'))
                pin.await_activity('ChatActivity')
                pin.await_chat_window()
                pin.chat_editor('chat42x', observer)
                pin.chat_back()
            print('PASS API 29 saved draft after process death and PIN entry', flush=True)
            pin.assert_healthy(pin.shell('pidof', PACKAGE))
            print('PASS API 29 launcher, PIN, WebView, legacy Back and encrypted cold reopen', flush=True)
        except Exception:
            pin.diagnostics()
            raise


if __name__ == '__main__':
    main()
