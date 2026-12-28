"""One inventory for staging local assets and validating final APK/AAB contents."""
from collections import Counter
import hashlib
import json
from pathlib import Path

import play_profile
import tinyasr_assets
from arm64_pages import check_native_pages
from pokka_assets import packaged_name

# Also tested against the actual documents and the in-process HTTPS allowlist.
WEB = frozenset("""
    chat.html chat.css chat.js
    notes.html notes.css notes.js
    photos.html photos.css photos.js
    studio.html studio.css studio.js studio-library.js model-hub.js studio-settings.js recording-player.js recording-status.js recording-transcript.js
    speech.css speech.js voice-profile.js
    native-rpc.js refresh.js i18n.js theme.js design.css fonts/Manrope.ttf
""".split())

STATIC = WEB | {
    'fonts/OFL-Manrope.txt', 'i18n-en.json', 'rag/model.json',
    'model-catalog/catalog.signed.json', 'model-catalog/public-key.txt',
    'model-catalog/bundled-key.txt',
}
PACK = {'speech': 'speech_pack', 'diarization': 'speech_pack', 'pokka': 'speech_pack',
        'streaming': 'speech_pack', 'zonos': 'zonos_pack', 'ocr': 'ocr_pack'}


def _equal(archive, name, source):
    # Git can check out UTF-8 assets with CRLF on Windows. Only line endings
    # may differ on a verifier with a different core.autocrlf setting. Model
    # payloads are independently checked byte for byte, as is the signed APK.
    size = archive.getinfo(name).file_size
    if name.endswith(('.html', '.css', '.js', '.json', '.txt', '.py')):
        if size <= len(source) + source.count(b'\n'):
            actual = archive.read(name)
            if actual.replace(b'\r\n', b'\n') == source.replace(b'\r\n', b'\n'):
                return
    elif size == len(source) and archive.read(name) == source:
        return
    raise ValueError('Stale asset: ' + name)


def verify_static(root, archive, base='', play=False):
    assets = root / 'app/src/main/assets'
    prefix = base + 'assets/'
    expected = {name for name in STATIC if '/' not in name} | {'distribution.json'}
    actual = {name[len(prefix):] for name in archive.namelist()
              if name.startswith(prefix) and '/' not in name[len(prefix):]}
    if actual != expected:
        raise ValueError(f'Unexpected or missing top-level assets: {sorted(actual ^ expected)}')
    files = STATIC | (play_profile.POLICIES if play else {'video/launcher.py', 'search/server.py'})
    for name in sorted(files):
        source = play_profile.source(root, name) if play else assets / name
        _equal(archive, prefix + name, source.read_bytes())
    notices = play_profile.notices(root) if play else sorted((root / 'notices').glob('*.txt'))
    if play:
        expected = {prefix + name for name in files | {'distribution.json'}}
        expected.update(prefix + name for name in play_profile.TOOLS)
        expected.update(prefix + 'notices/' + n.name for n in notices)
        actual = {n for n in archive.namelist() if n.startswith(prefix) and not n.endswith('/')
                  and (base or n[len(prefix):].split('/')[0] not in PACK)}
        if actual != expected:
            raise ValueError('Unexpected Play assets: ' + str(actual ^ expected))
        native = {n[len(base):] for n in archive.namelist()
                  if n.startswith(base + 'lib/') and not n.endswith('/')}
        if native != {'lib/arm64-v8a/' + name for name in play_profile.NATIVE}:
            raise ValueError('Unexpected Play native libraries')
        play_profile.verify_tools(root, archive, base)
        if json.loads(archive.read(prefix + 'distribution.json')) != play_profile.runtime(play_profile.config(root)):
            raise ValueError('Stale Play publishing settings')
    for notice in notices:
        _equal(archive, prefix + 'notices/' + notice.name, notice.read_bytes())


def verify_models(root, archive, *, bundle=False, play=False):
    files = 0
    for group, pack in PACK.items():
        module = pack + '/' if bundle else ''
        prefix = f'{module}assets/{group}/'
        source = root / (f'{group}.lock.json' if group in ('pokka', 'zonos')
                         else 'app/src/main/assets/' + group + '/manifest.json')
        if play and group == 'streaming':
            source = play_profile.source(root, 'streaming/manifest.json')
        manifest = source.read_bytes()
        _equal(archive, prefix + 'manifest.json', manifest)
        expected = {prefix + 'manifest.json'}
        for item in json.loads(manifest)['files']:
            name = prefix + (packaged_name(item['name']) if group == 'pokka' else item['name'])
            if name in expected or archive.getinfo(name).file_size != item['bytes']:
                raise ValueError('Duplicate or incomplete model: ' + name)
            with archive.open(name) as stream:
                if hashlib.file_digest(stream, 'sha256').hexdigest() != item['sha256']:
                    raise ValueError('Model checksum: ' + name)
            expected.add(name)
            files += 1
        actual = {name for name in archive.namelist() if not name.endswith('/') and
                  (name.startswith(f'assets/{group}/') or f'/assets/{group}/' in name)}
        if actual != expected:
            raise ValueError(f'Unexpected or misplaced {group} models: {sorted(actual ^ expected)}')
    return files


def retired_speech(name):
    # Used both before archiving individual inputs and on the final APK/AAB.
    return ('assets/moonshine/' in name or '/libmoonshine' in name or
            name.endswith(('/tokens.tsv', '/gigaam.int8.onnx', '/gigaam.onnx')))


def verify(root, archive, channel, *, bundle=False):
    names = Counter(archive.namelist())
    if any(n != 1 for n in names.values()):
        raise ValueError('Duplicate ZIP entries')
    base = 'base/' if bundle else ''
    metadata = json.loads(archive.read(base + 'assets/distribution.json'))
    if metadata['channel'] != channel:
        raise ValueError('Incorrect distribution channel')
    if any(map(retired_speech, names)):
        raise ValueError('Retired speech package')
    play = channel == 'play'
    verify_static(Path(root), archive, base, play)
    if channel == 'community':
        tinyasr_assets.verify(Path(root), archive, base)
    models = verify_models(Path(root), archive, bundle=bundle, play=play)
    native = check_native_pages(archive, base)
    print('Verified packaged screens and offline model files:', len(WEB), models)
    return {'modelsVerified': models, 'arm64Libraries': native, 'channel': channel}
