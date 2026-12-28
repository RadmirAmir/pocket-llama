"""Play interpreter packaging, ELF dependency closure and a host download."""
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import io
from pathlib import Path
import shutil
import ssl
import struct
import subprocess
import sys
import tempfile
import threading
import unittest
from unittest import mock
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
import arm64_pages
import play_python as play
import play_profile
import video_bundle

VIDEO = ROOT / play.VIDEO
SEARCH = VIDEO.parent / 'search/python.zip'
INTERPRETER = ROOT / 'app/src/main/jniLibs/arm64-v8a/libpython.so'


def needed(data):
    """ELF64 little-endian SHT_DYNAMIC / linked string table, no host readelf required."""
    offset = struct.unpack_from('<Q', data, 40)[0]
    step, count = struct.unpack_from('<HH', data, 58)
    sections = [struct.unpack_from('<IIQQQQIIQQ', data, offset + step * i) for i in range(count)]
    dynamic, = [section for section in sections if section[1] == 6]
    strings = sections[dynamic[6]][4]
    for tag, value in struct.iter_unpack('<qQ', data[dynamic[4]:dynamic[4] + dynamic[5]]):
        if tag == 1:  # DT_NEEDED
            start = strings + value
            yield data[start:data.index(b'\0', start)].decode('ascii')


class FilterTests(unittest.TestCase):
    def test_direct_video_adapter_required_and_verified(self):
        name = 'video/personal.py'
        self.assertIn(name, play_profile.TOOLS)
        self.assertEqual(play_profile.ADAPTERS[name], 'distribution/personal/video/personal.py')
        for prefix in ('', 'base/'):
            for bad in ('missing', 'stale'):
                with self.subTest(prefix=prefix, bad=bad):
                    package = io.BytesIO()
                    with ZipFile(package, 'w') as archive:
                        for asset, rel in play_profile.ADAPTERS.items():
                            target = prefix + 'assets/' + asset
                            if asset == name:
                                if bad == 'stale':
                                    archive.writestr(target, b'# stale adapter')
                            else:
                                archive.write(ROOT / rel, target)
                    with ZipFile(package, 'r') as archive:
                        with self.assertRaisesRegex((KeyError, ValueError), 'video/personal.py'):
                            play_profile.verify_tools(ROOT, archive, prefix)

    def test_exclusions_and_noninteractive_imports(self):
        for name in ('libreadline.so.8', 'libhistory.so', 'libgdbm.so', 'libgdbm_compat.so',
                     'quickjs/libquickjs.a', 'python3.12/site-packages/mutagen/__init__.py',
                     'python3.12/dbm/gnu.py', 'python3.12/dbm/ndbm.py'):
            self.assertFalse(play._keep('usr/lib/' + name), name)
        for module in ('readline', '_gdbm', '_dbm', '_curses', '_curses_panel', '_crypt'):
            self.assertFalse(play._keep(f'usr/lib/python3.12/lib-dynload/{module}.cpython-312.so'))
        for name in ('encodings/__init__.py', 'ssl.py', 'sqlite3/__init__.py',
                     'site-packages/Cryptodome/Cipher/AES.py'):
            self.assertTrue(play._keep('usr/lib/python3.12/' + name))

    def test_unreviewed_input_and_trust_store_fail_before_using_cache(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            video = root / play.VIDEO
            video.mkdir(parents=True)
            (video / 'python.zip').write_bytes(b'unreviewed')
            (video / 'yt-dlp').write_bytes(b'unreviewed')
            with self.assertRaisesRegex(ValueError, 'runtime input'):
                play.prepare(root)
            (video.parent / 'search').mkdir()
            with ZipFile(video.parent / 'search/python.zip', 'w') as archive:
                archive.writestr('certifi/cacert.pem', b'unreviewed')
            pin = hashlib.sha256(b'unreviewed').hexdigest()
            with mock.patch.multiple(play, SOURCE_SHA256={pin}, TOOL_SHA256=pin):
                with self.assertRaisesRegex(ValueError, 'certifi'):
                    play.prepare(root)


@unittest.skipUnless(all(p.is_file() for p in (VIDEO / 'python.zip', VIDEO / 'yt-dlp',
                                               SEARCH, INTERPRETER)), 'prepare video and search inputs')
class RealPlayPythonTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.directory = play.prepare(ROOT)
        cls.archive = cls.directory / 'python.zip'

    def test_rebuild_and_validate_apk_and_aab_inventory(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for source in (VIDEO / 'python.zip', VIDEO / 'yt-dlp', SEARCH):
                copy = root / source.relative_to(ROOT)
                copy.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(source, copy)
            cache = root / '.cache/play-python'
            cache.mkdir(parents=True)
            (cache / 'python.zip').write_bytes(b'corrupt')
            (cache / 'runtime-id.txt').write_bytes(b'stale')
            files = play.inventory(root)
            self.assertEqual((cache / 'python.zip').read_bytes(), self.archive.read_bytes())
            self.assertEqual((cache / 'runtime-id.txt').read_bytes(), play.STAMP)
            self.assertNotEqual(play.STAMP, video_bundle.runtime_id(ROOT))
            for prefix in ('', 'base/'):
                package = io.BytesIO()
                with ZipFile(package, 'w') as archive:
                    for item in files:
                        archive.write(cache / Path(item['path']).name,
                                      prefix + item['path'].removeprefix('app/src/main/'))
                with ZipFile(package) as archive:
                    self.assertEqual(video_bundle.validate_archive(archive, files, prefix), 2)

    def test_full_elf_closure_and_root_bundle(self):
        system = {'libm.so', 'libdl.so', 'libc.so'}
        libraries = set()
        deps = set()
        with ZipFile(self.archive) as archive, ZipFile(SEARCH) as search:
            names = archive.namelist()
            self.assertEqual(len(set(names)), len(names))
            self.assertEqual(len(names), 710)
            certs = archive.read(play.CA_PATH)
            self.assertEqual(certs, search.read('certifi/cacert.pem'))
            context = ssl.create_default_context(cadata=certs.decode('ascii'))
            self.assertEqual(context.cert_store_stats()['x509'], 121)
            binaries = []
            with ZipFile(VIDEO / 'python.zip') as original:
                for name in names:
                    data = archive.read(name)
                    if name != play.CA_PATH:
                        self.assertEqual(data, original.read(name), name)
                    if data.startswith(b'\x7fELF'):
                        binaries.append((name, data))
            self.assertEqual(len(binaries), 108)
            for name, data in binaries:
                if name.count('/') == 2:
                    libraries.add(Path(name).name)
            self.assertEqual(libraries, play.LIBRARIES)
            binaries += [(name, search.read(name)) for name in search.namelist() if name.endswith('.so')]
            binaries.append((INTERPRETER.name, INTERPRETER.read_bytes()))
            for name, data in binaries:
                arm64_pages.check_elf(io.BytesIO(data), name)
                required = set(needed(data))
                self.assertFalse(required - libraries - system, (name, required))
                deps.update(required)
            self.assertEqual(deps - system, libraries)

    @unittest.skipUnless(sys.version_info[:2] == (3, 12), 'test bundled stdlib on matching CPython')
    def test_play_launcher_imports_with_filtered_standard_library(self):
        script = """
import runpy, sys
for module in ('readline', 'mutagen', 'curses', '_curses', '_gdbm', '_dbm', '_crypt'):
    sys.modules[module] = None
sys.path[:0] = sys.argv[1:3]
launcher = runpy.run_path(sys.argv[3])
assert 'python.zip' in sys.modules['ipaddress'].__file__
with launcher['transport']():
    parts = launcher['manifest']('#EXTM3U\\n#EXTINF:3,\\nclip.ts\\n#EXT-X-ENDLIST\\n',
                                 'https://media.example.org/clip.m3u8')
    assert parts == (None, ['https://media.example.org/clip.ts'], 3)
"""
        subprocess.run([sys.executable, '-I', '-S', '-B', '-c', script,
                        self.archive / 'usr/lib/python3.12', VIDEO / 'yt-dlp',
                        ROOT / 'distribution/play/video/launcher.py'], check=True, timeout=30)

    @unittest.skipUnless(sys.version_info[:2] == (3, 12), 'test bundled stdlib on matching CPython')
    def test_play_direct_extractor_offline(self):
        # Load the actual adapters under the filtered Play standard library.
        # Initialising the extractor must not request a video or use remote JS.
        script = """
import sys, os, runpy
for module in ('readline', 'mutagen', 'curses', '_curses', '_gdbm', '_dbm', '_crypt'):
    sys.modules[module] = None
os.environ['YTDLP_NO_PLUGINS'] = '1'
sys.path[:0] = sys.argv[1:4]
adapter = runpy.run_path(sys.argv[4])
from yt_dlp import YoutubeDL
from yt_dlp.extractor.youtube import YoutubeIE
url = 'https://www.youtube.com/watch?v=aBc-3_dE456'
assert adapter['WATCH'].fullmatch(url)
assert 'python.zip' in sys.modules['ipaddress'].__file__
with YoutubeDL(dict(quiet=True, cachedir=False, js_runtimes={}, remote_components=[]), auto_init=False) as client:
    client.add_info_extractor(YoutubeIE())
    assert client.get_info_extractor('Youtube').suitable(url)
"""
        subprocess.run([sys.executable, '-I', '-S', '-B', '-c', script,
                        self.archive / 'usr/lib/python3.12', VIDEO / 'yt-dlp',
                        ROOT / 'distribution/play/video', ROOT / 'distribution/personal/video/personal.py'],
                       check=True, timeout=30)

    def test_real_yt_dlp_without_optional_modules(self):
        fixture = (ROOT / 'tests/fixtures/video-tone.m4a').read_bytes()

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(200)
                self.send_header('Content-Type', 'audio/mp4')
                self.send_header('Content-Length', str(len(fixture)))
                self.end_headers()
                self.wfile.write(fixture)

            def log_message(self, *args):
                pass

        with ThreadingHTTPServer(('127.0.0.1', 0), Handler) as server, tempfile.TemporaryDirectory() as temp:
            threading.Thread(target=server.serve_forever, daemon=True).start()
            url = f'http://127.0.0.1:{server.server_port}/video-tone.m4a'
            output = Path(temp) / 'out.m4a'
            # Disable host packages, config, plugins and proxy. Use the actual zipapp.
            script = """
import runpy, sys
for module in ('readline', 'mutagen', 'curses', '_curses', '_gdbm', '_dbm', '_crypt'):
    sys.modules[module] = None
sys.argv = sys.argv[1:]
runpy.run_path(sys.argv[0], run_name='__main__')
"""
            try:
                subprocess.run([sys.executable, '-I', '-S', '-B', '-c', script, VIDEO / 'yt-dlp',
                                '--ignore-config', '--no-plugin-dirs', '--no-cache-dir', '--no-update',
                                '--no-playlist', '--no-js-runtimes', '--proxy', '', '--quiet',
                                '--no-warnings', '--fixup', 'never', '--output', output, url],
                               check=True, cwd=temp, timeout=30)
                self.assertEqual(output.read_bytes(), fixture)
            finally:
                server.shutdown()


if __name__ == '__main__':
    unittest.main()
