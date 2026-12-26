#!/usr/bin/env python3
"""Package public sources and, on explicit request, a separate private rebuild snapshot."""
import argparse
import hashlib
import json
from pathlib import Path
import runpy
import shutil

ROOT = Path(__file__).resolve().parents[1]
EXPORT = runpy.run_path(str(ROOT / 'scripts/export-public-source.py'))
RUNTIME = (
    'app/libs/*.jar', 'app/src/main/jniLibs/arm64-v8a/*.so',
    'app/src/main/assets/speech/*.onnx', 'app/src/main/assets/ocr/*.onnx',
    'app/src/main/assets/streaming/*.onnx', 'app/src/main/assets/streaming/tokens.e2e.txt',
    'app/src/main/assets/diarization/*.gguf', 'app/src/main/assets/surya/*.onnx',
    'app/src/main/assets/video/yt-dlp', 'app/src/main/assets/video/python.zip',
    'app/src/main/assets/video/runtime-id.txt', 'app/src/main/assets/search/python.zip',
    'app/src/main/assets/search/runtime-id.txt', 'docs/internal/**/*.md', 'docs/internal/**/*.txt',
)
PRIVATE_NOTICE = (
    'Private rebuild checkpoint for personal use. Runtime binaries and model assets retain their own licenses.\n'
    'Use the separate github-source.zip for publication. Restore Pokka, ZONOS3-Mini and optional weights from their pins.\n'
)


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def runtime_files(root):
    private = {}
    for pattern in RUNTIME:
        for source in root.glob(pattern):
            rel = source.relative_to(root)
            if not source.is_file() or any(part.startswith('.') for part in rel.parts):
                continue
            if source.resolve() != source:
                raise SystemExit('Review runtime link: ' + str(rel))
            if rel.parts[0] == 'docs' or rel.name == 'runtime-id.txt':
                EXPORT['check_file'](root, rel)
            private[rel.as_posix()] = source
    return private


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', required=True)
    parser.add_argument('--include-maintainer-runtime', action='store_true')
    args = parser.parse_args()
    out = Path(args.output).resolve()
    out.mkdir(parents=True, exist_ok=True)
    version = json.loads((ROOT / 'distribution/release.json').read_bytes())['versionName']
    prefix = f'PocketLlama-{version}-'
    public = out / (prefix + 'github-source.zip')
    sources = {rel.as_posix(): source for source, rel in EXPORT['selected']()}
    EXPORT['write_archive'](public, sources)
    files = [public]
    if args.include_maintainer_runtime:
        private = out / (prefix + 'maintainer-source.zip')
        EXPORT['write_archive'](private, {**sources, **runtime_files(ROOT)}, PRIVATE_NOTICE)
        files.append(private)
    readme = out / 'PocketLlama-README-RU.md'
    shutil.copyfile(ROOT / 'README-RU.md', readme)
    files.append(readme)
    for suffix in ('arm64.apk', 'personal-update-arm64.apk', 'community-arm64.apk', 'play-unsigned.aab'):
        target = out / (prefix + suffix)
        if target.is_file():
            files.append(target)
    checksums = {file: digest(file) for file in files}
    sums = out / f'SHA256SUMS-{version}.txt'
    sums.write_text(''.join(f'{value}  {file.name}\n' for file, value in checksums.items()),
                    encoding='utf-8', newline='\n')
    for file, checksum in checksums.items():
        print(file.name, file.stat().st_size, checksum)


if __name__ == '__main__':
    main()
