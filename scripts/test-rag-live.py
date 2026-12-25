#!/usr/bin/env python3
"""Run the locked GGUF on synthetic RU/EN retrieval fixtures using a local CPU."""
import argparse
import json
import math
from pathlib import Path
import platform
import statistics
import sys
import time

from model_test_host import serve, verify_model

ROOT = Path(__file__).resolve().parents[1]


def peak_kib(proc):
    if sys.platform == "win32":
        try:
            import psutil
        except ImportError:
            return None
        return psutil.Process(proc.pid).memory_info().peak_wset // 1024
    import resource
    rss = resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss
    return rss // 1024 if sys.platform == "darwin" else rss


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--server", required=True)
    p.add_argument("--model", required=True)
    p.add_argument("--report", type=Path, default=ROOT / "build/rag-live.json")
    a = p.parse_args()
    pin = json.loads((ROOT / "rag-model.lock.json").read_text(encoding="utf8"))
    fixture = json.loads((ROOT / "tests/fixtures/rag-retrieval.json").read_text(encoding="utf8"))
    verify_model(a.model, pin)
    a.report.parent.mkdir(parents=True, exist_ok=True)
    flags = [
        "--model", a.model, "--embeddings", "--pooling", pin["pooling"],
        "--embd-normalize", "2", "--ctx-size", str(pin["context"]),
        "--batch-size", "2048", "--ubatch-size", "2048",
        "--parallel", "1", "--threads", "3", "--log-verbosity", "0",
    ]
    started = time.perf_counter()
    timings, results = [], []
    with serve(a.server, flags, a.report.with_suffix(".log")) as (client, child):
        load = time.perf_counter() - started

        def embed(text):
            ids = client.request("/tokenize", {
                "content": text, "add_special": True, "parse_special": False
            })["tokens"]
            assert 0 < len(ids) <= pin["context"]
            response = client.request("/v1/embeddings", {"input": ids, "encoding_format": "float"})
            vector = response["data"][0]["embedding"]
            assert len(vector) == pin["dimensions"] and all(math.isfinite(v) for v in vector)
            assert abs(sum(v * v for v in vector) - 1) < 1e-4
            return vector

        vectors = [
            embed(pin["documentPrefix"].format(title=doc["title"]) + doc["text"])
            for doc in fixture["documents"]
        ]
        for item in fixture["queries"]:
            t = time.perf_counter()
            v = embed(pin["queryPrefix"] + item["text"])
            timings.append((time.perf_counter() - t) * 1000)
            scores = [sum(x * y for x, y in zip(v, d)) for d in vectors]
            rank = sorted(range(len(scores)), key=scores.__getitem__, reverse=True)
            expected = item["expected"]
            results.append({
                "query": item["text"], "expected": expected, "rank": rank.index(expected) + 1,
                "cosine": round(scores[expected], 4),
            })
        top1 = sum(r["rank"] == 1 for r in results)
        top3 = sum(r["rank"] <= 3 for r in results)
        assert top1 >= 8 and top3 == len(results), results
        if sys.platform == "win32":
            peak = peak_kib(child)
    if sys.platform != "win32":
        peak = peak_kib(child)
    value = {
        "modelSha256": pin["sha256"],
        "lockedRuntime": (ROOT / "llama.lock").read_text(encoding="utf8").strip(),
        "platform": f"{platform.system()} {platform.machine()} host CPU, 3 threads",
        "documents": len(vectors), "queries": len(results), "top1": top1, "top3": top3,
        "loadSeconds": round(load, 3), "medianQueryMs": round(statistics.median(timings), 2),
        "peakChildRssKiB": peak, "results": results,
    }
    a.report.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf8")
    print(json.dumps({k: v for k, v in value.items() if k != "results"}, ensure_ascii=False))


if __name__ == "__main__":
    main()
