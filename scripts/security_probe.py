"""Use the same verified storage libraries in the isolated emulator probes."""
import json
from pathlib import Path
import zipfile
from pinned_download import fetch, matches

ROOT = Path(__file__).resolve().parents[1]
ARTIFACTS = json.loads((ROOT / 'security-runtime.lock.json').read_text())['artifacts']


def storage_jars():
    result = []
    for artifact in ARTIFACTS:
        for item in artifact['files']:
            path = ROOT / item['path']
            if path.suffix == '.jar':
                if not matches(path, item['sha256'], item['bytes']):
                    raise RuntimeError('Run scripts/prepare-security.py first')
                result.append(path)
    return result


def emulator_sqlcipher():
    entry = next(a for a in ARTIFACTS if '/sqlcipher-android/' in a['url'])
    target = ROOT / '.cache/security' / entry['url'].rsplit('/', 1)[-1]
    with zipfile.ZipFile(fetch(entry['url'], target, entry['sha256'])) as aar:
        return aar.read('jni/x86_64/libsqlcipher.so')
