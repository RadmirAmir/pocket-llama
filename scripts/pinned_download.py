"""Fetch a lockfile entry without publishing a partial or unverified file."""
import hashlib
import http.client
from pathlib import Path
import tempfile
import time
import urllib.error
import urllib.request

CENTRAL = "https://repo.maven.apache.org/maven2/"
CENTRAL_MIRRORS = ("https://repo1.maven.org/maven2/",
                   "https://maven-central.storage-download.googleapis.com/maven2/")


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def matches(path, sha256, size=None):
    return (path.is_file() and (size is None or path.stat().st_size == size)
            and digest(path) == sha256)


def _write(response, path, expected, size):
    if not response.geturl().startswith('https://'):
        raise ValueError('Insecure dependency redirect')
    h = hashlib.sha256()
    total = 0
    with path.open('wb') as output:
        while chunk := response.read(1024 * 1024):
            total += len(chunk)
            if size is not None and total > size:
                raise ValueError('Oversized dependency: ' + path.name)
            output.write(chunk)
            h.update(chunk)
    if size is not None and total < size:
        raise http.client.IncompleteRead(b'', size - total)
    if h.hexdigest() != expected:
        raise ValueError('Dependency checksum mismatch: ' + path.name)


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
        with tempfile.NamedTemporaryFile(dir=target.parent, prefix=target.name + '.',
                                         suffix='.part', delete=False) as file:
            tmp = Path(file.name)
        try:
            with urllib.request.urlopen(address, timeout=timeout) as response:
                _write(response, tmp, sha256, size)
            tmp.replace(target)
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
        finally:
            tmp.unlink(missing_ok=True)
        print('Retrying verified dependency', target.name, 'after', delay, 's', flush=True)
        time.sleep(delay)


def onnx_archive(root, lock):
    return fetch(lock['source'], root / '.cache/runtime/onnxruntime.aar', lock['aar_sha256'])


def scanner_archive(root, artifact):
    url = artifact['source']
    size = artifact.get('bytes', sum(item['bytes'] for item in artifact['files']))
    return fetch(url, root / 'build/scanner-download' / url.rsplit('/', 1)[-1],
                 artifact['sha256'], size)
