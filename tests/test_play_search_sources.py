"""The Play export must identify the actual process and work without a build cache."""
import hashlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
import play_search_sources as sources


def packed(entries):
    stream = io.BytesIO()
    with ZipFile(stream, 'w') as out:
        for name, data in entries.items():
            out.writestr(name, data)
    return stream.getvalue()


class SearchSourceTests(unittest.TestCase):
    def test_reviewed_inventory_includes_complete_build_inputs(self):
        local, upstream = sources._inputs(ROOT)
        self.assertEqual(local[sources.SERVER], (ROOT / sources.PLAY_SERVER).read_bytes().replace(b'\r\n', b'\n'))
        self.assertIn(b'AGPL-3.0-or-later', local[sources.SERVER])
        self.assertIn(b'GNU AFFERO GENERAL PUBLIC LICENSE', local['notices/SearXNG-AGPL-3.0.txt'])
        self.assertIn(b'CC BY-SA 3.0', local['notices/Play-Search.txt'])
        self.assertIn('scripts/prepare-search.py', local)
        self.assertIn(sources.JAVA + 'search/WebSearch.java', local)
        self.assertEqual(len(upstream), 42)
        self.assertEqual({i['name'] for i in upstream.values() if i['kind'] != 'bdist_wheel'}, {
            'searxng-15b0c8e.tar.gz', 'libxml2-2.15.3.tar.xz', 'libxslt-1.1.45.tar.xz',
            'Python-3.12.11.tar.xz', 'msgspec-0.21.1.tar.gz', 'lxml-6.1.2.tar.gz',
            'markupsafe-3.0.4.tar.gz', 'pyyaml-6.0.3.tar.gz',
        })
        self.assertTrue(all(n.endswith('-none-any.whl') for n in upstream if n.endswith('.whl')))

    def test_deterministic_export_ignores_untracked_inputs_and_detects_tampering(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            cache = root / '.cache/search'
            cache.mkdir(parents=True)
            (cache / 'fixture.tar.gz').write_bytes(b'upstream')
            (cache / 'private').write_bytes(b'untracked')
            local = {sources.SERVER: b'adapter'}
            upstream = {'sources/fixture.tar.gz': {
                'name': 'fixture.tar.gz', 'url': 'https://example.invalid/fixture.tar.gz',
                'sha256': hashlib.sha256(b'upstream').hexdigest(), 'bytes': 8}}
            with patch.object(sources, '_inputs', return_value=(local, upstream)), \
                    patch('urllib.request.urlopen', side_effect=AssertionError('network used')):
                first = sources.build(root).read_bytes()
                self.assertEqual(sources.build(root).read_bytes(), first)
                (cache / 'fixture.tar.gz').unlink()
                sources.verify(root, io.BytesIO(first))
                for change in ({'sources/fixture.tar.gz': b'modified'}, {'private': b'untracked'},
                               {sources.SERVER: b'wrong'}):
                    bad = packed({**local, 'sources/fixture.tar.gz': b'upstream', **change})
                    with self.assertRaises(ValueError):
                        sources.verify(root, io.BytesIO(bad))

    def test_runtime_and_adapter_are_bound_to_export(self):
        local, _ = sources._inputs(ROOT)
        files = {'SOURCES.json': local['search-runtime.lock.json'],
                 'searx/LICENSE': local['notices/SearXNG-AGPL-3.0.txt'],
                 'lxml/etree.so': b'elf', 'msgspec/_core.so': b'elf'}
        with self.assertRaisesRegex(ValueError, 'reviewed Play sources'):
            sources._check_runtime(packed(files), local)
        files['extra.so'] = b'elf'
        with self.assertRaisesRegex(ValueError, 'Unexpected Play search runtime'):
            sources._check_runtime(packed(files), local)
        for base in ('', 'base/'):
            prefix = base + 'assets/'
            stale = {prefix + sources.ASSET: b'', prefix + 'search/server.py': b'wrong'}
            with ZipFile(io.BytesIO(packed(stale))) as archive, self.assertRaisesRegex(ValueError, 'adapter'):
                sources.validate_archive(archive, base)


if __name__ == '__main__':
    unittest.main()
