#!/usr/bin/env python3
"""Local OCR comparison using the real JVM detector, reading order and CTC decoder.

Uses no camera, private material or network. Inputs and output are paths below
build/ by convention. See tests/bench/README.md for the candidate layout.
"""
import argparse
from io import BytesIO
import itertools
import json
import os
from pathlib import Path
import re
import shutil
import statistics
import subprocess
import sys
import unicodedata

import PIL
from PIL import Image, ImageDraw, ImageFilter, ImageFont
import yaml

from host_compare import ASSETS, HERE, JVM, ORT, ROOT, verified

sys.path.insert(0, str(ROOT / "scripts"))
from inference_fixture import FORM, write_ocr_form, write_ocr_page  # noqa: E402

ROWS = {
    "ru": [
        ["Счёт на оплату 7031", "Заказ от 14.12.2026", "Офис на Лесной, 12",
         "Доставка в пятницу", "Сумма 18500 рублей", "Остаток 2950,75 руб."],
        ["Встреча отдела продаж", "Начало в 09:45", "Секция Б, этаж 3",
         "Ответит Илья Орлов", "Отчёт нужен к 17 мая", "Бюджет 42000 рублей"],
        ["Товарный чек 5028", "Кофе молотый 310,50", "Зелёный чай 120,25",
         "Оплата картой", "Итого 430,75 руб.", "Спасибо за покупку!"],
    ],
    "en": [
        ["Invoice number 7031", "Order on 14.12.2026", "West Avenue, 12",
         "Delivery on Friday", "Amount 18500 euros", "Balance 2950.75 EUR"],
        ["Sales team meeting", "Starting at 09:45", "Section B, floor 3",
         "Contact Jane Smith", "Report due by May 17", "Budget is 42000 EUR"],
        ["Sales receipt 5028", "Ground coffee 310.50", "Green tea 120.25",
         "Credit card payment", "Total 430.75 EUR", "Thanks for shopping!"],
    ],
}
PAGE = ["Москва 2026", "Pocket notes", "Привет мир", "Hello world",
        "Бюджет 12500", "Project 42", "Русский текст", "English text"]


def read(path):
    return json.loads(path.read_text(encoding="utf8"))


def save(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf8")


def render(font_path, rows, variant):
    size, angle = [(40, 0), (31, 5), (23, -6)][variant]
    paper, ink = (212, 111) if variant == 2 else (247, 27)
    image = Image.new("L", (860, 560), paper)
    draw = ImageDraw.Draw(image)
    font = ImageFont.truetype(str(font_path), size)
    for i, row in enumerate(rows):
        at = (78, 57 + 74 * i)
        left, top, right, bottom = draw.textbbox(at, row, font=font)
        assert min(left, top, 860 - right, 560 - bottom) > 40
        draw.text(at, row, font=font, fill=ink)
    if angle:
        image = image.rotate(angle, resample=Image.Resampling.BICUBIC, fillcolor=paper)
    if variant == 2:
        image = image.filter(ImageFilter.GaussianBlur(.55))
        with BytesIO() as encoded:
            image.save(encoded, format="JPEG", quality=60)
            image = Image.open(encoded).copy()
    return image


# Distinct from the five-font screen. The paper gradient, column gaps, small
# print and mixed-script identifiers exercise full-page output in reading order.
RECEIPTS = {
    "ru": [
        ("Чек продажи", "870042"), ("Касса 07", "15:32"), ("Бумага для принтера", "610,00"),
        ("Маркер синий", "80,50"), ("Стикеры", "236,30"), ("Папка для бумаг", "152,00"),
        ("Тетрадь в клетку", "49,00"), ("Сумма по чеку", "1127,80"), ("Скидка", "120,00"),
        ("Всего", "1007,80"), ("Карта", "1007,80"), ("Сдача", "0,00"),
    ],
    "en": [
        ("Sales receipt", "870042"), ("Register 07", "15:32"), ("Printer paper", "610.00"),
        ("Blue marker", "80.50"), ("Sticky notes", "236.30"), ("Document folder", "152.00"),
        ("Grid notebook", "49.00"), ("Order subtotal", "1127.80"), ("Discount", "120.00"),
        ("Grand total", "1007.80"), ("Credit card", "1007.80"), ("Change", "0.00"),
    ],
}
PARAGRAPHS = {
    "ru": [
        "План работы отдела на апрель", "Пилот начнётся 05.04.2027 в 10:15.",
        "Вход со стороны Северной улицы.", "Проверяем стенд DL-42 в зале 306.",
        "Ключи получит Алёна Миронова.", "Первые 18 коробок уже на складе.",
        "Вторая партия прибудет в четверг.", "Погрузка займёт около 35 минут.",
        "Бюджет увеличен на 4950 рублей.", "Партнёр заберёт образцы в 14:30.",
        "Отчёт нужно прислать до 19 апреля.", "Резервную дату ещё не утвердили.",
    ],
    "en": [
        "April team schedule", "The pilot starts on 05.04.2027 at 10:15.",
        "Use the entrance on North Street.", "Test stand DL-42 in room 306.",
        "Jane Green will collect the keys.", "The first 18 boxes are in storage.",
        "The next shipment arrives Thursday.", "Allow about 35 minutes for loading.",
        "The budget increased by 4950 euros.", "Samples will be picked up at 14:30.",
        "Please send the report by April 19.", "The backup date is still pending.",
    ],
}


def holdout(out, fonts):
    pages = {}
    for lang in RECEIPTS:
        for style, path in fonts.items():
            if style == "caveat":
                continue
            for layout in ("receipt", "notes"):
                for variant, angle in enumerate((0, -4 if layout == "receipt" else 5)):
                    receipt = layout == "receipt"
                    rows = RECEIPTS[lang] if receipt else [[s] for s in PARAGRAPHS[lang]]
                    width, height = (780 if receipt else 1024), 768
                    image = Image.linear_gradient("L").resize((width, height)).point(
                        lambda x: (186 + x * .2) if variant else 252)
                    draw = ImageDraw.Draw(image)
                    font = ImageFont.truetype(str(path), 20 if variant else 31)
                    for i, row in enumerate(rows):
                        for x, value in zip((78, 541), row):
                            at = (x, 64 + 54 * i)
                            left, top, right, bottom = draw.textbbox(at, value, font=font)
                            assert min(left, top, width-right, height-bottom) > 42
                            draw.text(at, value, font=font, fill=68 if variant else 20)
                    if variant:
                        image = image.rotate(angle, resample=Image.Resampling.BICUBIC, fillcolor=215)
                        with BytesIO() as buf:
                            image.save(buf, format="JPEG", quality=55)
                            image = Image.open(buf).copy()
                    key = f"{lang}-{style}-{layout}-{variant}.png"
                    image.save(out / key)
                    pages[key] = {"language": lang, "font": style, "variant": variant, "layout": layout,
                                  "lines": list(itertools.chain.from_iterable(rows))}
    return pages


# Independent final check. Printed cards on shaded paper with a perspective
# transform and JPEG artifacts. Still synthetic, with no optical camera involved.
CARDS = {
    "ru": [
        ["ОТДЕЛ КАЧЕСТВА", "Протокол от 08.06.2027", "Кабинет 405, этаж 4",
         "Срок проверки 18 дней", "Площадка Маяк, зал 2", "Шифр партии AB-6835",
         "Начало смены в 08:20", "Окончание в 16:35", "Масса брутто 35,40 кг",
         "Количество 105 шт.", "Приёмку ведёт Ирина Белова", "Документ составлен в двух копиях"],
        ["Счёт 8801", "Сервисный центр", "Улица Береговая, 97", "Дата 07.11.2027",
         "Настройка сети 1250,00", "Доставка 240,50", "Кабель 325,00",
         "Скидка 110,00", "Итого 1705,50 руб.", "Оплата картой в 17:21",
         "Гарантия 21 день", "Благодарим за покупку!"],
    ],
    "en": [
        ["QUALITY CONTROL", "Report from 08.06.2027", "Office 405, floor 4",
         "Review period 18 days", "Lakeview site, room 2", "Batch code AB-6835",
         "Shift starts at 08:20", "Finish at 16:35", "Gross weight 35.40 kg",
         "Quantity 105 pcs.", "Supervisor Alice Baker", "The report is issued in two copies"],
        ["Bill 8801", "Customer service", "Harbor Street, 97", "Date 07.11.2027",
         "Network setup 1250.00", "Delivery 240.50", "Extension cable 325.00",
         "Discount 110.00", "Total 1705.50 USD", "Card payment at 17:21",
         "Warranty 21 days", "Thank you for shopping!"],
    ],
}


def perspective(out, fonts):
    pages = {}
    for lang, cards in CARDS.items():
        for style, path in fonts.items():
            if style == "caveat":
                continue
            for card, lines in enumerate(cards):
                for variant in (0, 1):
                    image = Image.linear_gradient("L").resize((940, 872)).rotate(25, fillcolor=176)
                    image = image.point(lambda x: int(149 + x * .37))
                    draw = ImageDraw.Draw(image)
                    font = ImageFont.truetype(str(path), (31, 26)[variant])
                    for i, line in enumerate(lines):
                        at = 98, 90 + 57 * i
                        box = draw.textbbox(at, line, font=font)
                        assert box[2] < image.width - 90
                        draw.text(at, line, font=font, fill=(17, 73)[variant])
                    sign = 1 if variant == 0 else -1
                    transform = (1.02, sign*.069, -sign*26, sign*-.069, 1, sign*26,
                                 sign*.000061, -sign*.000038)
                    image = image.transform(image.size, Image.Transform.PERSPECTIVE, transform,
                                            resample=Image.Resampling.BICUBIC, fillcolor=185)
                    if variant:
                        image = image.filter(ImageFilter.GaussianBlur(.74))
                    key = f"{lang}-{style}-{card}-{variant}.jpg"
                    image.convert("RGB").save(out / key, quality=(76, 43)[variant])
                    pages[key] = {"language": lang, "font": style, "variant": variant,
                                  "layout": "notes" if card == 0 else "receipt", "lines": lines}
    return pages


def fixtures(out, pins, directory, held_out, camera):
    pages = {}
    font = ASSETS / "fonts/Manrope.ttf"
    fonts = {"manrope": font}
    for key, spec in pins["fonts"].items():
        fonts[key] = verified(directory / f"fonts/{key}.ttf", spec["sha256"])
    if held_out or camera:
        pages = perspective(out, fonts) if camera else holdout(out, fonts)
        save(out / "pages.json", pages)
        return pages
    for lang, cases in ROWS.items():
        for style, path in fonts.items():
            for n, rows in enumerate(cases):
                key = f"{lang}-{style}-{n}.png"
                render(path, rows, n).save(out / key)
                pages[key] = {"language": lang, "font": style, "variant": n, "lines": rows}
    for idx, angle in enumerate((0, -6, 6)):
        path = out / f"android-{idx}.gray"
        if angle:
            write_ocr_form(path, font, angle)
        else:
            write_ocr_page(path, font)
        key = f"android-{idx}.png"
        # ImageIO applies a colour-space transform to gray PNGs on getRGB().
        # Use RGB containers to preserve the exact Android sample intensities.
        Image.frombytes("L", (1120, 720), path.read_bytes()).convert("RGB").save(out / key)
        pages[key] = {"language": "both", "font": "manrope", "variant": idx,
                      "lines": list(itertools.chain.from_iterable(FORM)) if angle else PAGE}
    save(out / "pages.json", pages)
    return pages


def models(args, pins, name):
    out = args.out / name
    out.mkdir(parents=True, exist_ok=True)
    if name in ("mobile", "english"):
        manifest = read(ASSETS / "ocr/manifest.json")
        for spec in manifest["files"]:
            if spec["name"] != "det.onnx" and spec["name"].startswith("english") != (name == "english"):
                continue
            source = verified(args.mobile / spec["name"], spec["sha256"])
            shutil.copyfile(source, out / spec["name"])
        return out
    # Keep the reference pair pinned when the app manifest changes.
    originals = pins["v5"]["files"]
    files = {p["name"]: verified(args.models / p["name"], p["sha256"]) for p in originals}
    for key, filename in zip(name.split("-"), ("det.onnx", "rec.onnx"), strict=True):
        if key == "v5":
            shutil.copyfile(files[filename], out / filename)
            if filename == "rec.onnx":
                shutil.copyfile(files["characters.txt"], out / "characters.txt")
            continue
        pin = pins[key]
        path = args.candidates / key
        shutil.copyfile(verified(path / "inference.onnx", pin["sha256"]), out / filename)
        config = verified(path / "inference.yml", pin["yamlSha256"])
        if filename == "rec.onnx":
            chars = yaml.safe_load(config.read_text(encoding="utf8"))["PostProcess"]["character_dict"]
            assert all(c and "\n" not in c and "\r" not in c for c in chars)
            (out / "characters.txt").write_bytes(("\n".join(chars) + "\n").encode())
    return out


def normalized(lines):
    return unicodedata.normalize("NFC", " ".join(" ".join(lines).split()))


def edits(a, b):
    prev = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        row = [i]
        for j, y in enumerate(b, 1):
            row.append(min(prev[j] + 1, row[j - 1] + 1, prev[j - 1] + (x != y)))
        prev = row
    return prev[-1]


def score(observed, pages):
    by_name = {row["case"]: row for row in observed if not row["cold"]}
    assert list(by_name) == list(pages) and len(observed) == len(pages) + 1
    result = {"coldMs": round(observed[0]["ms"], 2)}
    if any(row["rejected"] for row in observed):
        raise ValueError("Rejected synthetic page")
    for name, match in (
        ("print", lambda p: p["language"] != "both" and p["font"] != "caveat"),
        ("ru", lambda p: p["language"] == "ru" and p["font"] != "caveat"),
        ("en", lambda p: p["language"] == "en" and p["font"] != "caveat"),
        ("cursive", lambda p: p["font"] == "caveat"),
        ("android", lambda p: p["language"] == "both"),
        ("receipt", lambda p: p.get("layout") == "receipt"),
        ("notes", lambda p: p.get("layout") == "notes"),
    ):
        samples = [key for key, page in pages.items() if match(page)]
        if not samples:
            continue
        chars = errors = compact = compact_errors = exact = exact_numbers = 0
        for key in samples:
            text = normalized(pages[key]["lines"])
            output = normalized(by_name[key]["lines"])
            errors += edits(text, output)
            chars += len(text)
            exact += int(text == output)
            # A missing separator in a date, price or time also fails the page.
            pattern = r"\d+(?:[.,:]\d+)*"
            exact_numbers += int(re.findall(pattern, text) == re.findall(pattern, output))
            compact += len(text.replace(" ", ""))
            compact_errors += edits(text.replace(" ", ""), output.replace(" ", ""))
        result[name] = {
            "pages": len(samples), "chars": chars, "errors": errors,
            "cer": round(100 * errors / chars, 3),
            "cerWithoutSpaces": round(100 * compact_errors / compact, 3),
            "exactPages": exact, "exactNumericPages": exact_numbers,
            **{k: round(statistics.median(by_name[key][k] for key in samples), 2)
               for k in ("ms", "detectionMs")},
        }
    return result


def runner(args):
    out = args.out / "classes"
    out.mkdir(exist_ok=True)
    jar = verified(args.jar, read(ROOT / "distribution/test-deps.lock.json")["json"]["sha256"])
    cp = os.pathsep.join(map(str, [out, jar, verified(args.ort, ORT)]))
    src = args.engine / "app/src/main/java/dev/pocketllama/photo"
    classes = ["Engine", "Raster", "BatchPolicy", "Geometry"]
    if (src / "OcrComponents.java").is_file():
        classes.append("Components")
    subprocess.run(["javac", "--release", "11", "-encoding", "UTF-8", "-d", out, "-cp", cp,
                    *(src / f"Ocr{x}.java" for x in classes), HERE / "mobile/PageOcrProbe.java"],
                   check=True)
    return [args.java21, *JVM, "-cp", cp, "dev.pocketllama.photo.PageOcrProbe"]


def main():
    pairs = [d + "-" + r for d in ("v5", "dt", "ds") for r in ("v5", "rc", "rt", "rs", "rm", "re", "rev6", "res6")]
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--mobile", type=Path, default=ASSETS / "ocr", help="Verified application assets")
    p.add_argument("--models", type=Path, default=ROOT / "build/bench/ocr-assets/reference")
    p.add_argument("--candidates", type=Path, default=ROOT / "build/bench/ocr-assets")
    p.add_argument("--out", type=Path, default=ROOT / "build/bench/ocr")
    p.add_argument("--jar", type=Path, default=ROOT / "build/test-deps/json.jar")
    p.add_argument("--java21", default="java")
    p.add_argument("--ort", type=Path, required=True)
    p.add_argument("--trials", type=int, default=1)
    p.add_argument("--engine", type=Path, default=ROOT, help="Trusted app source tree to compile")
    p.add_argument("--hard-root", type=Path, help="Local ru-ocr-benchmark-hard directory")
    p.add_argument("--sroie-file", type=Path, help="Local SROIE test parquet")
    subset = p.add_mutually_exclusive_group()
    subset.add_argument("--receipts", choices=["sample", "full"], help="Scanned English receipts")
    subset.add_argument("--hard", choices=["sample", "full"], help="Metrika Labs stress pages")
    subset.add_argument("--perspective", action="store_true", help="Shaded and perspective-warped print")
    subset.add_argument("--holdout", action="store_true", help="Dense 12-line notes and two-column receipts")
    p.add_argument("--names", nargs="+", choices=["mobile", "english"] + pairs, default=["mobile"])
    args = p.parse_args()
    modes = {"mobile", "english"}
    if modes.intersection(args.names) and not modes.issuperset(args.names):
        p.error("Compare the mobile engine separately from single-recognizer pairs")
    if not modes.intersection(args.names) and args.engine.resolve() == ROOT:
        p.error("Use --engine with the single-recognizer source tree for named pairs")
    if args.trials < 1:
        p.error("positive --trials required")
    if args.hard:
        if not args.hard_root:
            p.error("--hard-root required for --hard")
        args.out = args.out / ("hard-" + args.hard)
    elif args.receipts:
        if not args.sroie_file:
            p.error("--sroie-file required for --receipts")
        args.out = args.out / ("receipts-" + args.receipts)
    elif args.holdout:
        args.out = args.out / "holdout"
    elif args.perspective:
        args.out = args.out / "perspective"
    args.out.mkdir(exist_ok=True, parents=True)
    pins = read(HERE / "ocr-candidates.json")
    if args.hard:
        import ocr_hard
        pages = ocr_hard.fixtures(args.hard_root, args.out, args.hard)
    elif args.receipts:
        import ocr_receipts
        pages = ocr_receipts.fixtures(args.sroie_file, args.out, args.receipts)
    else:
        pages = fixtures(args.out, pins, args.candidates, args.holdout, args.perspective)
    command = runner(args)
    reports = []
    names = args.names
    for trial in range(1, args.trials + 1):
        for name in names:
            path = models(args, pins, name)
            mode = ["--english"] if name == "english" else []
            with (path / f"runtime-{trial}.log").open("wb") as log:
                observed = subprocess.check_output([*command, *mode, path, *(args.out / key for key in pages)],
                                                   stderr=log)
            rows = [json.loads(line) for line in observed.splitlines() if line.startswith(b"{")]
            if args.receipts:
                result = ocr_receipts.score(rows, pages, normalized)
            else:
                save(path / f"observed-{trial}.json", rows)
                result = ocr_hard.score(rows, pages, normalized) if args.hard else score(rows, pages)
            reports.append({"trial": trial, "name": name, **result})
            save(args.out / "report.json", {"pillow": PIL.__version__, "trials": reports})
            print(trial, name, result["print"], flush=True)
        names = names[1:] + names[:1]  # rotate candidate order across trials


if __name__ == "__main__":
    main()
