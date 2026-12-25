"""Private loopback host for synthetic model tests. No proxy or credentials in process arguments."""

from contextlib import contextmanager
import hashlib
import json
import math
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request


def verify_model(path, pin):
    path = Path(path)
    if path.stat().st_size != pin["bytes"]:
        raise ValueError("Unexpected fixture length for " + path.name)
    with path.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != pin["sha256"]:
            raise ValueError("Unexpected fixture checksum for " + path.name)


def peak_kib(proc):
    if sys.platform == "win32":
        try:
            import psutil
        except ImportError:
            return None
        return psutil.Process(proc.pid).memory_info().peak_wset // 1024
    if sys.platform.startswith("linux"):
        # getrusage(RUSAGE_CHILDREN) reports the largest of all completed children.
        # Query this child while it is alive so the trial order cannot affect the peak.
        for line in Path(f"/proc/{proc.pid}/status").read_text(encoding="ascii", errors="replace").splitlines():
            if line.startswith("VmHWM:"):
                return int(line.split()[1])
    return None


def embed(client, pin, text):
    ids = client.request("/tokenize", {
        "content": text, "add_special": True, "parse_special": False
    })["tokens"]
    assert 0 < len(ids) <= pin["context"]
    response = client.request("/v1/embeddings", {"input": ids, "encoding_format": "float"})
    vector = response["data"][0]["embedding"]
    assert len(vector) == pin["dimensions"] and all(math.isfinite(v) for v in vector)
    assert abs(sum(v * v for v in vector) - 1) < 1e-4
    return vector


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


class Loopback:
    def __init__(self):
        self.http = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
        self.key = secrets.token_hex(32)
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            self.port = sock.getsockname()[1]

    def request(self, route, data=None, timeout=90):
        with self.stream(route, data, timeout) as reply:
            return json.load(reply)

    def stream(self, route, data=None, timeout=90):
        req = urllib.request.Request(
            "http://127.0.0.1:" + str(self.port) + route,
            data=None if data is None else json.dumps(data).encode(),
            headers={"Content-Type": "application/json", "Authorization": "Bearer " + self.key},
        )
        return self.http.open(req, timeout=timeout)


def generation_flags(path, context, threads, batch, microbatch, summary=False):
    """Mirror the portable CPU path in ServerCommand for host-side inference."""
    flags = [
        "--model", str(path), "--alias", "mobile-llama", "--ctx-size", str(context), "--parallel", "1",
        "--kv-unified-per-slot", str(context), "--threads", str(threads), "--threads-batch", str(threads),
        "--batch-size", str(batch), "--ubatch-size", str(microbatch),
        "--cache-ram", "0", "--no-cache-idle-slots", "--ctx-checkpoints", "1",
        "--cache-type-k", "f16", "--cache-type-v", "f16", "--flash-attn", "auto",
        "--load-mode", "mmap", "--no-slots", "--metrics", "--jinja", "--fit", "off",
        "--log-colors", "off", "--log-verbosity", "2",
    ]
    if summary:
        flags.extend(["--reasoning-budget", "0"])
    return flags


@contextmanager
def serve(binary, flags, log_path):
    client = Loopback()
    # Android/Linux can read the ephemeral key from a pipe. Other host runners
    # get a private temporary file which is removed as soon as the loader is ready.
    pipe = os.path.isdir("/proc/self/fd") and os.name == "posix"
    with tempfile.TemporaryDirectory(prefix="pocket-test-") as private, Path(log_path).open("wb") as log:
        key_file = Path(private) / "key"
        if not pipe:
            with key_file.open("x", encoding="ascii", newline="\n") as output:
                output.write(client.key + "\n")
        command = [
            binary, *flags, "--host", "127.0.0.1", "--port", str(client.port),
            "--api-key-file", "/proc/self/fd/0" if pipe else str(key_file),
            "--device", "none", "--offline", "--no-webui",
        ]
        proc = subprocess.Popen(command, stdin=subprocess.PIPE if pipe else subprocess.DEVNULL,
                                stdout=log, stderr=subprocess.STDOUT)
        try:
            if pipe:
                with proc.stdin as stream:
                    stream.write((client.key + "\n").encode("ascii"))
            until = time.monotonic() + 90
            while True:
                if proc.poll() is not None:
                    raise RuntimeError(f"Local engine exited. Check {log_path}")
                try:
                    client.request("/props", timeout=2)
                    break
                except OSError:
                    if time.monotonic() >= until:
                        raise TimeoutError(f"Engine not ready. Check {log_path}") from None
                    time.sleep(.2)
            if not pipe:
                key_file.unlink()
            yield client, proc
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:
                    proc.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()
