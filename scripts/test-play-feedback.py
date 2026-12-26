"""End-to-end Java + TLS + WSGI + SQLite test, with disposable credentials and synthetic data."""
import datetime as dt
import http.client
import json
import os
from pathlib import Path
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import uuid
from contextlib import closing
from wsgiref.simple_server import make_server, WSGIRequestHandler

from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools/play_feedback"))
import inbox


def certificate(folder):
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "localhost")])
    instant = dt.datetime.now(dt.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
            .public_key(key.public_key()).serial_number(x509.random_serial_number())
            .not_valid_before(instant - dt.timedelta(minutes=1)).not_valid_after(instant + dt.timedelta(hours=1))
            .add_extension(x509.SubjectAlternativeName([x509.DNSName("localhost")]), critical=False)
            .sign(key, hashes.SHA256()))
    pem = cert.public_bytes(serialization.Encoding.PEM)
    pair = folder / "loopback.pem"
    pair.write_bytes(pem + key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                              serialization.NoEncryption()))
    trust = folder / "trust.pem"
    trust.write_bytes(pem)
    server = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    server.load_cert_chain(pair)
    return server, trust


class Handler(WSGIRequestHandler):
    def parse_request(self):
        if not super().parse_request():
            return False
        if self.path == "/disconnect":
            self.close_connection = True
            return False
        return True

    def log_message(self, fmt, *args):
        pass


def main():
    jar = Path(os.environ["CHAT_JSON_JAR"]).resolve()
    with tempfile.TemporaryDirectory() as tmp:
        folder = Path(tmp)
        tls, trust = certificate(folder)
        dbfile = folder / "private.sqlite"
        service = inbox.create(dbfile, {"publisher": {"name": "Fixture <test>", "supportEmail": "a@example.org"}})

        def app(env, respond):
            route = env["PATH_INFO"]
            if route in ("/redirect", "/fake", "/noservice"):
                respond({"/redirect": "307 Temporary Redirect", "/fake": "200 OK",
                         "/noservice": "503 Service Unavailable"}[route],
                        [("Location", "/v1/flags"), ("X-Pocket-Receipt", "wrong")])
                return [b""]
            return service(env, respond)

        server = make_server("127.0.0.1", 0, app, handler_class=Handler)
        server.socket = tls.wrap_socket(server.socket, server_side=True)
        port = server.server_port
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()

        def request(method, path, data=None, mime="application/json"):
            ctx = ssl.create_default_context(cafile=str(trust))
            with closing(http.client.HTTPSConnection("localhost", port, context=ctx, timeout=5)) as client:
                client.request(method, path, data, {"Content-Type": mime})
                response = client.getresponse()
                return response.status, response.read()

        try:
            src = ROOT / "app/src/main/java/dev/pocketllama"
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", folder, "-cp", jar, src / "ReportContent.java",
                            src / "PlayFlag.java", ROOT / "tests/PlayReportClient.java"], check=True)
            store = folder / "trust.p12"
            subprocess.run(["keytool", "-importcert", "-noprompt", "-alias", "loopback", "-file", trust,
                            "-keystore", store, "-storepass", "test-only"], check=True)
            subprocess.run(["java", "-Djavax.net.ssl.trustStore=" + str(store),
                            "-Djavax.net.ssl.trustStorePassword=test-only", "-cp", os.pathsep.join(map(str, [folder, jar])),
                            "dev.pocketllama.PlayReportClient", "https://localhost:" + str(port)], check=True, timeout=70)
            status, page = request("GET", "/privacy")
            assert status == 200 and b"Fixture &lt;test&gt;" in page and b'lang="en"' in page and b'lang="ru"' in page
            assert request("GET", "/v1/flags") == (405, b"")
            assert request("GET", "/admin") == (404, b"")
            post = lambda d, *args: request("POST", "/v1/flags", d, *args)[0]
            assert post("{}", "text/plain") == 415 and post("x" * 513) == 413
            assert post(b"\xff") == 400 and post('{"receipt":1,"receipt":2}') == 400
            good = dict(receipt=str(uuid.uuid4()), surface="speech", category="privacy", appVersion="4.1.1")
            for extra in ({"text": "private"}, {"answer": "private"}, {"surface": "notes"},
                          {"category": False}, {"receipt": 1}, {"appVersion": "x"}):
                assert post(json.dumps(good | extra)) == 400
            with closing(inbox.connect(dbfile)) as db:
                assert db.execute("SELECT count(*),count(DISTINCT surface) FROM flags").fetchone() == (3, 3)
                db.execute("UPDATE flags SET created=?", (int(time.time()) - 30 * 86400,))
                inbox.sweep(db)
                assert db.execute("SELECT count(*) FROM flags").fetchone()[0] == 0
                db.executemany("INSERT INTO flags VALUES(?,?,?,?,?,0)",
                               [(str(uuid.uuid4()), "chat", "harm", "4.1.1", int(time.time())) for _ in range(120)])
                assert post(json.dumps(good)) == 429
                db.execute("DELETE FROM flags")
                assert post(json.dumps(good)) == 201
                for action in ["review", "delete"]:
                    subprocess.run([sys.executable, inbox.__file__, action, good["receipt"]],
                                   env=dict(os.environ, POCKET_INBOX=str(dbfile)), check=True)
                    assert db.execute("SELECT reviewed FROM flags").fetchall() == ([(1,)] if action == "review" else [])
            print("PASS local TLS, 3 surfaces, duplicate & conflict, invalid responses, privacy HTML, access, schema, rate limit, review, deletion, retention")
        finally:
            server.shutdown()
            server.server_close()
            thread.join()


if __name__ == "__main__":
    main()
