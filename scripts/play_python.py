"""Derive the separately pinned Play interpreter without editing community inputs."""
import hashlib
from pathlib import Path
import tempfile
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

VIDEO = 'app/src/main/assets/video/'
# prepare-video.py sets ZipInfo.create_system implicitly (Unix or Windows).
SOURCE_SHA256 = {
    '5ce8af75bd44f82fe2330408b82d2947fe322374b60fe3ba67d3f2086c2198e0',
    '3a6c414c7a5da9ca554749c3dc368791626d862a34e36a1b57d273f9c68596ad',
}
TOOL_SHA256 = '1fa6733c37ea6fb51c99ad8fe785e7b7e5f3246c9b980230329d4fb72ed8d4d6'
CA_SHA256 = '9cc2a774b5198dcff14d9be1e66091f538975d867ce029a96bce15a55dfd730f'
CA_PATH = 'usr/etc/tls/cert.pem'
PLAY_SHA256 = 'f3bfef90215822ebdad025d89a776040be9ff397b3d7a46303ecb177054e4f66'
STAMP = (hashlib.sha256(bytes.fromhex(PLAY_SHA256 + TOOL_SHA256)).hexdigest() + '\n').encode('ascii')

# Only the library names needed by the interpreter, retained extensions and
# search worker. In particular there are no versioned aliases hiding GNU code.
LIBRARIES = frozenset("""
    libandroid-support.so libandroid-posix-semaphore.so libpython3.12.so.1.0
    libbz2.so.1.0 libcrypto.so.3 libexpat.so.1 libffi.so liblzma.so.5
    libsqlite3.so libssl.so.3 libz.so.1
""".split())


def _keep(name):
    if name.startswith('usr/lib/python3.12/'):
        path = name.removeprefix('usr/lib/python3.12/')
        if path.startswith('site-packages/'):
            return path.startswith('site-packages/Cryptodome/')
        if path.startswith('lib-dynload/'):
            module = path.split('/')[1].split('.')[0]
            return (module not in {'_dbm', '_gdbm', 'readline', '_curses', '_curses_panel',
                                   '_crypt', '_ctypes_test', '_xxtestfuzz', 'xxsubtype'}
                    and not module.startswith(('_test', 'xxlimited')))
        return (path not in {'dbm/gnu.py', 'dbm/ndbm.py', 'crypt.py', 'tempfile.py.orig'}
                and not path.startswith(('curses/', 'venv/', 'lib2to3/')))
    return (name in {CA_PATH, 'usr/etc/tls/openssl.cnf'}
            or name.startswith('usr/lib/') and name.removeprefix('usr/lib/') in LIBRARIES)


def _build(source, target, certs):
    with ZipFile(source) as original, ZipFile(target, 'w') as out:
        for name in sorted(original.namelist()):
            if _keep(name):
                entry = ZipInfo(name)
                entry.create_system = 3
                entry.external_attr = 0o100600 << 16
                entry.compress_type = ZIP_DEFLATED
                out.writestr(entry, certs if name == CA_PATH else original.read(name))


def _digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def prepare(root):
    root = Path(root)
    source = root / VIDEO / 'python.zip'
    if _digest(source) not in SOURCE_SHA256 or _digest(root / VIDEO / 'yt-dlp') != TOOL_SHA256:
        raise ValueError('Unexpected Play runtime input. Review licenses and pins before updating.')
    # Share the reviewed certifi root set already pinned by search-runtime.lock.json.
    with ZipFile(root / 'app/src/main/assets/search/python.zip') as search:
        certs = search.read('certifi/cacert.pem')
    if hashlib.sha256(certs).hexdigest() != CA_SHA256:
        raise ValueError('Unexpected Play certifi trust store')
    directory = root / '.cache/play-python'
    directory.mkdir(parents=True, exist_ok=True)
    archive, stamp = directory / 'python.zip', directory / 'runtime-id.txt'
    with tempfile.TemporaryDirectory(dir=directory) as temp:
        if not archive.is_file() or _digest(archive) != PLAY_SHA256:
            candidate = Path(temp) / archive.name
            _build(source, candidate, certs)
            if _digest(candidate) != PLAY_SHA256:
                raise ValueError('Unexpected filtered Play interpreter digest')
            candidate.replace(archive)
        if not stamp.is_file() or stamp.read_bytes() != STAMP:
            candidate = Path(temp) / stamp.name
            candidate.write_bytes(STAMP)
            candidate.replace(stamp)
    return directory


def inventory(root):
    directory = prepare(root)
    return [{'path': VIDEO + name, 'bytes': (directory / name).stat().st_size, 'sha256': digest}
            for name, digest in [('python.zip', PLAY_SHA256),
                                 ('runtime-id.txt', hashlib.sha256(STAMP).hexdigest())]]


if __name__ == '__main__':
    for item in inventory(Path(__file__).resolve().parents[1]):
        print(item['path'], item['bytes'], item['sha256'])
