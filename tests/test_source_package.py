"""Exercise both archives without personal inputs or a signing identity."""
from hashlib import sha256
import json
from pathlib import Path
import runpy
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
EXPORT = runpy.run_path(str(ROOT / 'scripts/export-public-source.py'))
PACKAGE = runpy.run_path(str(ROOT / 'scripts/package-release.py'))


def fixture(root, name, data=b'source'):
    path = root / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return path


class SourcePackageTests(unittest.TestCase):
    def setUp(self):
        temporary = TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()

    def names(self):
        return {rel.as_posix() for _, rel in EXPORT['selected'](self.root)}

    def test_only_reviewed_media_and_code(self):
        expected = {'scripts/run.py', 'scripts/tinyasr_assets.py', 'native/tinyasr/main.rs',
                    'native/tinyasr/build.py', 'native/tinyasr/smoke.py', 'native/tinyasr/README.md',
                    'native/tinyasr/tinyasr.lock.json', 'notices/TinyASR.txt', 'app/src/main/assets/search/server.py',
                    'distribution/personal/video/personal.py',
                    'app/src/main/assets/voice-profile.js', 'app/src/main/assets/fonts/Manrope.ttf',
                    'app/src/main/assets/ocr/standard.yml',
                    'app/src/main/assets/streaming/manifest.json',
                    'app/src/main/assets/model-catalog/bundled-key.txt',
                    'zonos.lock.json', 'zonos_pack/build.gradle.kts',
                    'docs/media/chat-en.png', 'tests/fixtures/video-tone.m4a', 'tests/fixtures/scan-page.jpg',
                    'tests/bench/Bench.java', 'AGENTS.md', 'pokka.lock.json', 'gradle/wrapper/gradle-wrapper.jar'}
        for name in expected | {'native/tinyasr/cli.exe', 'native/tinyasr/debug.py', 'tests/fixtures/speech.m4a', 'app/src/main/assets/search/settings.json',
                                'docs/media/draft.png', 'docs/internal/personal.md', 'app/src/main/assets/debug.js',
                                'app/src/main/assets/speech/voice.wav', 'tests/notes.db', 'tests/export.csv',
                                'scripts/credential.pem', 'scripts/.env', 'docs/recording.pka', 'tests/cache.gguf',
                                'tests/incomplete.part', 'tests/report.pdf', 'tests/model.safetensors',
                                'scripts/build/extracted.py', 'app/libs/private.jar', '.github/.hidden/token.yml',
                                'app/src/main/assets/video/runtime-id.txt', 'speech_pack/src/main/assets/index.json'}:
            fixture(self.root, name)
        self.assertEqual(self.names(), expected)

    def test_checkout_skips_untracked_documents_and_fails_closed(self):
        fixture(self.root, '.git/index')
        fixture(self.root, 'docs/RELEASE.md')
        fixture(self.root, 'docs/private.md')
        with patch.object(subprocess, 'check_output', return_value=b'docs/RELEASE.md\0'):
            self.assertEqual(self.names(), {'docs/RELEASE.md'})
        with patch.object(subprocess, 'check_output', side_effect=OSError('git unavailable')):
            with self.assertRaises(OSError):
                self.names()

    def test_private_marker_and_private_runtime_paths(self):
        marker = b'  -----BEGIN ' + b'OPENSSH PRIVATE KEY-----'
        fixture(self.root, 'scripts/documentation.py', marker)
        with self.assertRaises(SystemExit):
            self.names()
        for name in ('app/libs/ocr.jar', 'app/src/main/jniLibs/arm64-v8a/libllama_cpu.so',
                     'app/src/main/assets/diarization/nemotron.gguf', 'docs/internal/build.md',
                     'app/src/main/assets/video/yt-dlp', 'app/libs/identity.JKS',
                     'app/libs/saved.m4a', 'app/libs/model.part', 'docs/internal/archive.p12'):
            fixture(self.root, name)
        self.assertEqual(set(PACKAGE['runtime_files'](self.root)), {
            'app/libs/ocr.jar', 'app/src/main/jniLibs/arm64-v8a/libllama_cpu.so',
            'app/src/main/assets/diarization/nemotron.gguf', 'docs/internal/build.md',
            'app/src/main/assets/video/yt-dlp'})
        fixture(self.root, 'docs/internal/key.md', marker)
        with self.assertRaises(SystemExit):
            PACKAGE['runtime_files'](self.root)

    def test_public_signature_is_separate_from_legacy_copy_plans(self):
        files = {rel.as_posix(): path for path, rel in EXPORT['selected']()}
        record = json.loads(files['distribution/signatures/4.0.0.json'].read_bytes())
        self.assertEqual(record['version'], '4.0.0')
        self.assertEqual(set(record['text']), {'APKSigningBlockOffset', 'MANIFEST.MF', 'POCKET-C.SF'})
        self.assertEqual(set(record['base64']), {'APKSigningBlock', 'POCKET-C.RSA'})
        self.assertEqual(record['signedSha256'],
                         'aa0ffe1647be65f97437cc7086e8a4c6da66c2179052141610edffa25831e701')
        for image in ['cover-ru.svg', 'cover-en.svg', 'download-4.svg']:
            self.assertIn('docs/media/' + image, files)

    def test_rollback_evidence_and_literal_bytes(self):
        # The source archive must retain every frozen plan, including split payloads.
        files = {rel.as_posix(): path for path, rel in EXPORT['selected']()}
        prefix = 'distribution/release-candidates/'
        self.assertIn(prefix + '0.13.4.json', files)
        for name, path in files.items():
            if not name.startswith(prefix) or not name.endswith('.json'):
                continue
            with self.subTest(name=name):
                plan = json.loads(path.read_bytes())
                literal = plan['literal']
                whole = prefix + literal['name']
                parts = sorted(p for p in files if p.startswith(whole.removesuffix('bin') + 'part'))
                payload = b''.join(files[p].read_bytes() for p in parts or [whole])
                self.assertEqual(len(payload), literal['bytes'])
                self.assertEqual(sha256(payload).hexdigest(), literal['sha256'])
                total = 0
                for op, offset, length in plan['operations']:
                    limit = plan[{'data': 'literal', 'copy': 'baseline', 'model': 'model'}[op]]['bytes']
                    self.assertGreaterEqual(offset, 0)
                    self.assertGreater(length, 0)
                    self.assertLessEqual(offset + length, limit)
                    total += length
                self.assertEqual(total, plan['candidate']['bytes'])
        stable = json.loads(files[prefix + '0.13.4.json'].read_bytes())
        self.assertEqual(stable['sourceCommit'], '4147f62200698d31207919173a6558f95af4941e')
        self.assertEqual(stable['candidate']['sha256'],
                         '06a5b7af6b851b4dc68dd788af4ca47ae85374ac1f53ab856d92074ec3664374')

    def test_archived_files_and_checksum_names(self):
        version = json.loads((ROOT / 'distribution/release.json').read_bytes())['versionName']
        apk = fixture(self.root, f'PocketLlama-{version}-community-arm64.apk', b'fixture')
        subprocess.run([sys.executable, str(ROOT / 'scripts/package-release.py'),
                        '--output', str(self.root)], check=True, capture_output=True)
        checksums = self.root / f'SHA256SUMS-{version}.txt'
        listed = {name: checksum for checksum, name in
                  (line.split('  ') for line in checksums.read_text().splitlines())}
        self.assertIn(apk.name, listed)
        self.assertFalse(any('maintainer' in name for name in listed))
        for name, checksum in listed.items():
            self.assertEqual(checksum, sha256((self.root / name).read_bytes()).hexdigest())
        with ZipFile(self.root / f'PocketLlama-{version}-github-source.zip') as z:
            remaining = set(z.namelist())
            for source, path in EXPORT['selected']():
                member = 'pocket-llama/' + path.as_posix()
                remaining.remove(member)
                self.assertEqual(z.read(member), source.read_bytes(), member)
            self.assertFalse(remaining)


if __name__ == '__main__':
    unittest.main()
