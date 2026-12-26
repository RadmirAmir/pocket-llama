#!/usr/bin/env python3
"""Build the Play search source export and verify it offline in APKs and bundles."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import io
import json
from pathlib import Path
import tempfile
from zipfile import ZipFile, ZipInfo

from pinned_download import digest, fetch

ROOT = Path(__file__).resolve().parents[1]
ASSET = 'search/search-source.zip'
OUTPUT = 'build/play-sources/search-source.zip'
PIN = 'distribution/play/search-sources.lock.json'
SERVER = 'app/src/main/assets/search/server.py'
PLAY_SERVER = 'distribution/play/search/server.py'
JAVA = 'app/src/main/java/dev/pocketllama/'
LOCAL = (
    'LICENSE', 'NOTICE', 'search-runtime.lock.json', 'video-runtime.lock.json', PIN, SERVER,
    'notices/Play-Search.txt', 'notices/SearXNG.txt', 'notices/SearXNG-AGPL-3.0.txt',
    'notices/CPython-LICENSE.txt', 'notices/VideoRuntime-GPL-3.0.txt', 'notices/Play-Python.txt',
    'notices/OpenSSL-LICENSE.txt', 'notices/SQLite.txt',
    'docs/PLAY-SEARCH-SOURCES.md',
    'scripts/prepare-search.py', 'scripts/prepare-search-host.py', 'scripts/search_bundle.py',
    'scripts/video_bundle.py', 'scripts/prepare-video.py', 'scripts/play_python.py',
    'scripts/pinned_download.py', 'scripts/play_search_sources.py',
    'scripts/test-play-search.py', 'tests/test_play_search.py', 'tests/test_play_search_sources.py',
) + tuple(JAVA + name + '.java' for name in (
    'search/SearchErrors', 'search/WebQuery', 'search/WebSearch', 'search/WebPrompt',
    'core/LoopbackHttp', 'core/RuntimeFiles', 'core/Digests', 'core/HttpConnections', 'core/PublicHost',
    'inference/NativeProcess', 'video/VideoRuntime',
))


def _inputs(root):
    """Use a fixed export list. No signing data, runtime caches or untracked files."""
    # Export the Play overlay at the location used by the standalone build
    # recipe. Never fall back to a different channel's server.
    local = {name: (root / (PLAY_SERVER if name == SERVER else name)).read_bytes().replace(b'\r\n', b'\n')
             for name in LOCAL}
    pins = json.loads(local[PIN])
    for name, sha in pins['sourceInputs'].items():
        if hashlib.sha256(local[name]).hexdigest() != sha:
            raise ValueError('Review changed Play search source: ' + name)
    video = json.loads(local['video-runtime.lock.json'])
    aar, = (i for i in video['artifacts'] if i['name'] == 'ytdl.aar')
    if aar['sha256'] != pins['androidPythonAarSha256']:
        raise ValueError('Changed Android Python build input')
    items = json.loads(local['search-runtime.lock.json'])['artifacts']
    upstream = {'sources/' + i['name']: i for i in items}
    if len(items) != len(upstream):
        raise ValueError('Duplicate Play search input')
    return local, upstream


def _verify(path, local, upstream):
    with ZipFile(path) as z:
        if sorted(z.namelist()) != sorted(local.keys() | upstream.keys()):
            raise ValueError('Unexpected, duplicate or missing Play search source')
        for name, data in local.items():
            if z.getinfo(name).file_size != len(data) or z.read(name) != data:
                raise ValueError('Stale Play search source: ' + name)
        for name, item in upstream.items():
            with z.open(name) as stream:
                if (z.getinfo(name).file_size != item['bytes'] or
                        hashlib.file_digest(stream, 'sha256').hexdigest() != item['sha256']):
                    raise ValueError('Incorrect Play search dependency: ' + name)


def verify(root, path):
    """Verify an exported ZIP against a clean checkout, without any build cache."""
    _verify(path, *_inputs(Path(root)))


def _check_runtime(data, local):
    # NDK binaries embed the builder's absolute paths. Check the complete
    # platform-independent package inventory separately from the ELF checks.
    with ZipFile(io.BytesIO(data)) as runtime:
        names = runtime.namelist()
        if (len(names) != len(set(names)) or
                {n for n in names if n.endswith('.so')} != {'msgspec/_core.so', 'lxml/etree.so'} or
                json.loads(runtime.read('SOURCES.json')) != json.loads(local['search-runtime.lock.json']) or
                runtime.read('searx/LICENSE') != local['notices/SearXNG-AGPL-3.0.txt']):
            raise ValueError('Unexpected Play search runtime or license')
        hashes = {n: hashlib.sha256(runtime.read(n)).hexdigest() for n in names if not n.endswith('.so')}
        sha = hashlib.sha256(json.dumps(hashes, sort_keys=True).encode('ascii')).hexdigest()
        if sha != json.loads(local[PIN])['runtimeNonNativeFilesSha256']:
            raise ValueError('Search packages differ from reviewed Play sources')


def validate_archive(archive, base='', root=ROOT):
    """Works with ZipFile and the merged install-time split inventory."""
    local, upstream = _inputs(Path(root))
    prefix = base + 'assets/'
    name = prefix + ASSET
    names = list(archive.namelist())
    if names.count(name) != 1:
        raise ValueError('Missing or duplicate Play search source ZIP')
    if archive.read(prefix + 'search/server.py').replace(b'\r\n', b'\n') != local[SERVER]:
        raise ValueError('Play search adapter differs from exported source')
    _check_runtime(archive.read(prefix + 'search/python.zip'), local)
    _verify(io.BytesIO(archive.read(name)), local, upstream)


def build(root=ROOT):
    """Reuse verified prepare-search downloads. Only release preparation may fetch."""
    root = Path(root)
    local, upstream = _inputs(root)
    target = root / OUTPUT
    target.parent.mkdir(parents=True, exist_ok=True)

    def download(item):
        path = root / '.cache/search' / item['name']
        return fetch(item['url'], path, item['sha256'], item['bytes'])

    with ThreadPoolExecutor(max_workers=6) as pool:
        sources = dict(zip(upstream, pool.map(download, upstream.values())))
    with tempfile.NamedTemporaryFile(dir=target.parent, suffix='.part', delete=False) as tmp:
        path = Path(tmp.name)
    try:
        # The upstream archives are already compressed. STORE and explicit
        # metadata yield identical bytes across OSes and zlib versions.
        with ZipFile(path, 'w') as z:
            for name in sorted(local.keys() | sources.keys()):
                info = ZipInfo(name)
                info.create_system = 3
                info.external_attr = 0o100644 << 16
                z.writestr(info, local[name] if name in local else sources[name].read_bytes())
        _verify(path, local, upstream)
        path.replace(target)
    finally:
        path.unlink(missing_ok=True)
    return target


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify', type=Path, help='check an exported ZIP offline')
    args = parser.parse_args()
    if args.verify:
        verify(ROOT, args.verify)
        result = args.verify
    else:
        result = build()
    print(digest(result), result)
