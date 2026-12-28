"""Stage only the reviewed Android executable, corresponding source and offline VAD."""
import gzip
import hashlib
import io
from pathlib import Path
import zipfile

from pinned_download import fetch

OUT = Path('build/next/tinyasr')
LIB = 'libtinyasr_cli.so'
ASSETS = {'tinyasr/source.zip', 'tinyasr/silero.onnx'}
UPSTREAM = 'https://huggingface.co/TelegramMessenger/TinyASR/resolve/7a22af6ecb5b28aab96afb92be6b528b079a4d7d'
VAD_GZ = '4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13'
VAD = 'f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31'
BINARY = '26a2f0d0a44ae217f56cb593afc4ad298f5e056f77beb7359ba2a3e118471ee9'
SOURCE = '1787e3a221cc190b1d8f7ac4ead0017f886928d35d04d4e52ef503caa476f94e'


def sha(data):
    return hashlib.sha256(data).hexdigest()


def native(root):
    path = root / OUT / LIB
    if not path.is_file() or sha(path.read_bytes()) != BINARY:
        raise ValueError('Prepare the pinned TinyASR ARM64 CLI. See docs/PLAY-TINYASR.md')
    return path


def source(root):
    path = root / OUT / 'tinyasr-source.zip'
    if not path.is_file():
        raise ValueError('Missing TinyASR sources. See docs/PLAY-TINYASR.md')
    verify_source(root, path.read_bytes())
    return path


def verify_source(root, data):
    # Signed release checks also run on a clean checkout without a native build.
    if sha(data) != SOURCE:
        raise ValueError('Stale TinyASR sources. See docs/PLAY-TINYASR.md')
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        for name in ('main.rs', 'build.py', 'tinyasr.lock.json', 'smoke.py', 'README.md'):
            if z.read(name) != (root / 'native/tinyasr' / name).read_bytes().replace(b'\r\n', b'\n'):
                raise ValueError('TinyASR source changed. Rebuild the CLI and source together.')
        if (z.read('COPYING') != z.read('upstream/LICENSE') or b'GNU GENERAL PUBLIC LICENSE' not in z.read('COPYING')
                or not z.read('upstream/src/lib.rs') or not z.read('upstream/Cargo.toml')):
            raise ValueError('Incomplete TinyASR sources')


def stage(root):
    helper = native(root)
    sources = source(root)
    directory = root / OUT
    archive = fetch(UPSTREAM + '/models/silero_vad.onnx.gz', directory / 'silero_vad.onnx.gz',
                    VAD_GZ, 1936861)
    data = gzip.decompress(archive.read_bytes())
    if len(data) != 2204103 or sha(data) != VAD:
        raise ValueError('Unexpected TinyASR VAD')
    vad = directory / 'silero.onnx'
    vad.write_bytes(data)
    # The personal profile does not use this Gradle source set.
    gradle = directory / 'jniLibs/arm64-v8a'
    gradle.mkdir(parents=True, exist_ok=True)
    (gradle / LIB).write_bytes(helper.read_bytes())
    return {'tinyasr/source.zip': sources, 'tinyasr/silero.onnx': vad}


def verify(root, package, base):
    if (sha(package.read(base + 'lib/arm64-v8a/' + LIB)) != BINARY
            or sha(package.read(base + 'assets/tinyasr/silero.onnx')) != VAD):
        raise ValueError('TinyASR CLI or VAD mismatch')
    verify_source(root, package.read(base + 'assets/tinyasr/source.zip'))
    if any(name.endswith(('.tzf', '.tzf.gz')) for name in package.namelist()):
        raise ValueError('TinyASR language packs must be user-initiated downloads')
