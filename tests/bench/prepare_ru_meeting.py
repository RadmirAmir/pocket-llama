#!/usr/bin/env python3
"""Restore the HF tensor layout for the offline Russian meeting experiment.

See the bench README for the source revision and the follow-up GGUF commands.
Only the six exact files are accepted. Never execute code from the model repo.
"""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import struct

import numpy as np

FILES = {
    "tokenizer_config.json": "4d2fc7899270dc76b57a7aa1d5ec3234e6a25934c6e2aea6166f989f1d453892",
    "config.json": "71299c62cbb9019472d82561c23a203d547848c90fbdc8563864fc9ecadc8121",
    "chat_template.jinja": "273d8e0e683b885071fb17e08d71e5f2a5ddfb5309756181681de4f5a1822d80",
    "model.safetensors.index.json": "afab31d617dbbffbdf9859197c1cebe6e19268caa825c562620b3331c813400b",
    "tokenizer.json": "a5cd9732badce41de57e6efce8302930ded1c1188c5f81feb2bd6c24c4a1941f",
    "model.safetensors": "489fa7d2023a75a271fe19076bcac5f8dcf9fd614ea9aa9ef9e5915ee6273b5e"
}


def verify(folder):
    for file, expected in FILES.items():
        with (folder / file).open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                raise ValueError(f"Use the pinned BF16 inputs, mismatch in {file}")


def restore(source, dest):
    verify(source)
    dest.mkdir(parents=True, exist_ok=False)
    config = json.loads((source / "config.json").read_bytes())
    # The text-only MLX export dropped the MTP head.
    config["text_config"]["mtp_num_hidden_layers"] = 0
    (dest / "config.json").write_text(json.dumps(config, indent=2), encoding="utf8")
    for name in ("tokenizer_config.json", "tokenizer.json", "chat_template.jinja"):
        shutil.copyfile(source / name, dest / name)
    with (source / "model.safetensors").open("rb") as inp:
        size, = struct.unpack("<Q", inp.read(8))
        header = json.loads(inp.read(size))
        header.pop("__metadata__", None)
        index = json.loads((source / "model.safetensors.index.json").read_bytes())
        assert len(header) == 320 and set(header) == set(index["weight_map"])

        def raw(a, b):
            inp.seek(8 + size + a)
            data = inp.read(b - a)
            if len(data) != b - a:
                raise EOFError("Incomplete safetensors file")
            return data

        out = {}
        norms = convolutions = cursor = 0
        parts = []
        for name, tensor in sorted(header.items(), key=lambda item: item[1]["data_offsets"][0]):
            assert name.startswith("language_model.model.")
            key = "model.language_model." + name.removeprefix("language_model.model.")
            assert key not in out
            dims, dtype = tensor["shape"], tensor["dtype"]
            a, b = tensor["data_offsets"]
            assert b - a == int(np.prod(dims)) * {"BF16": 2, "F32": 4}[dtype]
            block = None
            if key.endswith(".conv1d.weight"):
                # Transposing the singleton axis only changes the shape.
                assert dims == [6144, 4, 1]
                dims = [6144, 1, 4]
                convolutions += 1
            if key.endswith("norm.weight") and not key.endswith(".linear_attn.norm.weight"):
                # MLX stores the scale. llama.cpp's Qwen converter adds one to
                # the HF RMSNorm offset. Use F32 to avoid another BF16 rounding.
                assert dtype == "BF16" and len(dims) == 1
                scale = (np.frombuffer(raw(a, b), "<u2").astype("<u4") << 16).view("<f4")
                offset = scale - 1
                assert np.allclose(offset + 1, scale, atol=1.e-7, rtol=0)
                block = offset.tobytes()
                dtype = "F32"
                norms += 1
            parts.append((a, b, block))
            end = cursor + (len(block) if block else b - a)
            out[key] = {"shape": dims, "dtype": dtype, "data_offsets": [cursor, end]}
            cursor = end
        assert norms == 61 and convolutions == 18

        meta = json.dumps(dict(__metadata__={"format": "pt"}, **out), separators=(",", ":")).encode()
        meta += b" " * (-len(meta) % 8)
        temp = dest / "model.safetensors.part"
        with temp.open("xb") as sink:
            sink.write(struct.pack("<Q", len(meta)))
            sink.write(meta)
            for a, b, block in parts:
                if block:
                    sink.write(block)
                else:
                    for begin in range(a, b, 2**22):
                        sink.write(raw(begin, min(b, begin + 2**22)))
            assert sink.tell() == 8 + len(meta) + cursor
        temp.rename(dest / "model.safetensors")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bf16", type=Path, help="Pinned MLX BF16 directory")
    parser.add_argument("out", type=Path, help="New, private build directory")
    args = parser.parse_args()
    restore(args.bf16, args.out)
