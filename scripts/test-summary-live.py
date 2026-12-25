#!/usr/bin/env python3
"""Run the production summarizer on synthetic meetings or 84-turn videos using a local GGUF."""
import argparse
from contextlib import contextmanager, nullcontext
import http.server
import json
import os
from pathlib import Path
import secrets
import subprocess
import threading

from model_test_host import generation_flags, peak_kib, serve

ROOT = Path(__file__).resolve().parents[1]


@contextmanager
def inject_length(client):
    """Apply one shorter limit to the real authenticated streaming request."""
    calls = []
    # Turn-ID replies often fit in 32 tokens. Force truncation before any complete schema.
    cutoff = 8

    class Proxy(http.server.BaseHTTPRequestHandler):
        timeout = 15

        def do_POST(self):
            if self.path not in ("/apply-template", "/tokenize", "/v1/chat/completions"):
                self.send_error(404)
                return
            self.forward(post=True)

        def do_GET(self):
            if self.path != "/v1/models":
                self.send_error(404)
                return
            self.forward(post=False)

        def forward(self, post):
            auth = self.headers.get("Authorization", "")
            if not secrets.compare_digest(auth.encode(), ("Bearer " + client.key).encode()):
                self.send_error(403)
                return
            body = None
            if post:
                length = self.headers.get("Content-Length", "")
                if not length.isdecimal() or not 0 < int(length) <= 8 * 1024 * 1024:
                    self.send_error(400)
                    return
                body = json.loads(self.rfile.read(int(length)))
                if self.path == "/v1/chat/completions":
                    calls.append(body["max_tokens"])
                    if len(calls) == 1:
                        body["max_tokens"] = cutoff
            with client.stream(self.path, body, timeout=180) as response:
                self.send_response(response.status)
                self.send_header("Content-Type", response.headers.get("Content-Type", "application/json"))
                self.end_headers()
                while data := response.read1(8192):
                    self.wfile.write(data)
                    self.wfile.flush()

        def log_message(self, *args):
            pass

    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Proxy) as proxy:
        worker = threading.Thread(target=proxy.serve_forever, daemon=True)
        worker.start()
        try:
            yield proxy.server_port
        finally:
            proxy.shutdown()
            worker.join()
    if len(calls) < 2 or calls[0] <= cutoff:
        raise AssertionError("Injected native length limit did not exercise recovery")
    print(f"PASS injected {cutoff}-token cutoff recovered, real inference calls={len(calls)}")


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--server", required=True)
    p.add_argument("--model", required=True)
    p.add_argument("--json-jar", required=True)
    p.add_argument("--inject-length", action="store_true", help="Exercise recovery after an 8-token limit")
    p.add_argument("--video-regression", action="store_true", help="Check video content and citation support")
    p.add_argument("--context", type=int)
    p.add_argument("--threads", type=int, default=4)
    p.add_argument("--batch", type=int, default=128)
    p.add_argument("--ubatch", type=int, default=32)
    p.add_argument("--video-fixture", help="Synthetic 84-turn JSON, implies --video-regression")
    p.add_argument("--english", action="store_true", help="Check English meeting decisions, owners and dates")
    p.add_argument("--out", type=Path, default=ROOT / "build/summary-live")
    args = p.parse_args()
    video = bool(args.video_fixture or args.video_regression)
    if args.english and video:
        p.error("--english selects the meeting fixture")
    context = args.context if args.context is not None else (4096 if video else 2048)
    if min(args.threads, args.ubatch) < 1 or args.ubatch > args.batch or context < 512:
        p.error("invalid thread, context or batch size")
    test_class = "VideoSummaryIntegration" if video else "LocalSummaryIntegration"
    build = args.out
    build.mkdir(exist_ok=True, parents=True)
    src = ROOT / "app/src/main/java/dev/pocketllama"
    files = [
        "core/Digests", "core/SseReader", "core/TextAttachment", "core/HttpConnections",
        "core/LoopbackHttp", "core/GgufMetadata", "core/GenerationProfile", "ChatApi",
        "voice/SummarySource", "voice/MeetingEvidence", "voice/MeetingNotes",
        "voice/VideoSummaryEvidence", "voice/LocalSummary",
    ]
    subprocess.run([
        "javac", "--release", "11", "-encoding", "UTF-8", "-cp", args.json_jar, "-d", build,
        *(src / (s + ".java") for s in files), ROOT / "tests/MeetingScenario.java",
        ROOT / "tests" / (test_class + ".java"),
    ], check=True)
    flags = generation_flags(args.model, context, args.threads, args.batch, args.ubatch, summary=True)
    result = "video-summary.md" if video else "english-summary.md" if args.english else "control-summary.md"
    with serve(args.server, flags, build / "server.log") as (client, proc):
        with (inject_length(client) if args.inject_length else nullcontext(client.port)) as port:
            command = ["java", "-Dfile.encoding=UTF-8", "-XX:-UsePerfData", "-cp",
                       str(build) + os.pathsep + args.json_jar, test_class, str(port), build / result, str(context)]
            if args.video_fixture:
                command.append(args.video_fixture)
            elif args.english:
                command.append("en")
            subprocess.run(command, input=(client.key + "\n").encode("ascii"), check=True,
                           timeout=600 if video else 300)
            print("Server peak RSS KiB", peak_kib(proc))


if __name__ == "__main__":
    main()
