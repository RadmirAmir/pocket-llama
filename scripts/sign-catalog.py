#!/usr/bin/env python3
"""Sign a data-only model catalog. Keep the publisher's private RSA key outside the repository."""
import argparse
import base64
import json
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding, rsa


def b64(data):
    return base64.b64encode(data).decode("ascii")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", required=True, type=Path)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--key", type=Path, help="Publisher PEM for network updates")
    mode.add_argument("--snapshot", action="store_true",
                      help="Sign only the APK snapshot with a disposable key")
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--public-key", type=Path)
    args = parser.parse_args()

    paths = [p.resolve() for p in (args.input, args.key, args.output, args.public_key) if p]
    if len(set(paths)) != len(paths):
        parser.error("Input, key and output files must be different")
    if args.snapshot:
        if not args.public_key or args.public_key.resolve().name != "bundled-key.txt":
            parser.error("Use --public-key .../bundled-key.txt for a snapshot")
        key = rsa.generate_private_key(public_exponent=65537, key_size=3072)
    else:
        key = serialization.load_pem_private_key(args.key.read_bytes(), password=None)
    if not isinstance(key, rsa.RSAPrivateKey) or key.key_size < 3072:
        parser.error("Use an RSA private key of at least 3072 bits")

    data = json.loads(args.input.read_text(encoding="utf-8"))
    payload = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    signature = key.sign(payload, padding.PKCS1v15(), hashes.SHA256())
    envelope = {"payload": b64(payload), "signature": b64(signature)}
    args.output.write_text(json.dumps(envelope, separators=(",", ":")) + "\n", encoding="ascii")
    if args.public_key:
        public = key.public_key().public_bytes(
            serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
        args.public_key.write_text(b64(public) + "\n", encoding="ascii")


if __name__ == "__main__":
    main()
