"""Offline fixtures for build-only dependencies. Never contact an artifact service."""
import contextlib
import hashlib
import json
import runpy
from zipfile import ZipFile
import io
from pathlib import Path
import sys
import tempfile
import unittest
import urllib.error
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import pinned_download as downloads


class Response(io.BytesIO):
    def geturl(self):
        return 'https://example.test/archive'


class PinTests(unittest.TestCase):
    payload = b'synthetic archive'
    url = downloads.CENTRAL + 'group/artifact/version/test.aar'

    def setUp(self):
        self.work = tempfile.TemporaryDirectory()
        self.addCleanup(self.work.cleanup)
        self.dest = Path(self.work.name) / 'verified.aar'
        self.digest = hashlib.sha256(self.payload).hexdigest()
        pause = patch('pinned_download.time.sleep')
        network = patch('pinned_download.urllib.request.urlopen')
        self.pause = pause.start()
        self.open = network.start()
        self.addCleanup(pause.stop)
        self.addCleanup(network.stop)

    def fetch(self, url=None):
        return downloads.fetch(url or self.url, self.dest, self.digest, len(self.payload))

    def test_429_then_same_pinned_bytes(self):
        self.open.side_effect = [
            urllib.error.HTTPError(self.url, 429, "slow down", {}, None),
            urllib.error.HTTPError(self.url, 503, "busy", {}, None),
            Response(self.payload)]
        self.assertEqual(self.fetch().read_bytes(), self.payload)
        self.assertEqual(self.open.call_count, 3)
        self.assertEqual(self.pause.call_count, 2)
        self.assertIn("repo1.maven.org", self.open.call_args_list[1].args[0])
        self.assertIn("storage-download.googleapis.com", self.open.call_args_list[2].args[0])
        self.assertEqual(self.fetch(), self.dest)
        self.assertEqual(self.open.call_count, 3, "do not fetch a verified cache hit")

    def test_same_size_corruption_is_discarded(self):
        self.dest.write_bytes(b'x' * len(self.payload))
        self.open.return_value = Response(self.payload)
        self.assertEqual(self.fetch().read_bytes(), self.payload)
        self.assertEqual(self.open.call_count, 1)

    def test_previous_file_preserved_on_mismatch(self):
        self.dest.write_bytes(b'old')
        for data in [self.payload.upper(), self.payload + b'!']:
            self.open.return_value = Response(data)
            with self.assertRaises(ValueError):
                self.fetch()
            self.assertEqual(self.dest.read_bytes(), b'old')
            self.assertEqual(list(self.dest.parent.glob("*.part")), [])

    def test_aborted_download_retry_is_bounded(self):
        self.open.side_effect = [Response(b'short') for _ in range(4)]
        with self.assertRaises(downloads.http.client.IncompleteRead):
            self.fetch()
        self.assertEqual(len(self.open.call_args_list), 4)
        self.assertFalse(list(self.dest.parent.iterdir()))

    def test_non_central_origin_never_rewritten(self):
        url = 'https://example.test/model?revision=0'
        self.open.side_effect = [TimeoutError(), Response(self.payload)]
        self.assertEqual(self.fetch(url), self.dest)
        self.assertTrue(all(c.args[0] == url for c in self.open.call_args_list))

    def test_archive_streams_only_missing_components_and_checks_before_replace(self):
        root = self.dest.parent
        first = root / 'app/classes.jar'
        second = root / 'app/native/worker.so'
        first.parent.mkdir()
        first.write_bytes(self.payload)
        second.parent.mkdir()
        second.write_bytes(b'old')
        items = [{'path': path, 'sha256': self.digest, 'bytes': len(self.payload)}
                 for path in ('app/classes.jar', 'app/native/worker.so')]
        # A valid local component must not be read from the archive again.
        for data in (self.payload + b'!', self.payload.upper(), self.payload):
            with ZipFile(self.dest, 'w') as archive:
                archive.writestr('jni/arm64-v8a/worker.so', data)
            with patch.object(ZipFile, 'read', side_effect=AssertionError('whole-member allocation')):
                if data != self.payload:
                    with self.assertRaises(ValueError):
                        downloads.install_components(root, items, lambda: self.dest)
                    self.assertEqual(second.read_bytes(), b'old')
                    self.assertFalse(list(root.rglob('*.part')))
                else:
                    downloads.install_components(root, items, lambda: self.dest)
                    self.assertEqual(second.read_bytes(), data)
        self.dest.unlink()
        downloads.install_components(root, items, lambda: self.fail('unexpected cache miss'))

    def test_component_layouts_and_reject_unexpected_destination(self):
        root = self.dest.parent
        jar = root / 'runtime.jar'
        jar.write_bytes(self.payload)
        item = {'path': 'app/libs/tiny.jar', 'bytes': len(self.payload), 'sha256': self.digest}
        downloads.install_components(root, [item], lambda: jar)
        target = root / item['path']
        self.assertEqual(target.read_bytes(), self.payload)
        target.unlink()
        with ZipFile(self.dest, 'w') as archive:
            archive.writestr('embedded/jar', self.payload)
        downloads.install_components(root, [dict(item, entry='embedded/jar')], lambda: self.dest)
        self.assertEqual(target.read_bytes(), self.payload)
        with self.assertRaises(ValueError):
            downloads.install_components(root, [dict(item, path='../foreign.jar')], lambda: jar)
        self.open.assert_not_called()

    def test_surya_opt_in_uses_both_locked_sizes_and_checksums(self):
        script = Path(downloads.__file__).with_name('prepare-surya-weights.py')
        with patch('pinned_download.fetch') as fetch:
            main = runpy.run_path(str(script))['main']
            with patch.object(sys, 'argv', [str(script)]), self.assertRaises(SystemExit), \
                    contextlib.redirect_stderr(io.StringIO()):
                main()
            fetch.assert_not_called()
            with patch.object(sys, 'argv', [str(script), '--accept-model-license']):
                main()
            lock = json.loads((script.parents[1] / 'scanner-runtime.lock.json').read_bytes())['surya']
            self.assertEqual(fetch.call_count, len(lock['models']))
            for call, item in zip(fetch.call_args_list, lock['models']):
                url, target, digest, size = call.args
                self.assertTrue(url.endswith('/resolve/' + lock['revision'] + '/' + item['name']))
                self.assertEqual((target.name, digest, size), (item['name'], item['sha256'], item['bytes']))
        self.open.assert_not_called()

    def test_no_downgrade_or_permanent_retry(self):
        with self.assertRaises(ValueError):
            self.fetch('http://example.test/model')
        self.open.assert_not_called()
        self.open.side_effect = urllib.error.HTTPError(self.url, 403, "forbidden", {}, None)
        with self.assertRaises(urllib.error.HTTPError):
            self.fetch()
        self.assertEqual(self.open.call_count, 1)


if __name__ == '__main__':
    unittest.main()
