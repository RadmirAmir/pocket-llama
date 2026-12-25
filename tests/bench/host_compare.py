#!/usr/bin/env python3
"""Compare two trusted source trees on the same host. Never downloads jars or runs Gradle."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import statistics
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PROBES = HERE / 'mobile'
ASSETS = ROOT / 'app/src/main/assets'
STD = ('sse', 'upload', 'rag', 'pcm', 'resample', 'narration', 'export')
EXTRA = ('html', 'surya', 'gallery', 'ocr', 'speech')
VERSIONS = ('reference', 'current')
JVM = ['-XX:-UsePerfData', '-XX:ActiveProcessorCount=4', '-Xms256m', '-Xmx1024m',
       '-Dfile.encoding=UTF-8']
# Standalone Maven artifacts for tests only. No changes to the Android dependency locks.
ORT = 'e0ab4a1af57d2da09097202f2dfd691e390c82e81183314788ccde4cf7c3cc38'
AOSP = 'ead18e465e8a4c2b93a59d7d7a68c1830f3cd8f1b6bcdfd96f45d658ba979ce3'
JSOUP = 'f05496e255734759f0d4b5632da7b24f81313147c78c69e90ad045d096191344'


def verified(path, digest):
    if not path or not path.is_file():
        raise ValueError(f'Missing benchmark input {path}. See tests/bench/README.md')
    with path.open('rb') as src:
        if hashlib.file_digest(src, 'sha256').hexdigest() != digest:
            raise ValueError(f'Unexpected digest for {path.name}')
    return path.resolve()


def prepare(args, work):
    lock = json.loads((ROOT / 'distribution/test-deps.lock.json').read_text())
    args.json_jar = verified(args.json_jar, lock['json']['sha256'])
    if {'surya', 'html'}.intersection(args.cases):
        args.jsoup = verified(args.jsoup, JSOUP)
    if 'gallery' in args.cases:
        args.android_all = verified(args.android_all, AOSP)
        if not args.android_jar or not args.android_jar.is_file():
            raise ValueError('Point --android-jar to platforms/android-36/android.jar')
        (work / 'gallery').mkdir()
    if {'ocr', 'speech'}.intersection(args.cases):
        args.ort = verified(args.ort, ORT)
        for area in ('ocr', 'speech'):
            if area in args.cases:
                manifest = json.loads((ASSETS / area / 'manifest.json').read_text(encoding='utf8'))
                for item in manifest['files']:
                    verified(args.models / area / item['name'], item['sha256'])
        if 'ocr' in args.cases:
            if args.reference_ocr:
                original = json.loads((HERE / 'ocr-candidates.json').read_text(encoding='utf8'))['v5']
                actual = json.loads((args.reference / 'app/src/main/assets/ocr/manifest.json')
                                    .read_text(encoding='utf8'))
                if actual['files'] != original['files']:
                    raise ValueError('Reference is not the original v5 manifest')
                for item in original['files']:
                    verified(args.reference_ocr / item['name'], item['sha256'])
            sys.path.insert(0, str(ROOT / 'scripts'))
            from inference_fixture import write_ocr_page
            write_ocr_page(work / 'page.gray', ASSETS / 'fonts/Manrope.ttf')


def command(case, side, args, work):
    reference = side == 'reference'
    tree = args.reference if reference else ROOT
    src = tree / 'app/src/main/java/dev/pocketllama'
    output = work / side / case
    output.mkdir(parents=True)
    cp = [output, args.json_jar]
    runtime = 'java'
    files = [PROBES / 'Bench.java']
    inputs = []
    main = case.capitalize() + 'Bench'
    if case in ('ocr', 'speech'):
        cp.append(args.ort)
        runtime = args.java21
    if case in ('html', 'surya'):
        cp.append(args.jsoup)

    def include(*names):
        files.extend(src / (n + '.java') for n in names)

    if case in ('rag', 'upload', 'pcm', 'speech'):
        adapter = {'speech': 'Feature'}.get(case, case.capitalize())
        files.append(PROBES / side / (adapter + 'Probe.java'))
    if case == 'sse':
        include('core/SseReader')
    elif case == 'upload':
        include('ChatApi')
        files.extend(sorted((src / 'core').glob('*.java')))
    elif case == 'rag':
        include('rag/RagText')
        if not reference:
            include('rag/RagRanker', 'core/Digests')
    elif case == 'pcm':
        include('security/ChunkedFile', 'voice/PcmFile')
        inputs = [work / 'synthetic.pka']
    elif case == 'resample':
        include('voice/SincResampler')
    elif case == 'narration':
        include('tts/SpeechText')
        main = 'SpeechTextBench'
    elif case == 'export':
        include('photo/ScanPdf', 'photo/ScanXlsx')
        inputs = [ROOT / 'tests/fixtures/scan-page.jpg', ASSETS / 'fonts/Manrope.ttf',
                  output / 'table.xlsx']
    elif case == 'html':
        include('photo/SafeOcrHtml')
        main = 'TableBench'
    elif case == 'surya':
        include('photo/SuryaPageHtml', 'photo/SuryaOutputGuard', 'photo/SuryaProtocol',
                'photo/SafeOcrHtml')
    elif case == 'speech':
        include('voice/SpeechRecognizer', 'voice/SpeechModels', 'voice/SignalFeatures',
                'voice/GigaAmCtc', 'voice/SpeakerClusters')
        inputs = [args.models / 'speech']
    elif case == 'ocr':
        include('photo/OcrRaster', 'photo/OcrBatchPolicy', 'photo/OcrEngine', 'photo/OcrGeometry')
        if not reference:
            include('photo/OcrComponents')
        files.append(PROBES / 'OcrProbe.java')
        original = reference and args.reference_ocr
        inputs = [original or args.models / 'ocr', work / 'page.gray', 'rgm']
    elif case == 'gallery':
        include('photo/PhotoStore', 'photo/DocumentStore', 'photo/EncryptedFiles', 'photo/ScanGeometry')
        if not reference:
            include('photo/PageMetadata')
        files += [ROOT / 'tests/scanner-stubs/android/content/Context.java',
                  ROOT / 'tests/scanner-stubs/android/app/ActivityManager.java',
                  PROBES / 'gallery/PhotoKey.java']
        files.append(ROOT / 'tests/android-video/OcrEngine.java')
        cp = [output, args.android_jar]
        runtime = args.java21
        inputs = [work / 'gallery']
    else:
        raise ValueError(case)
    files.append(PROBES / (main + '.java'))
    subprocess.run(['javac', '--release', '11', '-encoding', 'UTF-8', '-proc:none', '-d', output,
                    '-cp', os.pathsep.join(map(str, cp)), *files], check=True, timeout=120)
    if case == 'gallery':
        # Android JSON and streaming reader on the JVM, alongside the synthetic Context.
        cp = [output, args.android_all]
    return [runtime, *JVM, '-Djava.io.tmpdir=' + str(output), '-cp', os.pathsep.join(map(str, cp)),
            main, *inputs]


def execute(cmd, case, side, work):
    result = subprocess.run(cmd, capture_output=True, timeout=900)
    if result.returncode:
        sys.stderr.write(result.stderr.decode('utf8', errors='replace')[-2000:])
        result.check_returncode()
    rows, evidence = {}, []
    for line in result.stdout.decode('utf8').splitlines():
        if line.startswith('{'):
            row = json.loads(line)
            if 'checksum' in row:
                evidence.append(row['checksum'])
            else:
                name = row.pop('name')
                if name in rows:
                    raise ValueError('Duplicate measurement ' + name)
                rows[name] = row
        elif line.startswith(('feature cases ', 'CAM++ vector cases ', 'GigaAM ')):
            evidence.append(line)
    if case == 'export':
        with zipfile.ZipFile(work / side / case / 'table.xlsx') as book:
            for name in sorted(book.namelist()):
                evidence.append(name + ' ' + hashlib.sha256(book.read(name)).hexdigest())
    extra = {'speech': 3, 'ocr': 2, 'export': 9}.get(case, 0)
    if not rows or len(evidence) != extra:
        raise ValueError(f'Incomplete evidence for {case}')
    return rows, evidence


def compare_html(commands):
    # Use complete JSON objects so key order is irrelevant. Never compare error text.
    def corpus(cmd):
        raw = subprocess.check_output([*cmd, '--corpus'], timeout=180)
        return [json.loads(line) for line in raw.splitlines()]

    before, after = (corpus(commands[s]) for s in VERSIONS)
    if len(before) != 5000 or len(after) != 5000:
        raise ValueError('Missing generated OCR fragments')
    for i, (a, b) in enumerate(zip(before, after)):
        if a != b:
            raise ValueError(f'Different HTML, text, tables or error in fragment {i}')
    return len(after)


def compare_forms(commands, work):
    """Report reading order and exact strings separately, outside all timers."""
    from inference_fixture import FORM, write_ocr_form

    images = []
    for degrees in range(-10, 11):
        image = work / f'form{degrees}.gray'
        write_ocr_form(image, ASSETS / 'fonts/Manrope.ttf', degrees)
        images.append(image)
    expected = [field for row in FORM for field in row]

    def compact(fields):
        return [s.replace(' ', '') for s in fields]

    pages = {}
    counts = {}
    for side, cmd in commands.items():
        raw = subprocess.check_output([*cmd[:-1], 'f', *images], stderr=subprocess.PIPE, timeout=360)
        rows = [json.loads(line) for line in raw.splitlines()]
        if len(rows) != len(images):
            raise ValueError('Missing form comparison on ' + side)
        pages[side] = rows
        counts[side] = {
            'exact': sum(page == expected for page in rows),
            'orderedIgnoringSpaces': sum(compact(page) == compact(expected) for page in rows),
        }
    identical = sum(sorted(old) == sorted(new) for old, new in zip(*pages.values()))
    print('OCR forms', counts, 'unchanged field sets', identical, file=sys.stderr)
    return {'degrees': list(range(-10, 11)), 'expected': expected, 'counts': counts,
            'unchangedFields': identical, 'pages': pages}


def compare(args, work):
    prepare(args, work)
    report = {'jvm': JVM, 'runs': args.trials, 'checks': {}, 'cases': {}}
    for case in args.cases:
        commands = {s: command(case, s, args, work) for s in VERSIONS}
        expected = None
        distinct = case == 'ocr' and args.reference_ocr
        fingerprints = {}
        for trial in range(args.trials):
            for side in (VERSIONS if trial % 2 == 0 else VERSIONS[::-1]):
                print(case, trial + 1, side, file=sys.stderr, flush=True)
                rows, evidence = execute(commands[side], case, side, work)
                check = {k: [v['sum'], v['batch'], v['repeats'], v['warmup']] for k, v in rows.items()}
                if distinct:
                    # Compare raw outputs across all repetitions of a given graph.
                    # Only the two neural predictions and the expanded row boxes
                    # may differ between models. OcrBench also checks each exact
                    # line (including spaces), row position and reading order.
                    changed = ('ocr-38-rows', 'ocr-8-SINGLE', 'ocr-8-BATCH')
                    raw = {k: check[k][0] for k in changed}
                    if fingerprints.setdefault(side, raw) != raw:
                        raise ValueError(f'Unstable OCR output for {side} in round {trial + 1}')
                    for k in changed:
                        check[k][0] = None
                    report['ocrModelFingerprints'] = fingerprints
                if expected is None:
                    expected = (check, evidence)
                    report['checks'][case] = evidence
                if expected != (check, evidence):
                    raise ValueError(f'Different outputs for {case} {side} in round {trial + 1}')
                for name, sample in rows.items():
                    entry = report['cases'].setdefault(name, {s: [] for s in VERSIONS})
                    entry[side].append(sample)
        if case == 'ocr' and args.ocr_forms:
            report['forms'] = compare_forms(commands, work)
        if case == 'html':
            report['htmlFragmentsMatched'] = compare_html(commands)
        if case == 'export':
            report['xlsxBytes'] = [(work / s / case / 'table.xlsx').stat().st_size for s in VERSIONS]
    for name, data in report['cases'].items():
        for side in VERSIONS:
            samples = data[side]
            if len(samples) != args.trials:
                raise ValueError(f'Unexpected sample count for {name} on {side}')
        data['medians'] = {k: [statistics.median(r[k] for r in data[s]) for s in VERSIONS]
                           for k in ('ns', 'bytes')}
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', type=Path, required=True, help='v0.16.1-preview.2 checkout')
    parser.add_argument('--cases', nargs='+', choices=STD + EXTRA, default=STD)
    parser.add_argument('--trials', type=int, default=3, help='pairs of fresh JVMs per case')
    parser.add_argument('--output', type=Path, help='new JSON report, including all samples')
    parser.add_argument('--json-jar', type=Path, default=ROOT / 'build/test-deps/json.jar')
    parser.add_argument('--jsoup', type=Path, default=ROOT / 'app/libs/jsoup-1.21.2.jar')
    parser.add_argument('--android-all', type=Path)
    parser.add_argument('--android-jar', type=Path)
    parser.add_argument('--ort', type=Path)
    parser.add_argument('--java21', default='java', help='Java 21 runner for gallery, speech, OCR')
    parser.add_argument('--models', type=Path, default=ASSETS, help='parent of speech/ and ocr/')
    parser.add_argument('--reference-ocr', type=Path, help='compare the pinned 0.16.1 OCR folder with current models')
    parser.add_argument('--ocr-forms', action='store_true', help='also measure skewed form reading order')
    args = parser.parse_args()
    if (args.ocr_forms or args.reference_ocr) and 'ocr' not in args.cases:
        parser.error('--ocr-forms and --reference-ocr require the ocr case')
    if 'ocr' in args.cases and not args.reference_ocr:
        parser.error('The ocr case requires --reference-ocr with the original v5 assets')
    if args.trials < 1 or len(set(args.cases)) != len(args.cases):
        parser.error('Choose unique cases and at least one trial')
    if args.output and args.output.exists():
        parser.error('Use a new output path')
    if not (args.reference / 'app/src/main/java/dev/pocketllama').is_dir():
        parser.error('Invalid reference tree')
    with tempfile.TemporaryDirectory(prefix='compare-pocket-') as tmp:
        report = compare(args, Path(tmp))
    if args.output:
        with args.output.open('x', encoding='utf8') as f:
            json.dump(report, f, indent=2)
            f.write('\n')
    print('name,reference_ns,current_ns,reference_thread_bytes,current_thread_bytes')
    for name, data in report['cases'].items():
        row = data['medians']
        print(name, *row['ns'], *row['bytes'], sep=',')


if __name__ == '__main__':
    main()
