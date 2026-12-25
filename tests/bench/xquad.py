#!/usr/bin/env python3
"""Paragraph retrieval on the English and Russian splits of Google DeepMind's XQuAD.

This reports paragraph retrieval accuracy on a question answering set. Run locally
with the files from google-deepmind/xquad revision 7d30520c717524000f0d9d2f9c10a069acd9d285
(CC BY-SA 4.0). Only aggregate metrics belong in the repository.
"""
import argparse
import hashlib
import json
from pathlib import Path

import numpy as np

from retrieval import HERE, ROOT, compile_probe, fingerprint, infer, lexical, read, store

HASHES = {
    "en": "e4c57d1c9143aaa1c5d265ba5987a65f4e69528d2a98f29d6e75019b10344f29",
    "ru": "208d5b1aa154c52b1b5c5eda16281e455e8fd198cdb9af3f469f0d6037d973bf",
}


def dataset(directory, lang):
    raw = (directory / f"xquad.{lang}.json").read_bytes()
    if hashlib.sha256(raw).hexdigest() != HASHES[lang]:
        raise ValueError("Unexpected XQuAD release")
    paragraphs = [p for section in json.loads(raw)["data"] for p in section["paragraphs"]]
    queries = {q["id"]: {"text": q["question"], "language": lang, "source": idx}
               for idx, para in enumerate(paragraphs) for q in para["qas"]}
    assert len(queries) == 1190 and len(paragraphs) == 240
    return [x["context"] for x in paragraphs], queries


def evaluate(probe, args, vectors, corpus, lookups, questions, pin):
    scores = {}
    labels = [q["source"] for q in questions]
    langs = [q["language"] for q in questions]
    query = np.asarray(vectors["queries"], dtype=np.float32)
    offset = 0
    for lang, docs in corpus.items():
        passages = vectors["documents"][offset:offset + len(docs)]
        offset += len(docs)
        source = [d["source"] for d in docs]
        dense = query @ np.asarray(passages, dtype=np.float32).T
        ordered = np.argsort(-dense, axis=1, kind="stable")[:, :5]
        # A page can have several chunks. Count success if any of the first k
        # hits belongs to the target paragraph, without collapsing the ranking.
        file = args.out / "vectors.json"
        store(file, {"documents": passages, "queries": vectors["queries"]})
        hybrid = probe({"path": str(file), "size": pin["dimensions"],
                        "matches": lookups[lang], "sources": source})
        assert len(hybrid) == len(questions)
        for query_lang in HASHES:
            key = query_lang + "_" + lang
            rows = [i for i, language in enumerate(langs) if language == query_lang]
            results = {"questions": len(rows), "chunks": len(docs)}
            for method, indices in (("dense", ordered), ("hybrid", hybrid)):
                for k in (1, 3, 5):
                    results[method + str(k)] = sum(
                        any(source[j] == labels[i] for j in indices[i][:k]) for i in rows
                    )
            scores[key] = results
            print(key, results, flush=True)
    return scores


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--input", type=Path, required=True)
    p.add_argument("--models", type=Path, required=True)
    p.add_argument("--server", type=Path, required=True)
    p.add_argument("--jar", type=Path, default=ROOT / "build/test-deps/json.jar")
    p.add_argument("--out", type=Path, default=ROOT / "build/bench/xquad")
    pins = {"gemma": json.loads(read(ROOT / "rag-model.lock.json")),
            **json.loads(read(HERE / "embedding-candidates.json"))}
    p.add_argument("--names", nargs="+", choices=list(pins), default=list(pins))
    p.add_argument("--replay", action="store_true")
    p.add_argument("--rrf-source", type=Path, help="Optional pinned pre-fusion RagRanker.java")
    args = p.parse_args()
    if args.rrf_source and not args.replay:
        p.error("compare the previous ranker with --replay on the same embeddings")
    args.out.mkdir(parents=True, exist_ok=True)
    probe = compile_probe(args)
    corpus, labels, lookups = {}, {}, {}
    questions = []
    for lang in HASHES:
        paragraphs, queries = dataset(args.input, lang)
        labels[lang] = {k: q["source"] for k, q in queries.items()}
        questions.extend(queries.values())
        corpus[lang] = probe({"paragraphs": paragraphs})
    assert labels["en"] == labels["ru"]
    for lang, docs in corpus.items():
        lookups[lang] = lexical(probe({"documents": docs, "queries": questions}))
    # Neutral title for missing metadata, as in RagText.documentPrompt.
    docs = [dict(d, title="none") for values in corpus.values() for d in values]
    for name in args.names:
        file = args.out / f"{name}.json"
        pin = pins[name]
        if args.replay:
            vectors = json.loads(read(file))
            if (vectors["corpus"] != fingerprint(docs, questions)
                    or vectors["timing"]["sha256"] != pin["sha256"]):
                raise ValueError("Stale embedding cache")
        else:
            print(name, len(docs), "chunks", len(questions), "questions", flush=True)
            vectors = infer(args, name, pin, 1, docs, questions)
            store(file, vectors)
        scores = evaluate(probe, args, vectors, corpus, lookups, questions, pin)
        suffix = "-rrf" if args.rrf_source else ""
        store(args.out / f"{name}{suffix}-report.json", {
            "runtimeLock": read(ROOT / "llama.lock").strip(), "timing": vectors["timing"], "scores": scores,
        })


if __name__ == "__main__":
    main()
