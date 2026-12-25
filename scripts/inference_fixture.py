"""The same generated, bilingual OCR page on Android and the desktop CPU runner."""
from PIL import Image, ImageDraw, ImageFont


FORM = (
    ('Москва 2026', '2010'),
    ('Pocket notes', '3120'),
    ('Привет мир', '4250'),
    ('Hello world', '5360'),
    ('Бюджет 12500', '6470'),
    ('Project 42', '7580'),
)


def write_ocr_form(path, font_file, degrees):
    page = Image.new('L', (1120, 720), 244)
    draw = ImageDraw.Draw(page)
    font = ImageFont.truetype(str(font_file), 42)
    for i, row in enumerate(FORM):
        for x, text in zip((96, 810), row):
            draw.text((x, 81 + i * 90), text, font=font, fill=32)
    result = page.rotate(degrees, resample=Image.Resampling.BICUBIC, fillcolor=244)
    path.write_bytes(result.tobytes())


def write_ocr_page(path, font_file):
    page = Image.new('L', (1120, 720), 255)
    draw = ImageDraw.Draw(page)
    font = ImageFont.truetype(str(font_file), 44)
    rows = ['Москва 2026', 'Pocket notes', 'Привет мир', 'Hello world',
            'Бюджет 12500', 'Project 42', 'Русский текст', 'English text']
    for i, text in enumerate(rows):
        draw.text((64, 22 + i * 80), text, font=font, fill=0)
    path.write_bytes(page.tobytes())
