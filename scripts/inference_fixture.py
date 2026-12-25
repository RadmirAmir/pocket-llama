"""The same generated, bilingual OCR page on Android and the desktop CPU runner."""
from PIL import Image, ImageDraw, ImageFont


def write_ocr_page(path, font_file):
    page = Image.new('L', (1120, 720), 255)
    draw = ImageDraw.Draw(page)
    font = ImageFont.truetype(str(font_file), 44)
    rows = ['Москва 2026', 'Pocket notes', 'Привет мир', 'Hello world',
            'Бюджет 12500', 'Project 42', 'Русский текст', 'English text']
    for i, text in enumerate(rows):
        draw.text((64, 22 + i * 80), text, font=font, fill=0)
    path.write_bytes(page.tobytes())
