"""Exercise real Studio SQL against synthetic records. No SQLCipher, JNI or UI timings."""
import json
from pathlib import Path
import random
import sqlite3
from statistics import median
import subprocess
import tempfile
from time import perf_counter_ns

SOURCE = Path(__file__).resolve().parents[2] / 'app/src/main/java/dev/pocketllama/voice/VoiceLibrarySql.java'
OLD = """SELECT m.id,m.title,m.created,m.samples,m.state,m.progress,m.asr_done,length(m.summary)>0,
    (SELECT count(DISTINCT COALESCE(e.speaker,t.speaker)) FROM turns t LEFT JOIN edits e
    ON e.mid=t.mid AND e.idx=t.idx WHERE t.mid=m.id AND COALESCE(e.speaker,t.speaker)>0),
    m.video_platform,m.video_url<>'' FROM meetings m"""
SEARCH = r""" WHERE m.title_fold LIKE ? ESCAPE '\' OR EXISTS(SELECT 1 FROM turns t
    LEFT JOIN edits e ON e.mid=t.mid AND e.idx=t.idx WHERE t.mid=m.id
    AND COALESCE(e.text_fold,t.text_fold) LIKE ? ESCAPE '\')"""


def current_sql():
    # Use the exact query issued by the app. No Android SDK or dependency downloads.
    with tempfile.TemporaryDirectory() as work:
        entry = Path(work) / 'Select.java'
        entry.write_text("""package dev.pocketllama.voice;
            public class Select {
              public static void main(String[] args) {
                System.out.println(VoiceLibrarySql.select(false));
                System.out.println(VoiceLibrarySql.select(true));
              }
            }""", encoding='utf-8')
        subprocess.run(['javac', '--release', '11', '-encoding', 'UTF-8', '-d', work, SOURCE, entry], check=True)
        result = subprocess.check_output(['java', '-cp', work, 'dev.pocketllama.voice.Select'], text=True)
    return result.splitlines()


def fixture(count, turns, order):
    db = sqlite3.connect(':memory:')
    db.executescript("""
        CREATE TABLE meetings(id TEXT PRIMARY KEY,title TEXT,created INTEGER,samples INTEGER,
            state TEXT,progress REAL,asr_done INTEGER,summary TEXT,title_fold TEXT,
            video_platform TEXT,video_url TEXT);
        CREATE TABLE turns(mid TEXT,idx INTEGER,speaker INTEGER,text TEXT,text_fold TEXT,PRIMARY KEY(mid,idx));
        CREATE TABLE edits(mid TEXT,idx INTEGER,speaker INTEGER,text TEXT,text_fold TEXT,PRIMARY KEY(mid,idx));
    """)
    indices = list(range(count))
    if order == 'newest-first':
        indices.reverse()
    elif order == 'mixed':
        random.Random(3).shuffle(indices)
    for i in indices:
        mid, title = f'id-{i:08d}', f'entry {i}'
        db.execute("INSERT INTO meetings VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                   (mid, title, i // 3, 100 * i, 'done', 1, 1, 'x' * 3500 if i % 4 else '',
                    title, 'Video' if i % 7 == 0 else '', 'https://example.org' if i % 7 == 0 else ''))
        db.executemany("INSERT INTO turns VALUES (?,?,?,?,?)",
                       ((mid, j, j % 4, 'Talk', 'talk') for j in range(turns)))
        if i % 2:
            db.execute("INSERT INTO edits VALUES (?,?,?,?,?)", (mid, 0, 5, 'МИР 10%_', 'мир 10%_'))
    db.commit()
    return db


def samples(db, statements, params):
    times = [[], []]
    for run in range(12):
        for i in (range(2) if run % 2 else reversed(range(2))):
            start = perf_counter_ns()
            rows = db.execute(statements[i], params).fetchall()
            elapsed = perf_counter_ns() - start
            if run >= 2:
                times[i].append(elapsed)
            del rows
    return [dict(median_ns=median(v), min_ns=min(v), max_ns=max(v)) for v in times]


def main():
    all_rows, matched_rows = current_sql()
    for n, turns, order in [(20, 50, 'oldest-first'), (800, 125, 'oldest-first'),
                            (800, 125, 'newest-first'), (800, 125, 'mixed')]:
        db = fixture(n, turns, order)
        try:
            for like in (None, '%entry%', '%мир 10\\%\\_%', '%absent%'):
                query = matched_rows if like else all_rows
                reference = OLD + (SEARCH if like else '') + " ORDER BY m.created DESC"
                args = (like, like) if like else ()
                expected = db.execute(reference, args).fetchall()
                assert len(expected) == (n if like in [None, '%entry%'] else n // 2 if like != '%absent%' else 0)
                for offset in sorted({0, 100, max(len(expected) - 9, 0), len(expected)}):
                    rows = db.execute(query, (*args, 101, offset)).fetchall()
                    assert rows == expected[offset:offset + 101], (order, like, offset)
                if like is None:
                    old = reference + " LIMIT ? OFFSET ?"
                    times = samples(db, (old, query), (101, 0))
                    print(json.dumps(dict(sqlite=sqlite3.sqlite_version, meetings=n, turns=n * turns,
                                          order=order, repetitions=10, original=times[0], page=times[1])))
        finally:
            db.close()
    print('PASS full row parity, ties, paging, edited speakers and literal wildcard search')


if __name__ == '__main__':
    main()
