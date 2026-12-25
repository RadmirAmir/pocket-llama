"""Measure SQL projection only. Timings include Python's SQLite string conversion and no encryption."""
import json
import sqlite3
from statistics import median
from time import perf_counter_ns


def sample():
    with sqlite3.connect(':memory:') as db:
        db.executescript("""
            CREATE TABLE personal_notes(id TEXT PRIMARY KEY,title TEXT NOT NULL,body TEXT NOT NULL,
                title_fold TEXT NOT NULL,body_fold TEXT NOT NULL,created INTEGER NOT NULL,
                updated INTEGER NOT NULL,revision INTEGER NOT NULL DEFAULT 1,
                pinned INTEGER NOT NULL DEFAULT 0,deleted INTEGER NOT NULL DEFAULT 0);
            CREATE INDEX note_order ON personal_notes(deleted,pinned DESC,updated DESC,id);
        """)
        # Each result has at least 180 visible characters in its prefix. Search
        # and unusually sparse records take the separately tested full-body path.
        body = "длинный текст — abc\n" * 9000
        for i in range(51):
            db.execute("INSERT INTO personal_notes VALUES(?,?,?,?,?,?,?,?,?,?)",
                       (str(i), "Note", body, "note", body, 1, i, 1, i % 4 == 0, 0))

        def read(projection):
            return db.execute(
                f"SELECT id,title,{projection},created,updated,revision,pinned,deleted "
                "FROM personal_notes WHERE deleted=0 ORDER BY pinned DESC,updated DESC,id LIMIT 51"
            ).fetchall()

        rows = read("body")
        reduced = read("substr(body,1,512)")
        assert [(*r[:2], r[2][:512], *r[3:]) for r in rows] == reduced
        print(json.dumps(dict(sqlite=sqlite3.sqlite_version, rows=len(rows),
              full_chars=sum(len(r[2]) for r in rows), projected_chars=sum(len(r[2]) for r in reduced))))
        del rows, reduced
        timings = {"body": [], "substr(body,1,512)": []}
        for i in range(12):
            for key in list(timings)[::1 if i % 2 else -1]:
                start = perf_counter_ns()
                data = read(key)
                if i >= 2:
                    timings[key].append(perf_counter_ns() - start)
                del data
        for key, elapsed in timings.items():
            print(json.dumps(dict(projection=key, repetitions=len(elapsed),
                  median_ns=median(elapsed), min_ns=min(elapsed), max_ns=max(elapsed))))


if __name__ == "__main__":
    sample()
