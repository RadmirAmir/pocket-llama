#!/usr/bin/env python3
"""Strict layout, geometry and cropped text in the original 1024-token image profile."""
import argparse
import json

from surya_fixture import BLOCK, LAYOUT, ROOT, TABLE, ask, invoice, save, session, verify

LABELS = [
    'Caption', 'Footnote', 'Equation-Block', 'List-Group', 'Page-Header', 'Page-Footer', 'Image',
    'Section-Header', 'Table', 'Text', 'Complex-Block', 'Code-Block', 'Form', 'Table-Of-Contents',
    'Figure', 'Chemical-Block', 'Diagram', 'Bibliography', 'Blank-Page',
]


def schema(table=False):
    fields = {
        'label': {'type': 'string', 'enum': ['Row', 'Col'] if table else LABELS},
        'bbox': {'type': 'string', 'pattern': '^[0-9]{1,4} [0-9]{1,4} [0-9]{1,4} [0-9]{1,4}$'},
    }
    if not table:
        fields['count'] = {'type': 'integer', 'minimum': 0, 'maximum': 10000}
    return {
        'type': 'array', 'maxItems': 200, 'items': {
            'type': 'object', 'properties': fields, 'required': list(fields), 'additionalProperties': False,
        },
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for flag in ('--server', '--model', '--mmproj'):
        parser.add_argument(flag, required=True)
    args = parser.parse_args()
    verify(args)
    output = ROOT / 'build/surya-live'
    output.mkdir(parents=True, exist_ok=True)
    page = invoice()
    page.save(output / 'page.png')
    crop = page.crop((45, 295, 855, 705))
    crop.save(output / 'table.png')

    with session(args, output / 'native.log', legacy=True) as client:
        def run(image, prompt, name, **options):
            result = ask(client, image, prompt, name, **options)['response']
            save(output / (name + '.json'), result)
            return result['choices'][0]['message']['content']

        layout = json.loads(run(page, LAYOUT, 'layout', schema=schema()))
        assert any(x['label'] == 'Table' for x in layout), layout
        grid = json.loads(run(crop, TABLE, 'table', schema=schema(True)))
        assert sum(x['label'] == 'Row' for x in grid) == 4, grid
        assert sum(x['label'] == 'Col' for x in grid) == 3, grid
        ocr = run(crop, BLOCK, 'ocr')
        assert all(s in ocr for s in ['Бумага', '500', '100', '600', 'Итого']), ocr
        header = run(page.crop((40, 80, 650, 150)), BLOCK, 'header', tokens=256)
        assert 'Invoice' in header and 'Счёт' in header, header
        print('Surya strict layout, 4x3 table structure, Russian table OCR and 256-token block passed')


if __name__ == '__main__':
    main()
