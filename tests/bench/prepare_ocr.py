#!/usr/bin/env python3
"""Restore the public OCR comparison inputs into build/, never into app assets."""
import argparse
import json
from pathlib import Path
import sys
import yaml

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
from pinned_download import fetch, matches  # noqa: E402


def prepare(target, pairs, fonts):
    pins = json.loads(Path(__file__).with_name("ocr-candidates.json").read_text(encoding="utf8"))
    reference = target / "reference"
    for spec in pins["v5"]["models"]:
        fetch(spec["url"], reference / spec["name"], spec["sha256"], spec["bytes"])
    vocab = yaml.safe_load((reference / "rec.yml").read_text(encoding="utf8"))
    chars = vocab["PostProcess"]["character_dict"]
    (reference / "characters.txt").write_bytes(("\n".join(chars) + "\n").encode())
    for spec in pins["v5"]["files"]:
        if not matches(reference / spec["name"], spec["sha256"], spec["bytes"]):
            raise ValueError("Inconsistent OCR reference " + spec["name"])
    for key in sorted({k for pair in pairs for k in pair.split("-")} - {"v5"}):
        spec = pins[key]
        dest = target / key
        fetch(spec["url"], dest / "inference.onnx", spec["sha256"], spec["bytes"])
        fetch(spec["url"].removesuffix(".onnx") + ".yml", dest / "inference.yml", spec["yamlSha256"])
    if fonts:
        for key, spec in pins["fonts"].items():
            fetch(spec["url"], target / "fonts" / (key + ".ttf"), spec["sha256"])
    print("Verified OCR comparison inputs", target, flush=True)


if __name__ == "__main__":
    choices = [d + "-" + r for d in ("v5", "dt", "ds") for r in ("v5", "rc", "rt", "rs", "rm", "re", "rev6", "res6")]
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=ROOT / "build/bench/ocr-assets")
    parser.add_argument("--names", nargs="+", choices=choices, default=choices)
    parser.add_argument("--without-fonts", action="store_true")
    args = parser.parse_args()
    prepare(args.out, args.names, not args.without_fonts)
