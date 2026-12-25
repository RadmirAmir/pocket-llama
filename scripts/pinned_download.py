"""Fetch a lockfile entry without publishing a partial or unverified file."""
import hashlib
import http.client
from pathlib import Path
import tempfile
import time
import urllib.error
import urllib.request
import zipfile

CENTRAL = "https://repo.maven.apache.org/maven2/"
CENTRAL_MIRRORS = ("https://repo1.maven.org/maven2/",
                   "https://maven-central.storage-download.googleapis.com/maven2/")


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def matches(path, sha256, size=None):
    return (path.is_file() and (size is None or path.stat().st_size == size)
            and digest(path) == sha256)


def _install(stream, target, expected, size):
    """Verify while streaming. A short read, I/O error or bad hash leaves the old file intact."""
    target.parent.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha256()
    total = 0
    out = tempfile.NamedTemporaryFile(dir=target.parent, prefix=target.name + '.',
                                      suffix='.part', delete=False)
    tmp = Path(out.name)
    try:
        with out:
            while chunk := stream.read(256 * 1024):
                total += len(chunk)
                if size is not None and total > size:
                    raise ValueError('Oversized dependency: ' + target.name)
                out.write(chunk)
                digest.update(chunk)
        if size is not None and total < size:
            raise http.client.IncompleteRead(b'', size - total)
        if digest.hexdigest() != expected:
            raise ValueError('Dependency checksum mismatch: ' + target.name)
        tmp.replace(target)
    finally:
        tmp.unlink(missing_ok=True)


def install_components(root, files, get_archive):
    """Restore only missing or stale pinned ARM64 libraries and Java components."""
    root = Path(root).resolve()
    needed = []
    for item in files:
        target = root / item['path']
        if not target.is_relative_to(root) or target.resolve() != target:
            raise ValueError('Invalid component destination')
        if not matches(target, item['sha256'], item['bytes']):
            needed.append((target, item))
    if not needed:
        return
    path = get_archive()
    if path.suffix == '.jar':
        if len(files) != 1 or files[0].get('entry'):
            raise ValueError('Expected a standalone Java component')
        target, item = needed[0]
        with path.open('rb') as source:
            _install(source, target, item['sha256'], item['bytes'])
        return
    with zipfile.ZipFile(path) as archive:
        for target, item in needed:
            name = item.get('entry') or ('classes.jar' if target.suffix == '.jar'
                                         else 'jni/arm64-v8a/' + target.name)
            if archive.getinfo(name).file_size != item['bytes']:
                raise ValueError('Unexpected component size: ' + name)
            with archive.open(name) as source:
                _install(source, target, item['sha256'], item['bytes'])


def fetch(url, target, sha256, size=None, *, timeout=120):
    """Use HTTPS and the same pinned digest for cache hits, downloads and Central mirrors."""
    if not url.startswith('https://'):
        raise ValueError('Dependency URL requires HTTPS')
    if matches(target, sha256, size):
        return target
    target.parent.mkdir(parents=True, exist_ok=True)
    candidates = [url]
    if url.startswith(CENTRAL):
        candidates.extend(base + url[len(CENTRAL):] for base in CENTRAL_MIRRORS)
    for attempt in range(4):
        address = candidates[attempt % len(candidates)]
        delay = 2 ** attempt
        try:
            with urllib.request.urlopen(address, timeout=timeout) as response:
                if not response.geturl().startswith('https://'):
                    raise ValueError('Insecure dependency redirect')
                _install(response, target, sha256, size)
            return target
        except urllib.error.HTTPError as exc:
            exc.close()
            if attempt == 3 or exc.code not in (408, 429, 500, 502, 503, 504):
                raise
            retry = exc.headers.get('Retry-After', '') if exc.headers else ''
            if retry.isdigit() and len(candidates) == 1:
                if int(retry) > 120:
                    raise
                delay = max(delay, int(retry))
        except (urllib.error.URLError, TimeoutError, ConnectionError,
                http.client.IncompleteRead, http.client.RemoteDisconnected):
            if attempt == 3:
                raise
        print('Retrying verified dependency', target.name, 'after', delay, 's', flush=True)
        time.sleep(delay)


def onnx_archive(root, lock):
    return fetch(lock['source'], root / '.cache/runtime/onnxruntime.aar', lock['aar_sha256'])


def scanner_archive(root, artifact):
    url = artifact['source']
    size = artifact.get('bytes', sum(item['bytes'] for item in artifact['files']))
    return fetch(url, root / 'build/scanner-download' / url.rsplit('/', 1)[-1],
                 artifact['sha256'], size)
