#!/usr/bin/env python3
"""Private loopback fixture for the production CPU server launch and transport contracts."""
import base64
import json
import os
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


def arg(name):
    return sys.argv[sys.argv.index(name) + 1]


key = sys.stdin.readline().strip()
alias = arg('--alias')
model = Path(arg('--model')).name
embeddings = '--embeddings' in sys.argv
assert key and key not in ' '.join(sys.argv)
assert 'LLAMA_API_KEY' not in os.environ and 'CLASSPATH' not in os.environ
assert int(os.environ['POCKET_LLAMA_PARENT_PID']) > 0
assert os.environ.get('POCKET_LLAMA_CPU_MODE') == 'auto'
assert arg('--api-key-file').replace('\\', '/').endswith('/proc/self/fd/0')
assert arg('--host') == '127.0.0.1' and '--offline' in sys.argv
assert '--no-webui' in sys.argv and '--no-slots' in sys.argv
if embeddings:
    assert arg('--pooling') == 'mean' and arg('--embd-normalize') == '2'
    assert arg('--ctx-size') == '2048' and arg('--ubatch-size') == '2048'
else:
    assert '--mmproj' in sys.argv and arg('--ctx-size') == '16384'
    assert arg('--batch-size') == '512' and arg('--ubatch-size') == '128'

if model == 'early-exit.gguf':
    sys.stdout.write('x' * 2_000_000 + 'PRIVATE_OUTPUT ' + key)
    sys.exit(23)


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def allowed(self):
        if self.headers.get('Authorization') == 'Bearer ' + key:
            return True
        self.send_error(401)
        return False

    def reply(self, value):
        data = json.dumps(value).encode()
        self.send_response(200)
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if not self.allowed():
            return
        if model in ('alias-mismatch.gguf', 'missing-vision.gguf'):
            Path('handshake').touch()
        self.reply({
            'modalities': {'vision': not embeddings and model != 'missing-vision.gguf'},
            'model_alias': alias if model != 'alias-mismatch.gguf' else 'wrong',
            'default_generation_settings': {'n_ctx': int(arg('--ctx-size'))},
        })

    def embed(self, body):
        if self.path == '/tokenize':
            assert body['add_special'] is True and body['parse_special'] is False
            text = body['content']
            if text == 'stall':
                Path('pending').touch()
                time.sleep(15)
            tokens = {'empty': [], 'malformed': [3, '<text>'], 'negative': [-1],
                      'over': [0] * 2049, 'short-vector': [49], 'huge': [52]}
            self.reply({'tokens': tokens.get(text, [3, 4, 11])})
            return
        assert self.path == '/v1/embeddings'
        assert body['model'] == alias and body['encoding_format'] == 'float'
        assert body['input'] in ([3, 4, 11], [49], [52])
        length = {49: 8, 52: 380000}.get(body['input'][0], 768)
        self.reply({'data': [{'embedding': [3, 4] + [0] * (length - 2)}]})

    def do_POST(self):
        if not self.allowed():
            return
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        if embeddings:
            self.embed(body)
            return
        content = body['messages'][0]['content']
        url = content[0]['image_url']['url']
        assert url.startswith('data:image/jpeg;base64,')
        assert base64.b64decode(url.split(',', 1)[1], validate=True).startswith(b'\xff\xd8')
        prompt = content[1]['text']
        self.send_response(200)
        self.send_header('Content-Type', 'text/event-stream')
        self.end_headers()
        raw = ("<div data-label='Text' data-bbox='0 0 1000 1000'><p>Готовый текст 125 480</p></div>")
        if prompt == 'repeat':
            raw = '<p>' + ('Один повторяющийся фрагмент документа. ' * 100)
        try:
            for i in range(0, len(raw), 7):
                event = {'choices': [{'delta': {'content': raw[i:i+7]}, 'finish_reason': None}]}
                self.wfile.write(('data: ' + json.dumps(event, ensure_ascii=False) + '\n\n').encode())
                self.wfile.flush()
            self.wfile.write(b'data: {"choices":[{"delta":{},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n')
            self.wfile.flush()
        except (BrokenPipeError, ConnectionResetError):
            pass


ThreadingHTTPServer(('127.0.0.1', int(arg('--port'))), Handler).serve_forever()
