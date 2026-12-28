#!/usr/bin/env python3
"""Create the public source snapshot from reviewed source paths and rollback assets."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
from app_assets import STATIC

ROOT = Path(__file__).resolve().parents[1]
FILES = set("""
    .gitignore AGENTS.md LICENSE NOTICE README.md README-RU.md CHANGELOG.md SECURITY.md
    CONTRIBUTING.md build.gradle.kts settings.gradle.kts gradle.properties gradlew gradlew.bat
    requirements-build.txt llama.lock gradle/wrapper/gradle-wrapper.properties
    docs/media/cover-ru.svg docs/media/cover-en.svg docs/media/download-4.svg
    tests/bench/README.md tests/bench/spoken_forms.rs
    gradle/wrapper/gradle-wrapper.jar tests/fixtures/video-tone.m4a tests/fixtures/scan-page.jpg
    app/src/main/assets/video/launcher.py app/src/main/assets/search/server.py
    distribution/play/video/launcher.py distribution/personal/video/personal.py distribution/play/search/server.py
""".split())
SOURCE_TYPES = {
    '.github': {'.yml', '.yaml'},
    'app': {'.java', '.kt', '.kts', '.xml', '.md'},
    'native': {'.c', '.cc', '.cpp', '.h', '.hpp', '.rs', '.txt', '.cmake'},
    'scripts': {'.py', '.sh', '.js', '.cjs', '.json'},
    'tests': {'.java', '.kt', '.py', '.cpp', '.h', '.cjs', '.js', '.sh', '.json'},
    'tools': {'.java', '.kt', '.xml', '.md', '.py'},
    'docs': {'.md', '.json'},
    'notices': {'.txt', '.md'},
    'distribution': {'.json'},
    'model-configs': {'.yml', '.yaml', '.json'},
}
PACKS = {'speech_pack', 'ocr_pack', 'zonos_pack', 'surya_pack', 'surya_vision_pack'}
DIRS = set(SOURCE_TYPES) | PACKS | {'gradle'}
SKIP = {'build', 'artifacts', 'vendor', 'node_modules', '__pycache__', 'signing'}
PRIVATE_KEY = re.compile(rb'-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----')
LITERAL = re.compile(r'distribution/release-candidates/[0-9][A-Za-z0-9.-]*\.literal\.(?:bin|part\d+)')
SCREEN = re.compile(r'docs/media/(?:hero-(?:ru|en)|(?:chat|library|recorder|scanner|settings)(?:-en)?)\.png')


def public_path(rel):
    name = rel.as_posix()
    if name in {"notices/play-inventory.json", "distribution/play/model-catalog/bundled-key.txt",
                "distribution/play/policy/en.txt", "distribution/play/policy/ru.txt"}:
        return True
    if name in {"native/tinyasr/build.py", "native/tinyasr/smoke.py",
                "native/tinyasr/README.md", "native/tinyasr/tinyasr.lock.json"}:
        return True
    if name in FILES:
        return True
    top = rel.parts[0]
    if any(part in SKIP or part.startswith('.') and part != '.github' for part in rel.parts):
        return False
    if len(rel.parts) == 1:
        return name.endswith('.lock.json')
    if top in PACKS:
        return name == top + '/build.gradle.kts'
    if name.startswith(('docs/internal/', 'docs/superpowers/', 'app/libs/', 'app/src/main/jniLibs/')):
        return False
    if name.startswith('app/src/main/assets/'):
        asset = name[len('app/src/main/assets/'):]
        return (asset in STATIC or asset in {'ocr/characters.txt', 'ocr/det.yml', 'ocr/rec.yml',
                                               'ocr/standard.yml', 'ocr/english.yml',
                                               'ocr/english-characters.txt', 'speech/tokens.txt'}
                or bool(re.fullmatch(r'(?:speech|streaming|moonshine|ocr|diarization)/manifest\.json', asset)))
    return (rel.suffix in SOURCE_TYPES.get(top, set()) or
            bool(LITERAL.fullmatch(name) or SCREEN.fullmatch(name)))


def candidates(root):
    # A checkout has an exact tracked file list. Also support unpacked source archives.
    git = root / '.git'
    if git.is_file() or (git / 'index').is_file():
        listing = subprocess.check_output(['git', '-C', str(root), 'ls-files', '-z', '--cached'])
        for raw in sorted(set(listing.split(b'\0')) - {b''}):
            yield Path(os.fsdecode(raw))
        return
    for directory, dirs, files in os.walk(root):
        parent = Path(directory)
        dirs[:] = sorted(d for d in dirs if
                         (d in DIRS if parent == root else d not in SKIP and not d.startswith('.'))
                         and (parent / d).resolve() == parent / d)
        for filename in sorted(files):
            yield (parent / filename).relative_to(root)


def check_file(root, rel):
    source = root / rel
    if not source.is_file() or source.resolve() != source:
        raise SystemExit('Review missing file or link: ' + str(rel))
    if source.stat().st_size > 8 * 1024 * 1024:
        raise SystemExit('Unexpected large source file: ' + str(rel))
    if PRIVATE_KEY.search(source.read_bytes()):
        raise SystemExit('Private key in ' + str(rel))
    return source


def selected(root=ROOT):
    root = root.resolve()
    paths = set(candidates(root))
    for rel in sorted(paths):
        # The CI reconstruction joins parts locally. Keep the original split files only.
        if rel.name.endswith('.literal.bin') and any(
                rel.with_suffix(suffix) in paths for suffix in ('.part00', '.part000')):
            continue
        if public_path(rel):
            yield check_file(root, rel), rel


def write_archive(target, files, private_notice=None):
    if target.suffix.lower() != '.zip' or target in files.values():
        raise SystemExit('Select a separate .zip file')
    with zipfile.ZipFile(target, 'w', compression=zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for rel, source in sorted(files.items()):
            archive.write(source, 'pocket-llama/' + rel)
        if private_notice:
            archive.writestr('PRIVATE-REBUILD-NOT-FOR-PUBLICATION.txt', private_notice)
    with zipfile.ZipFile(target) as archive:
        if archive.testzip():
            raise SystemExit('Source archive CRC failed')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', required=True)
    target = Path(parser.parse_args().output).resolve()
    target.parent.mkdir(parents=True, exist_ok=True)
    files = {rel.as_posix(): source for source, rel in selected()}
    write_archive(target, files)
    with target.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    print(json.dumps({'files': len(files), 'bytes': target.stat().st_size, 'sha256': digest}))


if __name__ == '__main__':
    main()
