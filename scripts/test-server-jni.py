#!/usr/bin/env python3
"""Execute the production Java/JNI entry point with a small host or Android server stub."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import uuid
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/dev/pocketllama'
CPP = ['-std=c++17', '-fPIC', '-shared', '-Wall', '-Wextra', '-Werror',
       ROOT / 'native/android_server_jni.cpp', ROOT / 'tests/JniServerStub.cpp']


def host(out, jdk):
    subprocess.run(['g++', *CPP, f'-I{jdk}/include', f'-I{jdk}/include/linux',
                    '-o', out / 'libpocket_vulkan.so'], check=True)
    subprocess.run([jdk / 'bin/javac', '-d', out, SRC / 'AndroidServerMain.java'], check=True)
    launcher = [jdk / 'bin/java', f'-Djava.library.path={out}', '-cp', out,
                'dev.pocketllama.AndroidServerMain']
    args = ['/app/lib/libllama_vulkan.so', '--model', '/private/model with spaces.gguf',
            '--api-key-file', '/proc/self/fd/0']

    def call(argv, parent):
        result = subprocess.run(launcher + argv, input='test-stdin-credential\n', text=True,
                                capture_output=True, timeout=20,
                                env=dict(os.environ, POCKET_LLAMA_PARENT_PID=str(parent)))
        assert 'test-stdin-credential' not in result.stdout + result.stderr, 'Credential was logged'
        return result

    result = call(args, os.getpid())
    assert result.returncode == 13, (result.returncode, result.stdout, result.stderr)
    assert 'JNI_SERVER_STUB_OK' in result.stdout and 'POCKET_LLAMA_PID=' in result.stdout
    assert 'Android ART/JNI runtime' in result.stderr
    rejected = call(['/invalid/libpocket_vulkan.so', *args], os.getpid())
    assert rejected.returncode == 70 and 'IllegalArgumentException' in rejected.stderr
    wrong_parent = call(args, 1)
    assert wrong_parent.returncode == 70 and 'Could not attach server lifetime' in wrong_parent.stderr
    assert 'JNI_SERVER_STUB_OK' not in wrong_parent.stdout
    print('PASS: production JNI argv, stdin, fixed library name, PID, exit and parent validation')


def android(out, jdk):
    from emulator_probe import ANDROID, SDK, TOOLS, adb, run
    if adb('shell', 'getprop', 'ro.product.cpu.abi') != 'x86_64' or not any(
            adb('shell', 'getprop', prop) == '1' for prop in ('ro.kernel.qemu', 'ro.boot.qemu')):
        raise SystemExit('Requires a disposable x86_64 Android emulator')
    clang = SDK / 'ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin/x86_64-linux-android29-clang++'
    lib = out / 'libpocket_vulkan.so'
    run(clang, *CPP, '-static-libstdc++', '-o', lib)
    classes = out / 'classes'
    classes.mkdir()
    run(jdk / 'bin/javac', '--release', '11', '-encoding', 'UTF-8', '-cp', ANDROID,
        '-d', classes, SRC / 'AndroidServerMain.java', SRC / 'core/AndroidServerCommand.java',
        ROOT / 'tests/ServerJniProbe.java')
    archive = out / 'probe.jar'
    run(TOOLS / 'd8', '--min-api', '29', '--lib', ANDROID, '--output', archive,
        *sorted(classes.rglob('*.class')))
    with zipfile.ZipFile(archive) as z:
        assert 'classes.dex' in z.namelist()
    remote = '/data/local/tmp/pocket-art-' + uuid.uuid4().hex
    run('adb', 'shell', 'mkdir', remote)
    try:
        run('adb', 'push', lib, archive, remote + '/')
        # Keep the fixture as immutable as the installed APK presented to ART.
        for source in (archive, lib):
            path = remote + '/' + source.name
            run('adb', 'shell', 'chmod', '444', path)
            actual = adb('shell', 'sha256sum', path).split()[0]
            if actual != hashlib.sha256(source.read_bytes()).hexdigest():
                raise RuntimeError('Incomplete Android test fixture: ' + source.name)
        result = subprocess.run(['adb', 'shell', 'env', 'CLASSPATH=' + remote + '/probe.jar',
                                 'app_process64', '/system/bin', 'ServerJniProbe', remote],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                timeout=45)
        if result.returncode or 'PASS ART_PARENT_CHILD_JNI' not in result.stdout:
            raise RuntimeError(f'ART probe exit {result.returncode}\n{result.stdout[-2400:]}')
        print('PASS: Android parent launched the packaged ART child, JNI and synthetic server')
    finally:
        run('adb', 'shell', 'rm', '-f', remote + '/probe.jar', remote + '/' + lib.name)
        run('adb', 'shell', 'rmdir', remote)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, required=True)
    parser.add_argument('--android', action='store_true')
    args = parser.parse_args()
    with TemporaryDirectory(prefix='pocket-art-') as tmp:
        (android if args.android else host)(Path(tmp), args.jdk)
