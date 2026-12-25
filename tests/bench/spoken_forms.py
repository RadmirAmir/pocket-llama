#!/usr/bin/env python3
"""Explore numeric forms in Google's text normalization data (Sproat & Jaitly, 2016), CC BY-SA 4.0.

The labels are automatic Kestrel renderings. A disagreement can be another
valid reading. This is a check of text before tokenization, never an audio score.
"""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import subprocess
import unicodedata

LINES = {"ru": 100007, "en": 100002}
PIN = {
    "ru": {"91": "4db93b28428eaf8ce59711ed769d1fbd4ab7b41d471ac49c165dec98a9150912",
           "99": "b53604e78771f6a8e7a04e6ccb3105e3f7e0f2a39e253ba08098b17ff097933e"},
    "en": {"91": "50289b1741a0d741292a3701a0f55deec1acdec6102cfa220cb81eede211dcf8", "99": "7b31cb4018a001387d780f932083f08a31cbf4df695fbca1fb276b39e05c553f"},
}
CATEGORIES = {"CARDINAL", "DATE", "ORDINAL", "MEASURE", "TELEPHONE", "DECIMAL", "MONEY",
              "FRACTION", "DIGIT", "TIME"}


def numeric_tokens(path, lang, part):
    with path.open("rb") as data:
        sample = b"".join(data.readline() for _ in range(LINES[lang]))
    if hashlib.sha256(sample).hexdigest() != PIN[lang][part]:
        raise ValueError("Input slice differs from the pinned shard")
    rows = [line.split("\t") for line in sample.decode("utf8").splitlines()]

    def neighbor(index):
        if 0 <= index < len(rows):
            row = rows[index]
            if len(row) == 3 and row[0] == "PLAIN" and row[1].isalpha():
                return row[1]
        return ""

    for i, row in enumerate(rows):
        if len(row) != 3:
            continue
        kind, written, expected = row
        if kind not in CATEGORIES or expected in ("<self>", "sil", "") or not re.search("[0-9]", written):
            continue
        # One plain word per side supplies case and grammatical gender.
        # Keep the same unmodified words around the reference.
        left, right = neighbor(i - 1), neighbor(i + 1)
        source, target = (f"{left} {item} {right}".strip() for item in (written, expected))
        if len(source) <= 250:
            yield kind, source, target


def tokens(s):
    s = unicodedata.normalize("NFKC", s).casefold().replace("ё", "е")
    return re.findall(r"[^\W_]+(?:'[^\W_]+)*", s)


def compare(executable, bundle, lang, rows):
    body = "".join(lang + "\t" + source + "\n" for _, source, _ in rows)
    worker = subprocess.run([executable, bundle], input=body, check=True, timeout=180,
                            stdout=subprocess.PIPE, encoding="utf8")
    for row, predictions in zip(rows, worker.stdout.splitlines(), strict=True):
        baseline, current = predictions.split("\t")
        yield (*row, baseline, current)


def summary(items):
    counts = {}
    for kind, _, reference, baseline, current in items:
        expected = tokens(reference)
        before, after = tokens(baseline) == expected, tokens(current) == expected
        for category in ("all", kind):
            counts.setdefault(category, Counter()).update(
                n=1, original=int(before), current=int(after),
                gained=int(after and not before), lost=int(before and not after),
                digitsBefore=int(any(c.isdigit() for c in baseline)),
                digitsAfter=int(any(c.isdigit() for c in current)))
    return counts


def external(name, rows, root):
    """Optional host-only frontends in isolation, before any speech model."""
    if name == "ru":
        import torch
        from runorm import RUNorm
        torch.set_num_threads(2)
        frontend = RUNorm(root=root, device="cpu", onnx=True, threads=2)
    else:
        from wetext import Normalizer
        frontend = Normalizer(lang="en", operator="tn")
    for kind, source, reference in rows:
        yield kind, source, reference, source, str(frontend.normalize(source))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--worker", type=Path)
    parser.add_argument("--reference-worker", type=Path,
                        help="Compare two Pocket builds instead of the built-in Pokka frontend")
    parser.add_argument("--bundle", type=Path)
    parser.add_argument("--external", action="store_true",
                        help="Compare input and standalone RUNorm (ru) or WeText (en)")
    parser.add_argument("--runorm-root", type=Path, help="Parent of the local RUNorm models directory")
    parser.add_argument("--lang", choices=list(LINES), required=True)
    parser.add_argument("--part", choices=["91", "99"], required=True)
    parser.add_argument("--shard", type=Path, required=True)
    args = parser.parse_args()
    rows = list(numeric_tokens(args.shard, args.lang, args.part))
    if args.external:
        if args.reference_worker:
            parser.error("--reference-worker requires a local Pocket build")
        if args.lang == "ru" and args.runorm_root is None:
            parser.error("Select the downloaded weights using --runorm-root")
        results = external(args.lang, rows, args.runorm_root)
    else:
        if not args.worker or not args.bundle:
            parser.error("Select the local Pokka --worker and --bundle or use --external")
        current = compare(args.worker, args.bundle, args.lang, rows)
        if args.reference_worker:
            previous = compare(args.reference_worker, args.bundle, args.lang, rows)
            results = ((*b[:3], a[-1], b[-1]) for a, b in zip(previous, current, strict=True))
        else:
            results = current
    print(json.dumps(summary(results), indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
