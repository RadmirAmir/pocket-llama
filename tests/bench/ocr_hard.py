"""Pinned, local Russian OCR stress test. Neither images nor output texts belong in git."""
import hashlib
import math
import statistics

from PIL import Image

from host_compare import verified

# Metrika Labs, vladlinv. Apache 2.0. Pinned at 35c69fc442c92fd9d208e74ac679b8989cea2751
# https://huggingface.co/datasets/metrika-labs/ru-ocr-benchmark-hard
ANNOTATIONS = "7720cc978c6ec1cda4e2e768574920c566f605c639edd378e19400b753fcb95b"
MANIFESTS = {
    "sample": "93b0ab00725b3fa3dff0851f61f1cd9cc0a5b2579cf5739de2e3e2781af08a53",
    "full": "7033816077540dfa96a9813881d2c8c289e81ea3989cb8d5be1e1a4b6801a4ab",
}
# Every fifth source in metadata order. The 26th source has ID 51.
SAMPLE = {1, 6, 11, 16, 21, 51}


def fit(w, h):
    # Mirror ScanGeometry.fit. Pillow's JPEG decode and resampling are host-specific.
    limit = 12_000_000
    scale = min(1, 4096 / max(w, h), math.sqrt(limit / (w * h)))
    w, h = max(1, int(w * scale + .5)), max(1, int(h * scale + .5))
    if w * h > limit:
        if w >= h:
            w = limit // h
        else:
            h = limit // w
    return w, h


def fixtures(source, out, subset):
    import pyarrow.parquet as pq
    directory = source / "pages"
    annotations = verified(directory / "metadata.parquet", ANNOTATIONS)
    rows = pq.read_table(annotations, columns=["file_name", "source_page_id", "variant", "text"])
    pairs, manifest = [], hashlib.sha256()
    for number, row in enumerate(rows.to_pylist(), 1):
        if subset == "sample" and int(row["source_page_id"]) not in SAMPLE:
            continue
        path = directory / "images" / f"{number:04d}.jpg"
        if row["file_name"] != "images/" + path.name:
            raise ValueError("Unexpected image order")
        with path.open("rb") as image:
            manifest.update(hashlib.file_digest(image, "sha256").hexdigest().encode("ascii"))
        pairs.append((row, path))
    if manifest.hexdigest() != MANIFESTS[subset]:
        raise ValueError("Image set differs from the pinned files")
    pages = {}
    for row, path in pairs:
        with Image.open(path) as image:
            size = fit(*image.size)
            key = path.stem + ".png"
            if size != image.size:
                image = image.resize(size, Image.Resampling.LANCZOS)
            image.convert("RGB").save(out / key, compress_level=1)
        pages[key] = {"variant": row["variant"], "lines": [row["text"]],
                      "sample": int(row["source_page_id"]) in SAMPLE}
    return pages


def distance(a, b):
    # Bit-parallel Levenshtein distance. Match Unicode code points and preserve reading order.
    if not a:
        return len(b)
    masks = {}
    for i, char in enumerate(a):
        masks[char] = masks.get(char, 0) | (1 << i)
    score = len(a)
    high = 1 << (score - 1)
    positive, negative = -1, 0
    for char in b:
        matches = masks.get(char, 0)
        vertical = matches | negative
        horizontal = (((matches & positive) + positive) ^ positive) | matches
        plus = negative | ~(horizontal | positive)
        minus = positive & horizontal
        score += bool(plus & high) - bool(minus & high)
        plus = (plus << 1) | 1
        minus <<= 1
        positive = minus | ~(vertical | plus)
        negative = plus & vertical
    return score


def numbers(s):
    return "".join(c for c in s if c.isdecimal())


def score(observed, pages, normalize):
    by_name = {row["case"]: row for row in observed if not row["cold"]}
    if list(by_name) != list(pages) or len(observed) != len(pages) + 1:
        raise ValueError("Unexpected page count or order")
    groups = {}
    for key, page in pages.items():
        output = by_name[key]
        expected, actual = normalize(page["lines"]), normalize(output["lines"])
        digits = numbers(expected)
        row = dict(rejected=int(output["rejected"]), chars=len(expected), errors=distance(expected, actual), digits=len(digits),
                   digitErrors=distance(digits, numbers(actual)),
                   ms=output["ms"], detectionMs=output["detectionMs"])
        for group in ("print", page["variant"], "sample" if page["sample"] else "held"):
            groups.setdefault(group, []).append(row)
    result = {"coldMs": round(observed[0]["ms"], 2)}
    for group, rows in groups.items():
        totals = {k: sum(r[k] for r in rows) for k in ("rejected", "chars", "errors", "digits", "digitErrors")}
        result[group] = {
            "pages": len(rows), **totals,
            "cer": round(100 * totals["errors"] / totals["chars"], 3),
            "digitCer": round(100 * totals["digitErrors"] / totals["digits"], 3),
            **{k: round(statistics.median(r[k] for r in rows), 2) for k in ("ms", "detectionMs")},
        }
    return result
