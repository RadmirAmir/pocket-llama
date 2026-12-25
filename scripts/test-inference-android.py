#!/usr/bin/env python3
"""Run the actual speech and OCR adapters on an emulator or an attached ARM64 phone."""
import hashlib
import json
import os
import shutil
import struct
import time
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


def check_pokka(work, remote, abi):
    worker = (ROOT / 'build/pokka-test/pocket-tts' if abi == 'x86_64' else
              ROOT / 'app/src/main/jniLibs/arm64-v8a/libpocket_pokka.so')
    if not worker.is_file():
        raise ValueError('Build Pokka for the device ABI with scripts/build-pokka.sh')
    spec = json.loads((ROOT / 'pokka.lock.json').read_text())
    cache = ROOT / '.cache/pokka' / spec['revision']
    bundle = work / 'bundle'
    for item in spec['files']:
        source = cache / item['name']
        with source.open('rb') as f:
            assert hashlib.file_digest(f, 'sha256').hexdigest() == item['sha256']
        target = bundle / item['name']
        target.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(source, target)
    run('adb', 'push', bundle, remote + '/')
    run('adb', 'push', worker, remote + '/pocket-tts')
    run('adb', 'shell', 'chmod', '755', remote + '/pocket-tts')
    sentences = ['Сегодня в Москве отличная погода.', 'The weather in London is very nice today.']
    command = ['adb', 'shell', '-T', 'env', 'RAYON_NUM_THREADS=2',
               remote + '/pocket-tts', remote + '/bundle']
    for voice in ('f', 'm', 'mine'):
        data = json.dumps(dict(voice=voice, language='auto', chunks=sentences)).encode()
        options = []
        if voice == 'mine':
            # Synthetic reference only. No private recordings, real speakers or exported profiles.
            reference = ((work / 'ru-f.s16').read_bytes() * 10)[:240000]
            short = memoryview(reference).cast('h')
            narrow = b''.join(struct.pack('<h', short[i * 3 // 2]) for i in range(80000))
            for op, source in (('encode16', narrow), ('encode24', reference)):
                before = time.monotonic()
                profile = subprocess.check_output(command + [op], input=source, timeout=100)
                assert profile[:4] == b'PKV1' and len(profile) == 8 + 63 * 128
                assert struct.unpack_from('>I', profile, 4)[0] == 63
                print('PASS: Pokka Mimi', op, 'five seconds, profile bytes', len(profile),
                      'elapsed', round(time.monotonic()-before, 2), flush=True)
            minimum = subprocess.check_output(command + ['encode16'], input=narrow[:96000], timeout=100)
            assert minimum[:8] == b'PKV1' + struct.pack('>I', 38) and len(minimum) == 8 + 38 * 128
            # Reject out-of-range duration, silence, clipping and malformed templates without output.
            invalid = [('encode16', bytes(95998), 1),
                       ('encode16', narrow + bytes(1), 1),
                       ('encode16', bytes(160000), 2),
                       ('encode24', struct.pack('<hh', 32767, -32768) * 60000, 3),
                       ('personal', b'PKV1' + bytes(4) + data, 1),
                       ('personal', minimum[:-4] + struct.pack('<f', float('nan')) + data, 1)]
            for op, source, expected in invalid:
                bad = subprocess.run(command + [op], input=source, stdout=subprocess.PIPE, timeout=30)
                assert bad.returncode == expected and not bad.stdout, (op, bad.returncode)
            print('PASS: minimum three-second voice profile and six rejected inputs', flush=True)
            data = profile + data
            options = ['personal']
        start = time.monotonic()
        output = subprocess.check_output(command + options, input=data, timeout=150)
        pcm = [bytearray(), bytearray()]
        pos, packets, previous = 0, 0, 0
        while True:
            part, size = struct.unpack_from('>ii', output, pos)
            pos += 8
            if part == -1:
                assert size == 0 and pos == len(output)
                break
            assert previous <= part < 2 and 0 < size <= 16384 and size % 2 == 0
            pcm[part].extend(output[pos:pos+size])
            pos += size
            packets += 1
            previous = part
        assert packets > 5
        for lang, samples in zip(['ru', 'en'], pcm):
            assert 24000 < len(samples) < 48000 * 15
            assert max(abs(s) for s, in struct.iter_unpack('<h', samples)) > 500
            (work / f'{lang}-{voice}.s16').write_bytes(samples)
            run('adb', 'push', work / f'{lang}-{voice}.s16', remote + '/')
        print('PASS: Pokka Android CPU', voice, 'packets', packets, 'elapsed', round(time.monotonic()-start, 2))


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
    sources += [SRC / 'photo' / (n + '.java') for n in ['OcrEngine', 'OcrBatchPolicy', 'OcrRaster', 'OcrGeometry', 'OcrComponents']]
    run('javac', '--release', '11', '-cp', os.pathsep.join(map(str, [ANDROID, jar])),
        '-d', classes, *sources, ROOT / 'tests/MobileInferenceTests.java', ROOT / 'tests/VadParityTests.java')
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
        check_pokka(work, remote, abi)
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
