"""Shared, synthetic OCR pages and pinned VLM settings for opt-in host checks."""
import base64
from contextlib import contextmanager
import io
import json
from pathlib import Path
import time

from PIL import Image, ImageDraw, ImageFont

from model_test_host import serve, verify_model

ROOT = Path(__file__).resolve().parents[1]
PAGE = 'OCR this image to HTML. Each block is a div with data-label and data-bbox (x0 y0 x1 y1, normalized 0-1000).'
LAYOUT = 'Output the layout of this image as JSON. Each entry is a dict with "label", "bbox", and "count" fields. Bbox is x0 y0 x1 y1, normalized 0-1000.'
TABLE = 'Output the table rows then columns as JSON. Each entry is a dict with "label" ("Row" or "Col") and "bbox" (x0 y0 x1 y1, normalized 0-1000).'
BLOCK = 'OCR this block image to HTML.'


def font(size):
    return ImageFont.truetype(str(ROOT / 'app/src/main/assets/fonts/Manrope.ttf'), size)


def invoice():
    page = Image.new('RGB', (900, 1200), 'white')
    draw = ImageDraw.Draw(page)
    face = font(30)
    draw.text((50, 90), 'Счёт № 7 / Invoice', font=face, fill='black')
    xs = [50, 450, 630, 850]
    ys = [300, 400, 500, 600, 700]
    for x in xs:
        draw.line((x, ys[0], x, ys[-1]), fill='black', width=2)
    for y in ys:
        draw.line((xs[0], y, xs[-1], y), fill='black', width=2)
    rows = [
        ['Товар', 'Кол-во', 'Сумма'], ['Бумага', '2', '500 ₽'],
        ['Ручка', '1', '100 ₽'], ['Итого', '', '600 ₽'],
    ]
    for r, row in enumerate(rows):
        for c, value in enumerate(row):
            draw.text((xs[c] + 14, ys[r] + 29), value, font=face, fill='black')
    return page


def verify(args):
    pins = json.loads((ROOT / 'scanner-runtime.lock.json').read_text(encoding='utf8'))['surya']['models']
    by_name = {p['name']: p for p in pins}
    verify_model(args.model, by_name['surya-2.gguf'])
    verify_model(args.mmproj, by_name['surya-2-mmproj.gguf'])


@contextmanager
def session(args, log, legacy=False, quantized=None):
    flags = [
        '--model', quantized or args.model, '--mmproj', args.mmproj, '--no-mmproj-offload',
        '--ctx-size', '16384', '--parallel', '1', '--threads', '4', '--threads-batch', '4',
        '--batch-size', '128' if legacy else '512', '--ubatch-size', '32' if legacy else '128',
        '--cache-ram', '0', '--ctx-checkpoints', '1', '--no-cache-idle-slots', '--jinja',
        '--reasoning-budget', '0', '--image-min-tokens', '1024' if legacy else '128',
        '--image-max-tokens', '4096',
    ]
    with serve(args.server, flags, log) as (client, _):
        yield client


def ask(client, image, prompt, label, tokens=4096, schema=None):
    buf = io.BytesIO()
    image.save(buf, format='JPEG', quality=95)
    data = base64.b64encode(buf.getvalue()).decode('ascii')
    body = {
        'messages': [{'role': 'user', 'content': [
            {'type': 'image_url', 'image_url': {'url': 'data:image/jpeg;base64,' + data}},
            {'type': 'text', 'text': prompt},
        ]}],
        'max_tokens': tokens, 'temperature': 0, 'top_p': .1, 'min_p': 0, 'repeat_penalty': 1.,
        'cache_prompt': False, 'reasoning_budget_tokens': 0, 'reasoning_effort': 'none',
        'chat_template_kwargs': {'enable_thinking': False},
    }
    if schema:
        body['response_format'] = {
            'type': 'json_schema', 'json_schema': {'name': label, 'strict': True, 'schema': schema}
        }
    start = time.perf_counter()
    reply = client.request('/v1/chat/completions', body, timeout=600)
    wall = time.perf_counter() - start
    choice = reply['choices'][0]
    assert choice['finish_reason'] == 'stop', choice
    print(label, round(wall, 2), reply.get('usage'), flush=True)
    return {
        'label': label, 'seconds': wall, 'width': image.width,
        'height': image.height, 'response': reply,
    }


def save(output, value):
    output.write_text(json.dumps(value, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
