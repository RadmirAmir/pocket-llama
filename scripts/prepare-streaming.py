#!/usr/bin/env python3
"""Restore the exact ONNX graphs for local GigaAM RNN-T and FASTDIAR Medium."""
import json
from pathlib import Path
from pinned_download import fetch

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app/src/main/assets/streaming"


def main():
    manifest = json.loads((ASSETS / "manifest.json").read_text())
    for entry in manifest["files"]:
        name = entry["name"]
        if Path(name).name != name:
            raise ValueError("Unexpected model filename")
        fetch(manifest["sources"][entry["source"]] + name, ASSETS / name,
              entry["sha256"], entry["bytes"], timeout=180)
        print("Verified", name, entry["bytes"])


if __name__ == "__main__":
    main()
