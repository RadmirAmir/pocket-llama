#!/usr/bin/env python3
"""Run the actual speech and OCR adapters on an emulator or an attached ARM64 phone."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import urllib.request
import uuid
import wave
import zipfile

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets'
SRC = ROOT / 'app/src/main/java/dev/pocketllama'
SDK = Path(os.environ['ANDROID_HOME'])
TOOLS = SDK / 'build-tools/36.0.0'
ANDROID = SDK / 'platforms/android-36/android.jar'
SAMPLES = {
    'en': ('https://raw.githubusercontent.com/k2-fsa/sherpa/0643dfb4e1e9851bccf766bfd23d335283c6b6f4/docs/source/_static/onnx/riscv64/a-test.wav',
           '5ade5d07ee39c5375260e5804fb196f92dac7c2c6dcb34c509e31533d7f0a064'),
    'ru': ('https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28/resolve/963201ca6ea635f0c37efa8b1d1ab62f9b47cdb1/test_wavs/example.wav',
           'd8aaaa18a5098d7c6de0595ae7ac1e64cacd0d4022af3595213bdaf23be77e69'),
}


def fetch(url, sha, path):
    with urllib.request.urlopen(url, timeout=120) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != sha:
        raise ValueError('Unexpected test dependency: ' + path.name)
    path.write_bytes(data)


def run(*args):
    subprocess.run([str(a) for a in args], check=True, timeout=360)


def test(work):
    abi = subprocess.check_output(['adb', 'shell', 'getprop', 'ro.product.cpu.abi'], text=True).strip()
    if abi not in ('x86_64', 'arm64-v8a'):
        raise ValueError('Expected Android ARM64 or x86_64')
    # app_process has no application font initialization. Use a fixed image for OCR.
    page = Image.new('L', (1120, 720), 255)
    draw = ImageDraw.Draw(page)
    font = ImageFont.truetype(str(ASSETS / 'fonts/Manrope.ttf'), 44)
    rows = ['Москва 2026', 'Pocket notes', 'Привет мир', 'Hello world',
            'Бюджет 12500', 'Project 42', 'Русский текст', 'English text']
    for i, text in enumerate(rows):
        draw.text((64, 22 + i * 80), text, font=font, fill=0)
    (work / 'page.gray').write_bytes(page.tobytes())
    files = [work / 'page.gray']
    for lang, (url, sha) in SAMPLES.items():
        path = work / (lang + '.wav')
        fetch(url, sha, path)
        with wave.open(str(path)) as wav:
            assert (wav.getnchannels(), wav.getsampwidth(), wav.getframerate()) == (1, 2, 16000)
            pcm = work / (lang + '.pcm')
            pcm.write_bytes(wav.readframes(wav.getnframes()))
            files.append(pcm)

    ort = json.loads((ROOT / 'speech-runtime.lock.json').read_text())
    fetch(ort['source'], ort['aar_sha256'], work / 'ort.aar')
    jar = work / 'classes.jar'
    with zipfile.ZipFile(work / 'ort.aar') as archive:
        jar.write_bytes(archive.read('classes.jar'))
        for name in ('libonnxruntime.so', 'libonnxruntime4j_jni.so'):
            path = work / name
            path.write_bytes(archive.read('jni/' + abi + '/' + name))
            files.append(path)
    classes = work / 'classes'
    classes.mkdir()
    sources = [SRC / 'voice' / (n + '.java') for n in
               ['SpeechRecognizer', 'SignalFeatures', 'SpeakerClusters', 'GigaAmCtc', 'SpeechModels']]
    sources += [SRC / 'photo' / (n + '.java') for n in ['OcrEngine', 'OcrBatchPolicy', 'OcrRaster', 'OcrGeometry']]
    run('javac', '--release', '11', '-cp', os.pathsep.join(map(str, [ANDROID, jar])),
        '-d', classes, *sources, ROOT / 'tests/MobileInferenceTests.java')
    probe = work / 'inference.jar'
    run('java', '-cp', TOOLS / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '29',
        '--lib', ANDROID, '--output', probe, *sorted(classes.rglob('*.class')), jar)
    files.append(probe)
    for group in ('speech', 'ocr'):
        folder = ASSETS / group
        for item in json.loads((folder / 'manifest.json').read_text())['files']:
            path = folder / item['name']
            with path.open('rb') as f:
                assert hashlib.file_digest(f, 'sha256').hexdigest() == item['sha256']
            files.append(path)

    remote = '/data/local/tmp/pocket-inference-' + uuid.uuid4().hex
    run('adb', 'shell', 'mkdir', remote)
    try:
        run('adb', 'push', *files, remote + '/')
        run('adb', 'shell', 'chmod', '444', remote + '/inference.jar')
        # Match the application's isolated worker lifetimes.
        for task in ('speech', 'ocr'):
            print('Android inference:', task, flush=True)
            run('adb', 'shell', 'env', 'LD_LIBRARY_PATH=' + remote, 'CLASSPATH=' + remote + '/inference.jar',
                'app_process', '-Djava.library.path=' + remote, '/system/bin', 'dev.pocketllama.photo.MobileInferenceTests', remote, task)
    finally:
        run('adb', 'shell', 'rm', '-rf', remote)


if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as tmp:
        test(Path(tmp))
