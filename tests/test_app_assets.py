"""Static UI dependencies, exact archives and ELF compatibility without an NDK."""
from html.parser import HTMLParser
from io import BytesIO
from pathlib import Path
import re
import struct
import sys
import unittest
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))

from app_assets import WEB, STATIC, verify_static, _equal
from arm64_pages import check_elf


class Page(HTMLParser):
    def __init__(self):
        super().__init__()
        self.deps = set()

    def handle_starttag(self, tag, attributes):
        attrs = dict(attributes)
        if tag == 'script':
            self.deps.add(attrs['src'])
        if tag == 'link' and attrs.get('rel') == 'stylesheet':
            self.deps.add(attrs['href'])


class LocalUi(unittest.TestCase):
    def test_assets_agree_with_both_ends_of_webview(self):
        root = ROOT / 'app/src/main'
        dependencies = {'fonts/Manrope.ttf'}
        for name in ('studio.html', 'photos.html', 'chat.html', 'notes.html'):
            page = Page()
            page.feed((root / 'assets' / name).read_text(encoding='utf-8'))
            dependencies.update(page.deps)
            dependencies.add(name)
        self.assertEqual(WEB, dependencies)
        java = (root / 'java/dev/pocketllama/UiHost.java').read_text(encoding='utf-8')
        allow = java.split('ASSETS =', 1)[1].split(';', 1)[0]
        self.assertEqual(WEB, set(re.findall(r'"([^"]+)"', allow)))

    def test_only_text_may_differ_in_checkout_line_endings(self):
        with ZipFile(BytesIO(), 'w') as archive:
            archive.writestr('windows.js', b'a\r\nb\r\n')
            archive.writestr('linux.txt', b'a\nb\n')
            archive.writestr('font.ttf', b'a\nb\n')
            _equal(archive, 'windows.js', b'a\nb\n')
            _equal(archive, 'linux.txt', b'a\r\nb\r\n')
            for name, data in [('font.ttf', b'a\r\nb\r\n'), ('windows.js', b'a\rb\r'),
                               ('linux.txt', b'a\nB\n')]:
                with self.assertRaises(ValueError):
                    _equal(archive, name, data)

    def test_app_assets_in_apk_and_base_module(self):
        root = ROOT / 'app/src/main/assets'
        for prefix in ['', 'base/']:
            for bad in ['none', 'stale', 'extra']:
                buffer = BytesIO()
                with ZipFile(buffer, 'w') as archive:
                    for name in STATIC | {'video/launcher.py', 'search/server.py'}:
                        data = (root / name).read_bytes()
                        if bad == 'stale' and name == 'recording-player.js':
                            data = b'x' * len(data)
                        archive.writestr(prefix + 'assets/' + name, data)
                    for path in (ROOT / 'notices').glob('*.txt'):
                        archive.write(path, prefix + 'assets/notices/' + path.name)
                    archive.writestr(prefix + 'assets/distribution.json', '{}')
                    if bad == 'extra':
                        archive.writestr(prefix + 'assets/local-recording.wav', b'test')
                with self.subTest(prefix=prefix, bad=bad), ZipFile(buffer) as archive:
                    if bad == 'none':
                        verify_static(ROOT, archive, prefix)
                    else:
                        with self.assertRaises(ValueError):
                            verify_static(ROOT, archive, prefix)


def library(alignment=16384, machine=183, writable_end=16384, relro_end=16384):
    header = bytearray(64)
    header[:6] = b'\x7fELF\x02\x01'
    struct.pack_into('<HH', header, 16, 3, machine)
    struct.pack_into('<Q', header, 32, 64)
    struct.pack_into('<HH', header, 54, 56, 2)
    load = struct.pack('<IIQQQQQQ', 1, 6, 0, 0, 0, 512, writable_end, alignment)
    relro = struct.pack('<IIQQQQQQ', 0x6474e552, 4, 0, 0, 0, 512, relro_end, 1)
    return BytesIO(header + load + relro)


class Arm64(unittest.TestCase):
    def test_page_alignment(self):
        self.assertTrue(check_elf(library(), 'test'))
        self.assertTrue(check_elf(library(writable_end=8192, relro_end=8192), 'last'))
        self.assertTrue(check_elf(library(writable_end=20000), 'more'))
        self.assertFalse(check_elf(BytesIO(b'code'), 'module.py', required=False))
        for stream in (library(alignment=4096), library(machine=62),
                       library(relro_end=8192), BytesIO(b'\x7fELF')):
            with self.assertRaises(ValueError):
                check_elf(stream, 'test')


if __name__ == '__main__':
    unittest.main()
