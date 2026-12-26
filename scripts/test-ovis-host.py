"""Exercise the pinned GGUF pair on a synthetic OpenOcrHostProbe fixture only."""
import argparse
import base64
import hashlib
import io
import json
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
from PIL import Image


def compare(folder, text, seconds):
    millis, reference, recognized = (folder / 'openocr-result.txt').read_text(
        encoding='utf-8').split('\n', 2)
    for name, actual, elapsed in [('OpenOCRv2', recognized, int(millis) / 1000),
                                  ('OvisOCR3', text, seconds)]:
        # Character-level Levenshtein distance, preserving spaces, punctuation and case.
        previous = list(range(len(reference) + 1))
        for i, char in enumerate(' '.join(actual.split()), 1):
            row = [i]
            for j, expected in enumerate(reference, 1):
                row.append(min(row[-1] + 1, previous[j] + 1,
                               previous[j - 1] + (char != expected)))
            previous = row
        edits = previous[-1]
        print(f'{name}: {edits}/{len(reference)} CER {edits / len(reference):.2%}, '
              f'first page {elapsed:.3f} s')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('server', type=Path)
    parser.add_argument('folder', type=Path)
    parser.add_argument('--compare', action='store_true',
                        help='Compare with a fresh run of OpenOcrHostProbe in this folder')
    args = parser.parse_args()
    work = args.folder.resolve()
    model = work / 'OvisOCR3.Q4_K_M.gguf'
    projector = work / 'OvisOCR3.mmproj-f16.gguf'
    prompt = work / 'document_structured.txt'
    for file, digest in (
        (model, 'ccc8c8eb20ea2f195679d12a6ff2aaffb3543dde51d529d9ab0c670017233338'),
        (projector, '698d199cf44ff10f99825bbd71ad9715e03a6cf7ad041c8ec1db979bfce905cd'),
        (prompt, '1b6139ec72888e087c8af75f2e2dfb78b425e15ae1c1529940b96137613d1db1'),
    ):
        with file.open('rb') as stream:
            assert hashlib.file_digest(stream, 'sha256').hexdigest() == digest, file
    token = secrets.token_hex(32)
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    local = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def request(endpoint, payload=None):
        body = json.dumps(payload).encode() if payload else None
        headers = {'Authorization': 'Bearer ' + token, 'Content-Type': 'application/json'}
        req = urllib.request.Request(f'http://127.0.0.1:{port}' + endpoint, body, headers)
        with local.open(req, timeout=360 if payload else 2) as response:
            if not payload:
                return json.load(response)
            chunks = []
            finish = None
            for line in response:
                if not line.startswith(b'data: '):
                    continue
                data = line[6:].strip()
                if data == b'[DONE]':
                    break
                for choice in json.loads(data).get('choices', []):
                    chunks.append(choice['delta'].get('content') or '')
                    finish = choice.get('finish_reason') or finish
            assert finish == 'stop', finish
            return ''.join(chunks)

    with tempfile.TemporaryDirectory(dir=work) as tmp, (work / 'ovis.log').open('wb') as log:
        key = Path(tmp) / 'api-key'
        key.write_text(token + '\n', encoding='ascii')
        command = [str(args.server.resolve()), '--model', str(model), '--mmproj', str(projector),
                   '--alias', 'ovis-test', '--host', '127.0.0.1', '--port', str(port),
                   '--api-key-file', str(key), '--ctx-size', '16384', '--parallel', '1',
                   '--kv-unified-per-slot', '16384', '--threads', '4', '--threads-batch', '4',
                   '--batch-size', '512', '--ubatch-size', '128', '--cache-ram', '0',
                   '--no-cache-idle-slots', '--ctx-checkpoints', '1', '--no-webui',
                   '--no-slots', '--offline', '--device', 'none', '--no-mmproj-offload',
                   '--fit', 'off', '--jinja', '--reasoning-budget', '0',
                   '--image-min-tokens', '1024', '--image-max-tokens', '2048']
        start = time.perf_counter()
        server = subprocess.Popen(command, stdout=log, stderr=log,
                                  creationflags=getattr(subprocess, 'CREATE_NO_WINDOW', 0))
        try:
            for _ in range(360):
                if server.poll() is not None:
                    raise RuntimeError('Server exited, see ovis.log')
                try:
                    if request('/health').get('status') == 'ok':
                        break
                except (OSError, urllib.error.URLError):
                    pass
                time.sleep(.5)
            else:
                raise TimeoutError('Server failed to load')
            props = request('/props')
            assert props['model_alias'] == 'ovis-test' and props['modalities']['vision']
            jpeg = io.BytesIO()
            with Image.open(work / 'bilingual.png') as original:
                original.resize((1400, 924), Image.Resampling.BILINEAR).save(jpeg, 'JPEG', quality=95)
            image = 'data:image/jpeg;base64,' + base64.b64encode(jpeg.getvalue()).decode()
            content = [{'type': 'image_url', 'image_url': {'url': image}},
                       {'type': 'text', 'text': prompt.read_text(encoding='utf-8')}]
            raw = request('/v1/chat/completions', {
                'model': 'ovis-test', 'max_tokens': 8192, 'temperature': 0, 'top_p': .1, 'min_p': 0,
                'stream': True, 'stream_options': {'include_usage': True}, 'return_progress': True,
                'repeat_penalty': 1, 'reasoning_budget_tokens': 0, 'reasoning_effort': 'none',
                'chat_template_kwargs': {'enable_thinking': False}, 'cache_prompt': False,
                'messages': [{'role': 'user', 'content': content}],
            })
            blocks = json.loads(raw)
            text = ' '.join(block['content'] for block in blocks)
            elapsed = time.perf_counter() - start
            (work / 'ovis-output.json').write_text(raw, encoding='utf-8')
            if args.compare:
                compare(work, text, elapsed)
            assert '12450' in text and 'Pocket' in text and 'текста' in text, text
            assert all(len(block['bbox']) == 4 and block['category'] for block in blocks)
            print('OvisOCR3 synthetic bilingual page passed, regions:', len(blocks))
        finally:
            server.terminate()
            try:
                server.wait(timeout=8)
            except subprocess.TimeoutExpired:
                server.kill()
                server.wait()


if __name__ == '__main__':
    main()
