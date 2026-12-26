"""Private Play safety inbox. WSGI behind HTTPS. No browser sessions or public read API."""
import argparse
import html
import json
import os
import re
import sqlite3
import time
from contextlib import closing
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / "distribution/play"
VERSION = re.compile(r"[0-9]{1,4}(\.[0-9]{1,4}){2}")
UUID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
CATEGORIES = ("harm", "sexual", "hate", "deception", "privacy", "other")
FEATURES = ("chat", "summary", "speech")
RETENTION = 29 * 86400  # daily sweep must delete even the last row by day 30


def connect(path):
    db = sqlite3.connect(path, timeout=2, isolation_level=None)
    db.execute("PRAGMA secure_delete=ON")
    return db


def sweep(db):
    db.execute("DELETE FROM flags WHERE created <= ?", (int(time.time()) - RETENTION,))


def init(path):
    with closing(connect(path)) as db:
        db.execute("""CREATE TABLE IF NOT EXISTS flags(
            receipt TEXT PRIMARY KEY, surface TEXT NOT NULL, category TEXT NOT NULL,
            version TEXT NOT NULL, created INTEGER NOT NULL,
            reviewed INTEGER NOT NULL DEFAULT 0 CHECK(reviewed IN (0,1)))""")
        db.execute("CREATE INDEX IF NOT EXISTS created_index ON flags(created)")
        sweep(db)


def policy(profile):
    publisher = profile["publisher"]
    if not (publisher["name"].strip() and publisher["supportEmail"].strip()):
        raise ValueError("Missing publisher/contact")
    contact = html.escape(publisher["name"] + " · " + publisher["supportEmail"])
    blocks = []
    for lang in ("ru", "en"):
        lines = (ROOT / "policy" / (lang + ".txt")).read_text(encoding="utf8").strip().split("\n\n")
        header = "<br>".join(map(html.escape, lines[0].splitlines()))
        blocks.append(f'<article id="{lang}" lang="{lang}"><h1>{header}</h1>')
        for para in lines[1:]:
            tag = "h2" if len(para) < 68 else "p"
            blocks.append(f"<{tag}>{html.escape(para)}</{tag}>")
        blocks.append(f"<p><b>{contact}</b></p></article>")
    return ("""<!doctype html><html lang="ru"><head><meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1">
    <title>Pocket Llama · Политика конфиденциальности · Privacy policy</title>
    <style>body{background:#f7f7f2;color:#122d29;font:17px/1.65 system-ui;margin:auto;
    padding:28px 6vw;max-width:44rem;overflow-wrap:anywhere}
    h1{line-height:1.32;letter-spacing:-.03em;font-size:clamp(23px,4vw,32px)}
    h2{font-size:1.25rem;margin:2rem 0 .3rem}p{margin-top:.4rem}a{color:#006253}
    nav,article{border-bottom:1px solid #bdcec5;padding:18px 0}</style></head><body>
    <nav>Pocket Llama &nbsp; <a href="#ru">Русский</a> · <a href="#en">English</a></nav>
    <main>""" + "".join(blocks) + "</main></body></html>").encode("utf8")


def unique(items):
    if len(dict(items)) != len(items):
        raise ValueError("Duplicate field")
    return dict(items)


def parse(raw):
    obj = json.loads(raw.decode("utf8"), object_pairs_hook=unique)
    if (not isinstance(obj, dict) or set(obj) != {"surface", "category", "appVersion", "receipt"}
            or not all(type(v) is str for v in obj.values())
            or obj["surface"] not in FEATURES or obj["category"] not in CATEGORIES
            or not VERSION.fullmatch(obj["appVersion"]) or not UUID.fullmatch(obj["receipt"])):
        raise ValueError("Invalid flag")
    return obj["receipt"], obj["surface"], obj["category"], obj["appVersion"]


def record(path, row):
    with closing(connect(path)) as db:
        db.execute("BEGIN IMMEDIATE")
        sweep(db)
        existing = db.execute("SELECT surface,category,version FROM flags WHERE receipt=?", row[:1]).fetchone()
        if existing:
            status = "200 OK" if existing == row[1:] else "409 Conflict"
        elif db.execute("SELECT count(*) FROM flags WHERE created >= ?", (int(time.time()) - 60,)).fetchone()[0] >= 120:
            status = "429 Too Many Requests"
        else:
            db.execute("INSERT INTO flags VALUES(?,?,?,?,?,0)", (*row, int(time.time())))
            status = "201 Created"
        db.commit()
        return status


def create(path, profile):
    page = policy(profile)
    init(path)

    def application(env, respond):
        def out(status, body=b"", headers=()):
            respond(status, [("Cache-Control", "no-store"), ("Content-Length", str(len(body))),
                             ("X-Content-Type-Options", "nosniff"), ("Referrer-Policy", "no-referrer"),
                             ("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; "
                              "frame-ancestors 'none'; base-uri 'none'; form-action 'none'"), *headers])
            return [b"" if method == "HEAD" else body]

        method = env["REQUEST_METHOD"]
        route = env["PATH_INFO"]
        if route == "/privacy" and method in ("GET", "HEAD"):
            return out("200 OK", page, [("Content-Type", "text/html; charset=utf-8")])
        if route != "/v1/flags":
            return out("404 Not Found")
        if method != "POST":
            return out("405 Method Not Allowed", headers=[("Allow", "POST")])
        if env.get("QUERY_STRING") or env.get("HTTP_CONTENT_ENCODING"):
            return out("400 Bad Request")
        if env.get("CONTENT_TYPE", "").split(";")[0].strip().lower() != "application/json":
            return out("415 Unsupported Media Type")
        try:
            size = int(env.get("CONTENT_LENGTH") or 0)
            if size < 1 or size > 512:
                return out("413 Payload Too Large")
            raw = env["wsgi.input"].read(size)
            if len(raw) != size:
                return out("400 Bad Request")
            row = parse(raw)
            status = record(path, row)
        except (ValueError, RecursionError, OSError):
            return out("400 Bad Request")
        except sqlite3.Error:
            return out("503 Service Unavailable")
        return out(status, headers=[("X-Pocket-Receipt", row[0])] if status.startswith("2") else [])
    return application


def production():
    path = Path(os.environ["POCKET_INBOX"]).resolve()
    if not path.is_absolute() or not path.parent.is_dir():
        raise ValueError("Provide a private directory for POCKET_INBOX")
    return create(path, json.loads((ROOT / "profile.json").read_bytes()))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Local operator console, no public read routes")
    parser.add_argument("action", choices=("list", "review", "delete", "purge"))
    parser.add_argument("receipt", nargs="?")
    args = parser.parse_args()
    filename = Path(os.environ["POCKET_INBOX"])
    if not filename.is_file():
        parser.error("Inbox missing")
    with closing(connect(filename)) as db:
        sweep(db)
        if args.action == "list":
            for row in db.execute("""SELECT receipt,datetime(created,'unixepoch'),surface,category,version,
                                     reviewed FROM flags ORDER BY reviewed,created LIMIT 200"""):
                print(*row)
        elif args.action != "purge":
            if not UUID.fullmatch(args.receipt or ""):
                parser.error("Invalid receipt")
            statement = ("UPDATE flags SET reviewed=1" if args.action == "review" else "DELETE FROM flags")
            if db.execute(statement + " WHERE receipt=?", (args.receipt,)).rowcount != 1:
                parser.error("No matching receipt")
