"""The read-only rollback check never joins fragments in the checkout."""
from hashlib import sha256
import json
from pathlib import Path
import runpy
import tempfile
import unittest
from zipfile import ZipFile

RECOVERY = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'scripts/check-release-recovery.py'))


def descriptor(name, data):
    return dict(name=name, bytes=len(data), sha256=sha256(data).hexdigest())


class RecoveryTests(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.original = Path(root.name)
        self.staged = self.original / 'scratch'
        self.staged.mkdir()
        self.plan = self.original / 'version.json'
        self.fragment = self.original / 'version.literal.bin'
        self.literal = descriptor(self.fragment.name, b'abcdef')
        self.names = ['version.literal.part00', 'version.literal.part01']
        self.plan.write_text(json.dumps(dict(literal=self.literal, literalParts=self.names)))
        (self.original / self.names[0]).write_bytes(b'abc')
        (self.original / self.names[1]).write_bytes(b'def')

    def test_staging_never_changes_originals(self):
        self.fragment.write_bytes(b'other locally joined data')
        _, file = RECOVERY['stage'](self.plan, self.staged)
        self.assertEqual(file.read_bytes(), self.plan.read_bytes())
        self.assertEqual((self.staged / self.fragment.name).read_bytes(), b'abcdef')
        self.assertEqual(self.fragment.read_bytes(), b'other locally joined data')

    def test_reordered_or_missing_fragments(self):
        self.plan.write_text(json.dumps(dict(literal=self.literal, literalParts=self.names[::-1])))
        with self.assertRaises(ValueError):
            RECOVERY['stage'](self.plan, self.staged)
        (self.original / self.names[1]).unlink()
        with self.assertRaises(ValueError):
            RECOVERY['stage'](self.plan, self.staged)

    def test_corrupt_same_length_fragment(self):
        # Early Nemotron records omitted the explicit fragment list.
        self.plan.write_text(json.dumps(dict(literal=self.literal)))
        (self.original / self.names[1]).write_bytes(b'deF')
        with self.assertRaisesRegex(ValueError, 'frozen version'):
            RECOVERY['stage'](self.plan, self.staged)
        self.assertFalse(self.fragment.exists())

    def test_model_apk_uses_only_expected_entry(self):
        apk = self.original / 'source.apk'
        with ZipFile(apk, 'w') as archive:
            archive.writestr(RECOVERY['MODEL'], b'abcdef')
            archive.writestr('unrelated', b'unneeded')
        extracted = RECOVERY['speaker_model'](apk, self.literal, self.staged)
        self.assertEqual(extracted.read_bytes(), b'abcdef')
        self.assertEqual(list(self.staged.iterdir()), [extracted])
        with self.assertRaises(ValueError):
            RECOVERY['speaker_model'](extracted, descriptor('model', b'abcXef'), self.staged)

    def test_foreign_predecessor_refused_before_running_tools(self):
        with self.assertRaisesRegex(ValueError, 'No checked-in'):
            RECOVERY['recover'](self.plan, self.original / 'no-sdk')


if __name__ == '__main__':
    unittest.main()
