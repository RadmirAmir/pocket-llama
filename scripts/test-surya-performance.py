#!/usr/bin/env python3
"""Compare one VLM page request with the previous layout-then-blocks path on a local CPU.

--quantized is an optional experiment. It never replaces the pinned original.
"""
import argparse
import json

from PIL import Image, ImageDraw
from surya_fixture import BLOCK, LAYOUT, PAGE, ROOT, ask, font, invoice, save, session, verify


def document():
    page = Image.new('RGB', (1600, 2200), 'white')
    draw = ImageDraw.Draw(page)
    draw.text((100, 100), 'План работы / Project plan', font=font(46), fill='black')
    paragraphs = [
        '1. Подготовить документы к 25 октября 2026 года.',
        '2. Проверить сумму договора: 125 480 рублей.',
        '3. Ответственный: Иван Петров. Телефон: 123-45-67.',
        '4. Сохранить оригиналы и подписанные копии.',
    ]
    for i, line in enumerate(paragraphs):
        draw.text((100, 280 + i * 160), line, font=font(32), fill='black')
    draw.text((100, 1300), 'Примечание: номер заявки 904172, срок 15 дней.', font=font(24), fill='black')
    return page


def resize(image, prompt):
    cap = {PAGE: 2097152, LAYOUT: 1048576}.get(prompt, 4194304)
    area = image.width * image.height
    scale = min(1, (cap / area) ** .5) if area >= 50176 else (50176 / area) ** .5
    return image.resize(tuple(max(28, round(v * scale / 28) * 28) for v in image.size))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('--server', '--model', '--mmproj'):
        parser.add_argument(flag, required=True)
    parser.add_argument('--quantized')
    args = parser.parse_args()
    verify(args)
    out = ROOT / 'build/surya-performance'
    out.mkdir(parents=True, exist_ok=True)
    page, text = invoice(), document()
    page.save(out / 'invoice.png')
    text.save(out / 'text.png')
    results = []

    def run(client, image, prompt, label, tokens=8192, legacy=False):
        result = ask(client, image if legacy else resize(image, prompt), prompt, label, tokens)
        results.append(result)
        save(out / (label + '.json'), result)
        return result['response']['choices'][0]['message']['content']

    def check_pages(client, prefix):
        full = run(client, page, PAGE, prefix + '-invoice')
        assert all(s in full for s in ['Счёт', 'Invoice', 'Бумага', '500', '100', '600', 'Итого']), full
        full = run(client, text, PAGE, prefix + '-text')
        assert all(s in full for s in ['25 октября 2026', '125', '480', 'Иван Петров', '904172', '15 дней']), full

    with session(args, out / 'f16-fast.log') as client:
        check_pages(client, 'f16')
        header = run(client, page.crop((40, 80, 650, 150)), BLOCK, 'f16-small-block', tokens=256)
        assert 'Invoice' in header and 'Счёт' in header, header

    with session(args, out / 'f16-legacy.log', legacy=True) as client:
        layout = json.loads(run(client, page, LAYOUT, 'legacy-layout', tokens=3072, legacy=True))
        assert any(b['label'] == 'Table' for b in layout), layout
        for i, block in enumerate(layout):
            if block['label'] in ['Image', 'Figure', 'Diagram', 'Blank-Page']:
                continue
            box = [float(v) for v in block['bbox'].split()]
            assert len(box) == 4 and all(0 <= v <= 1000 for v in box), box
            crop = page.crop(tuple(round(v * page.size[j % 2] / 1000) for j, v in enumerate(box)))
            run(client, crop, BLOCK, 'legacy-block-' + str(i), tokens=4096, legacy=True)

    if args.quantized:
        with session(args, out / 'q8-fast.log', quantized=args.quantized) as client:
            check_pages(client, 'q8')
    save(out / 'results.json', results)
    print('Real VLM quality/performance checks passed. Results in', out, flush=True)


if __name__ == '__main__':
    main()
