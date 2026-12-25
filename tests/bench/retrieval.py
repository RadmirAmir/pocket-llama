#!/usr/bin/env python3
"""Compare fixed, local RU/EN retrieval models on the same synthetic near-duplicates.

No implicit downloads. Place the exact pinned files in --models after reviewing
their respective terms. See docs/MOBILE-MODELS-0.17.md for commands.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import sqlite3
import statistics
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(ROOT / "scripts"))
from model_test_host import embed, peak_kib, serve, verify_model  # noqa: E402


def read(path):
    return path.read_text(encoding="utf-8")


def store(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def fingerprint(docs, questions):
    return hashlib.sha256(json.dumps([docs, questions], sort_keys=True).encode()).hexdigest()


def infer(args, name, pin, run, docs, questions):
    path = args.models / pin["name"]
    verify_model(path, pin)
    ctx = str(pin["context"])
    flags = [
        "--model", str(path), "--embeddings", "--pooling", pin["pooling"],
        "--embd-normalize", "2", "--ctx-size", ctx, "--batch-size", ctx, "--ubatch-size", ctx,
        "--parallel", "1", "--threads", "4", "--threads-batch", "4", "--cache-ram", "0",
        "--no-slots", "--load-mode", "mmap", "--fit", "off", "--log-verbosity", "0",
    ]
    doc_ms, query_ms, vectors, queries = [], [], [], []
    start = time.perf_counter()
    with serve(args.server, flags, args.out / f"{name}-{run}.log") as (client, proc):
        ready = time.perf_counter() - start
        for d in docs:
            text = pin["documentPrefix"].format(title=d["title"]) + d["text"]
            t = time.perf_counter()
            vectors.append(embed(client, pin, text))
            doc_ms.append(1000 * (time.perf_counter() - t))
        for item in questions:
            t = time.perf_counter()
            queries.append(embed(client, pin, pin["queryPrefix"] + item["text"]))
            query_ms.append(1000 * (time.perf_counter() - t))
        peak = peak_kib(proc)
    timing = {
        "candidate": name, "run": run, "bytes": pin["bytes"], "sha256": pin["sha256"],
        "loadSeconds": round(ready, 3), "peakChildRssKiB": peak,
        "documentMs": round(statistics.median(doc_ms), 2),
        "queryMs": round(statistics.median(query_ms), 2),
    }
    return {"timing": timing, "documents": vectors, "queries": queries,
            "corpus": fingerprint(docs, questions)}


def fixture(name):
    docs = json.loads(read(HERE / name))
    questions = []
    for i, doc in enumerate(docs):
        source_lang = "ru" if any("А" <= c <= "я" for c in doc["text"]) else "en"
        for lang in ("ru", "en"):
            questions.append({"text": doc[lang], "expected": i, "language": lang,
                              "cross": lang != source_lang})
    return docs, questions


def ranker(args, work, src):
    probe = HERE / "mobile/RetrievalProbe.java"
    if args.rrf_source is None:
        return src / "rag/RagRanker.java", probe
    # Re-run the pre-fusion implementation from commit 0df3da1236dc5fadd06b012361e15831198edeeb.
    # Only the old method signature differs at the call site.
    previous = read(args.rrf_source)
    if hashlib.sha256(previous.encode()).hexdigest() != "b912901158d700c3c18897d83944cc3f37be160eec35b3ff99b9222346b4615d":
        raise ValueError("Expected the reference RagRanker.java from 0df3da12")
    old = work / "RagRanker.java"
    old.write_text(previous, encoding="utf8")
    adapter = work / probe.name
    call = "ranker.keyword(j, source[j], vectors[j], match.getDouble(1))"
    code = read(probe)
    if code.count(call) != 1:
        raise ValueError("Check the three-argument ranker adapter")
    adapter.write_text(code.replace(call, "ranker.keyword(j, source[j], vectors[j])"), encoding="utf8")
    return old, adapter


def compile_probe(args):
    work = args.out / "ranking"
    work.mkdir(exist_ok=True)
    src = ROOT / "app/src/main/java/dev/pocketllama"
    subprocess.run([
        "javac", "--release", "11", "-encoding", "UTF-8", "-d", work, "-cp", args.jar,
        src / "core/Digests.java", src / "rag/RagText.java", *ranker(args, work, src),
    ], check=True)

    def probe(task):
        store(work / "in.json", task)
        subprocess.run([
            "java", "-Dfile.encoding=UTF-8", "-cp", os.pathsep.join(map(str, [work, args.jar])),
            "dev.pocketllama.rag.RetrievalProbe", work / "in.json", work / "out.json",
        ], check=True)
        return json.loads(read(work / "out.json"))

    return probe


def lexical(prepared):
    db = sqlite3.connect(":memory:")
    try:
        db.execute("CREATE VIRTUAL TABLE passages USING fts5(title, body, tokenize='unicode61 remove_diacritics 2')")
        db.executemany("INSERT INTO passages(rowid,title,body) VALUES(?,?,?)",
                       [(i + 1, d["title"], d["text"]) for i, d in enumerate(prepared["documents"])])
        matches = [[(item[0] - 1, item[1]) for item in db.execute(
            "SELECT rowid,bm25(passages,2.0,1.0) AS relevance FROM passages WHERE passages MATCH ? "
            "ORDER BY relevance,rowid LIMIT 40",
            (q["match"],)
        )] if q["match"] else [] for q in prepared["queries"]]
    finally:
        db.close()
    return matches


def score(args, cases, docs, questions, pins):
    probe = compile_probe(args)
    matches = lexical(probe({"documents": docs, "queries": questions}))
    reports = []
    for file in cases:
        result = json.loads(read(file))
        if result["corpus"] != fingerprint(docs, questions):
            raise ValueError("Corpus changed, regenerate the synthetic embeddings")
        row = result["timing"]
        pin = pins[row["candidate"]]
        assert pin["sha256"] == row["sha256"]
        assert len(result["documents"]) == len(docs) and len(result["queries"]) == len(questions)
        hybrid = probe({"path": str(file), "size": pin["dimensions"], "matches": matches})
        details = []
        for i, (item, q) in enumerate(zip(questions, result["queries"])):
            cosines = [sum(x * y for x, y in zip(q, vec)) for vec in result["documents"]]
            dense = sorted(range(len(docs)), key=cosines.__getitem__, reverse=True)
            hit = item["expected"]
            keywords = [idx for idx, _ in matches[i]]
            details.append({
                **item, "dense": dense.index(hit) + 1,
                "fts": keywords.index(hit) + 1 if hit in keywords else None,
                "hybrid": hybrid[i].index(hit) + 1 if hit in hybrid[i] else None,
                "firstDense": dense[0], "firstHybrid": hybrid[i][0] if hybrid[i] else None,
                "expectedCosine": round(cosines[hit], 4),
            })
        for kind in ("dense", "fts", "hybrid"):
            for k in (1, 3, 5):
                row[kind + str(k)] = sum((r[kind] or 9999) <= k for r in details)
            for tag in ("ru", "en", "cross"):
                row[kind + "_" + tag] = sum(
                    r[kind] == 1 and (r["cross"] if tag == "cross" else r["language"] == tag)
                    for r in details
                )
        print(row)
        reports.append({**row, "answers": details})
    store(args.out / ("rrf-report.json" if args.rrf_source else "report.json"), {
        "host": platform.system() + " " + platform.machine(), "sqlite": sqlite3.sqlite_version,
        "runtimeLock": read(ROOT / "llama.lock").strip(), "threads": 4,
        "documents": len(docs), "queries": len(questions), "trials": reports,
    })


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--server", type=Path, required=True)
    p.add_argument("--models", type=Path, required=True)
    p.add_argument("--out", type=Path, default=ROOT / "build/bench/retrieval")
    p.add_argument("--jar", type=Path, default=ROOT / "build/test-deps/json.jar")
    p.add_argument("--holdout", action="store_true")
    p.add_argument("--trials", default=3, type=int)
    p.add_argument("--replay", action="store_true", help="Re-score existing synthetic vectors")
    p.add_argument("--rrf-source", type=Path, help="Optional pinned pre-fusion RagRanker.java")
    args = p.parse_args()
    if args.rrf_source and not args.replay:
        p.error("compare the previous ranker with --replay on the same embeddings")
    if args.trials < 1:
        p.error("positive --trials required")
    if args.holdout:
        args.out = args.out / "holdout"
    args.out.mkdir(parents=True, exist_ok=True)
    pins = {"gemma": json.loads(read(ROOT / "rag-model.lock.json")),
            **json.loads(read(HERE / "embedding-candidates.json"))}
    docs, questions = fixture("retrieval-holdout.json" if args.holdout else "retrieval.json")
    names = list(pins)
    cases = []
    for trial in range(1, args.trials + 1):
        for name in names:
            file = args.out / f"{name}-{trial}.json"
            if not args.replay:
                result = infer(args, name, pins[name], trial, docs, questions)
                store(file, result)
                print(result["timing"], flush=True)
            cases.append(file)
        names = names[1:] + names[:1]
    score(args, cases, docs, questions, pins)


if __name__ == "__main__":
    main()
