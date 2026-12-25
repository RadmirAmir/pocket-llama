"""Whole-page SROIE receipt probe. Output only aggregate metrics.

ICDAR 2019 Robust Reading Challenge on Scanned Receipts OCR and Information
Extraction, Huang et al., CC BY 4.0. jsdnrs' HF conversion and additions.
https://huggingface.co/datasets/jsdnrs/ICDAR2019-SROIE/tree/bffe40c26759f3376ec2b3ae9031dbba54cd587c
"""
from collections import Counter
from io import BytesIO
import re
import statistics

from PIL import Image

from host_compare import verified
from ocr_hard import fit

DIGEST = "04f8f31b45944cc6e6459a7a95c851a721fc93ffec0a5c29ece9ded734a684c2"
# No price rounding or fuzzy matching. Ignore currency prefixes, keep the sign.
VALUE = re.compile(r"(?<![\d.,+-])[+-]?\d+(?:,\d{3})*\.\d{1,2}(?!\d)")


def fixtures(source, out, subset):
    import pyarrow.parquet as pq
    file = pq.ParquetFile(verified(source, DIGEST))
    pages = {}
    index = 0
    for batch in file.iter_batches(batch_size=8, columns=["image", "entities", "words"]):
        for row in batch.to_pylist():
            calibration = index % 10 == 0
            index += 1
            if subset == "sample" and not calibration:
                continue
            key = f"{index:04d}.png"
            with Image.open(BytesIO(row["image"]["bytes"])) as image:
                size = fit(*image.size)
                if image.size != size:
                    image = image.resize(size, Image.Resampling.LANCZOS)
                image.convert("RGB").save(out / key, compress_level=1)
            amounts = VALUE.findall(row["entities"]["total"])
            if len(amounts) != 1 or not row["words"]:
                raise ValueError(f"Expected region text and one total in row {index}")
            pages[key] = dict(sample=calibration, words=row["words"], total=amounts[0])
    if index != 361:
        raise ValueError("Unexpected number of receipts")
    return pages


def measure(page, output, normalize):
    # Human region order can differ from reading order. Compare bags of tokens
    # per page, including multiplicities. Do not match a price on another receipt.
    source = normalize(page["words"]).upper()
    scan = normalize(output["lines"]).upper()
    ref, got = Counter(source.split()), Counter(scan.split())
    return dict(rejected=int(output["rejected"]), reference=ref.total(), predicted=got.total(),
                correct=(ref & got).total(), amountPresent=int(page["total"] in VALUE.findall(scan)),
                ms=output["ms"], detectionMs=output["detectionMs"])


def score(observed, pages, normalize):
    if ([row["case"] for row in observed[1:]] != list(pages) or not observed[0]["cold"]
            or any(row["cold"] for row in observed[1:])):
        raise ValueError("Unexpected receipt count or order")
    groups = {}
    for output in observed[1:]:
        page = pages[output["case"]]
        entry = measure(page, output, normalize)
        for group in ("print", "sample" if page["sample"] else "held"):
            groups.setdefault(group, []).append(entry)
    result = {"coldMs": round(observed[0]["ms"], 2)}
    for group, rows in groups.items():
        totals = {k: sum(row[k] for row in rows)
                  for k in ("rejected", "reference", "predicted", "correct", "amountPresent")}
        denom = totals["reference"] + totals["predicted"]
        result[group] = {
            "pages": len(rows), **totals,
            "tokenF1": round(200 * totals["correct"] / denom, 3),
            **{k: round(statistics.median(row[k] for row in rows), 2)
               for k in ("ms", "detectionMs")},
        }
    return result
