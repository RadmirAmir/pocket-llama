"""Check cleanup equivalence on a synthetic, in-memory SQLite index. No phone timing claims."""
import argparse
import hashlib
import json
import sqlite3
import statistics
import time

BEFORE = "DELETE FROM vectors WHERE NOT EXISTS(SELECT 1 FROM chunks WHERE chunks.vector=vectors.id)"
AFTER = "DELETE FROM vectors WHERE id NOT IN (SELECT vector FROM chunks)"


def corpus(count):
    db = sqlite3.connect(":memory:")
    db.executescript("""
        PRAGMA foreign_keys=ON;
        PRAGMA temp_store=MEMORY;
        PRAGMA secure_delete=ON;
        CREATE TABLE sources(id TEXT PRIMARY KEY,fingerprint TEXT NOT NULL,kind TEXT NOT NULL,owner TEXT NOT NULL);
        CREATE TABLE vectors(id TEXT PRIMARY KEY,value BLOB NOT NULL);
        CREATE TABLE chunks(id INTEGER PRIMARY KEY,source TEXT NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
            ordinal INTEGER NOT NULL,title TEXT NOT NULL,text TEXT NOT NULL,location TEXT NOT NULL,
            vector TEXT NOT NULL REFERENCES vectors(id),search_title TEXT NOT NULL,search_text TEXT NOT NULL,
            UNIQUE(source,ordinal));
        CREATE INDEX chunk_source ON chunks(source);
        INSERT INTO sources VALUES ('fixture','test','note','local');
    """)
    keys = [hashlib.sha256(str(i).encode()).hexdigest() for i in range(count + count // 20 + 7)]
    db.executemany("INSERT INTO vectors VALUES(?,zeroblob(3072))", ((x,) for x in keys))
    live = [keys[i if i % 32 else 0] for i in range(count)]
    db.executemany(
        "INSERT INTO chunks VALUES(NULL,'fixture',?,'title',zeroblob(768),'{}',?,'title',zeroblob(768))",
        enumerate(live))
    db.commit()
    return db, set(live)


def run(count, repeats, indexed=False):
    db, live = corpus(count)
    started = time.perf_counter_ns()
    if indexed:
        db.execute('CREATE INDEX IF NOT EXISTS chunk_vector ON chunks(vector)')
    created = time.perf_counter_ns() - started if indexed else 0
    queries = {'before': BEFORE, 'after': AFTER}
    samples = {name: [] for name in queries}
    plans = {name: [r[3] for r in db.execute('EXPLAIN QUERY PLAN ' + sql)]
             for name, sql in queries.items()}
    try:
        for i in range(repeats + 1):
            for name in list(queries)[::(-1 if i % 2 else 1)]:
                db.execute("BEGIN")
                start = time.perf_counter_ns()
                db.execute(queries[name])
                elapsed = time.perf_counter_ns() - start
                if i:
                    samples[name].append(elapsed)
                if {row[0] for row in db.execute("SELECT id FROM vectors")} != live:
                    raise AssertionError("unexpected live vector set")
                db.rollback()
        return dict(sqlite=sqlite3.sqlite_version, indexed=indexed, create_ns=created, chunks=count, live=len(live),
                    median_ns={k: statistics.median(v) for k, v in samples.items()},
                    samples_ns=samples, plans=plans)
    finally:
        db.close()


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--chunks", type=int, nargs="+", default=[0, 128, 1024, 4096])
    cli.add_argument("--repeats", type=int, default=5)
    options = cli.parse_args()
    if min(options.chunks) < 0 or options.repeats < 1:
        cli.error("invalid corpus size or repeat count")
    for size in options.chunks:
        for indexed in [False, True]:
            print(json.dumps(run(size, options.repeats, indexed)), flush=True)
