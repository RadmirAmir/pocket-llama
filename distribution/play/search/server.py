# SPDX-License-Identifier: AGPL-3.0-or-later
# Modified by Pocket contributors for Google Play, 2026-12-26.
# Use fixed search origins only. All queries are user-initiated.
"""Private, short-lived Android SearXNG server. No web UI or disk query cache.

The Android host passes an ephemeral capability on stdin, then calls POST
/search on the dynamically assigned loopback port. Only model-generated query strings go to SearXNG. Their contents may include
personal details selected by the local model; full chat/file objects are rejected.
"""
import ctypes
import hmac
import ipaddress
import json
import logging
import os
import re
import signal
import sys
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlencode, urlsplit, urlunsplit

MAX_QUERY = 1000
MAX_BODY = 8192
DDG = "duckduckgo"
DDG_URL = "https://html.duckduckgo.com/html/"
PRIMARY_ENGINES = ("wikipedia", DDG)
EXA = "pocket exa"
EXA_URL = "https://mcp.exa.ai/mcp?tools=web_search_exa"
APIS = {
    EXA: ("https://mcp.exa.ai/mcp", "pexa"),
    "pocket wiby": ("https://wiby.me/json/", "pwby"),
    "pocket gdelt": ("https://api.gdeltproject.org/api/v2/doc/doc", "pgdt"),
    "pocket hn": ("https://hn.algolia.com/api/v1/search_by_date", "phna"),
    "pocket wikifeeds": ("https://en.wikipedia.org/api/rest_v1/feed/featured/", "pwik"),
}
_last_gdelt = -100.0
_last_exa = -100.0
EXA_INTERVAL = 2.5
ENGINES = PRIMARY_ENGINES + tuple(APIS)
ENGINE_TIMEOUT = 5.0
MAX_RESPONSE = 1024 * 1024
APP_AGENT = "PocketLlama/4.1.3 (+https://github.com/RadmirAmir/pocket-llama)"


def exa_request(query, params):
    # Only this tool on this origin. No dynamic endpoint, tool discovery, credentials
    # or chat history. A server reply is untrusted search data, never a command.
    news = params.get("engine_data", {}).get("mode") == "news"
    objective = ("Find recent reporting on the requested topic, prioritizing local sources and publication dates. "
                 "Today (UTC): " + datetime.now(timezone.utc).date().isoformat()
                 if news else "Find relevant web pages, prioritizing primary sources, official websites and current facts.")
    params.update(url=EXA_URL, method="POST", allow_redirects=False, json={
        "jsonrpc": "2.0", "id": 1, "method": "tools/call",
        "params": {"name": "web_search_exa", "arguments": {
            "query": query, "numResults": 6, "objective": objective}}
    })
    params["headers"].update({"User-Agent": APP_AGENT, "Accept": "application/json, text/event-stream",
                              "Content-Type": "application/json", "MCP-Protocol-Version": "2025-06-18"})
    return params


def exa_message(response):
    from searx.network import raise_for_httperror
    raise_for_httperror(response)
    if (str(response.url) != EXA_URL or response.status_code != 200
            or not 0 < len(response.content) <= MAX_RESPONSE):
        raise ValueError("unexpected search response")
    mime = response.headers.get("content-type", "").partition(";")[0].strip().lower()
    if mime == "application/json":
        return response.json()
    if mime == "text/event-stream":
        # Ignore progress notifications. Never follow server-supplied URLs or
        # dispatch RPC requests. Only accept the response to our fixed call.
        raw = response.content.decode("utf-8").replace("\r\n", "\n")
        for event in raw.split("\n\n", 32)[:32]:
            data = "\n".join(line[5:].lstrip() for line in event.split("\n") if line.startswith("data:"))
            if not data or data == "[DONE]":
                continue
            obj = json.loads(data)
            if isinstance(obj, dict) and obj.get("id") == 1:
                return obj
    raise ValueError("missing search response")


def exa_error(message):
    from searx.exceptions import SearxEngineTooManyRequestsException
    if re.search(r"rate[ _-]?limit|quota|too many requests|429", message, re.I):
        raise SearxEngineTooManyRequestsException(suspended_time=60)
    raise ValueError("search unavailable")


def exa_response(response):
    obj = exa_message(response)
    if (not isinstance(obj, dict) or obj.get("jsonrpc") != "2.0" or type(obj.get("id")) is not int
            or obj["id"] != 1 or "method" in obj):
        raise ValueError("invalid search result")
    if "error" in obj:
        error = obj["error"]
        if isinstance(error, dict):
            exa_error(str(error.get("code", ""))[:12] + " " + str(error.get("message", ""))[:500])
        raise ValueError("invalid search error")
    result = obj.get("result")
    if not isinstance(result, dict) or not isinstance(result.get("content"), list):
        raise ValueError("invalid result")
    if result.get("isError"):
        exa_error(" ".join(str(r.get("text", ""))[:500] for r in result["content"][:3] if isinstance(r, dict)))
    rows = []
    for item in result["content"][:8]:
        if not isinstance(item, dict) or item.get("type") != "text" or not isinstance(item.get("text"), str):
            continue
        for part in item["text"].replace("\r\n", "\n").split("\n---\n", 12)[:12]:
            # Read only the provider's header. Embedded links and markdown in
            # page text never become independently attributed sources.
            lines = part.strip().split("\n", 4)
            if len(lines) < 2 or not lines[0].startswith("Title: ") or not lines[1].startswith("URL: "):
                continue
            title = clean_text(lines[0][7:][:1024], 240)
            url = public_url(lines[1][5:].strip())
            if not title or not url:
                continue
            stamp = ""
            body = lines[2:]
            if body and body[0].startswith("Published: "):
                stamp = body.pop(0)[11:].strip()
            if body and body[0].startswith("Author: "):
                body.pop(0)
            snippet = re.sub(r"^(?:Highlights|Text|Summary):\s*", "", "\n".join(body)[:4096])
            snippet = re.sub(r"\[([^\]\n]{1,240})\]\(https?://[^\s()]{1,2048}\)", r"\1", snippet)
            text = clean_text(re.sub(r"(?m)^#{1,6} +", "", snippet), 1200)
            row = {"url": url, "title": title, "content": text or title,
                   "pocket_publisher": urlsplit(url).hostname, "pocket_headline_only": not text}
            if stamp and stamp != "N/A":
                try:
                    when = datetime.fromisoformat(stamp)
                    if when.tzinfo:
                        row["publishedDate"] = when.astimezone(timezone.utc)
                except (ValueError, OverflowError):
                    pass
            rows.append(row)
            if len(rows) >= 6:
                return rows
    return rows


def duckduckgo_request(query, params):
    # Only the first static result page. Use ordinary form fields, identify as
    # Pocket, never copy a referer, provider cookies or browser state.
    if len(query) >= 500:
        params["url"] = None
        return params
    data = {"q": query, "b": "", "kl": "ru-ru" if params.get("language", "").startswith("ru") else "us-en"}
    if params.get("engine_data", {}).get("mode") == "news":
        data["df"] = "d" if re.search(r"сегодня|сутки|\btoday\b", query, re.I) else "w"
    params.update(url=DDG_URL, method="POST", allow_redirects=False, data=data, cookies={})
    params["headers"].update({"User-Agent": APP_AGENT, "Accept": "text/html",
                              "Content-Type": "application/x-www-form-urlencoded"})
    return params


def duckduckgo_target(href):
    # Decode DDG's standard outgoing link locally. Never request a tracker,
    # follow a redirect or treat the search service itself as a source.
    if not isinstance(href, str) or len(href) > 8192 or "\\" in href:
        return None
    if href.startswith("/l/"):
        href = "https://duckduckgo.com" + href
    elif href.startswith("//"):
        href = "https:" + href
    try:
        parts = urlsplit(href)
        if parts.netloc in ("duckduckgo.com", "html.duckduckgo.com") and parts.path == "/l/":
            if parts.scheme != "https":
                return None
            values = parse_qs(parts.query, max_num_fields=12).get("uddg", [])
            if len(values) != 1:
                return None
            href = values[0]
        url = public_url(href)
        if not url:
            return None
        host = urlsplit(url).hostname.lower().rstrip(".")
        if host in ("duckduckgo.com", "duck.com") or host.endswith((".duckduckgo.com", ".duck.com")):
            return None
        return url
    except (TypeError, ValueError):
        return None


def duckduckgo_response(response):
    from lxml import etree, html
    from searx.exceptions import SearxEngineCaptchaException
    from searx.network import raise_for_httperror
    raise_for_httperror(response)
    if str(response.url) != DDG_URL or not 0 < len(response.content) <= MAX_RESPONSE:
        raise ValueError("invalid DuckDuckGo response")
    if response.status_code == 202:
        raise SearxEngineCaptchaException(suspended_time=60)
    mime = response.headers.get("content-type", "").partition(";")[0].strip().lower()
    if response.status_code != 200 or mime != "text/html":
        raise ValueError("unexpected DuckDuckGo response")
    try:
        doc = html.fromstring(response.content, parser=html.HTMLParser(encoding="utf-8", no_network=True))
    except (etree.ParserError, etree.XMLSyntaxError) as exc:
        raise ValueError("invalid DuckDuckGo HTML") from exc
    if doc.xpath('//form[@id="challenge-form" or contains(@action,"anomaly.js")]'):
        raise SearxEngineCaptchaException(suspended_time=60)
    for untrusted in doc.xpath("//script|//style|//noscript|//iframe|//object|//template"):
        untrusted.drop_tree()
    rows = []
    for block in doc.xpath('//div[@id="links"]/div[contains(@class,"web-result")]')[:24]:
        classes = block.get("class", "").split()
        if "web-result" not in classes or any(c.startswith("result--ad") for c in classes):
            continue
        anchors = block.xpath('.//h2/a[@href]')
        if not anchors:
            continue
        url = duckduckgo_target(anchors[0].get("href"))
        title = clean_text(anchors[0].text_content()[:1024], 240)
        if not url or not title:
            continue
        snippets = block.xpath('.//a[contains(@class,"result__snippet")]')
        text = clean_text(snippets[0].text_content()[:4096], 1200) if snippets else ""
        rows.append({"url": url, "title": title, "content": text or title,
                     "pocket_headline_only": not text, "pocket_publisher": urlsplit(url).hostname})
    if not rows and not doc.xpath('//*[@id="links" or contains(@class,"no-results")]'):
        raise ValueError("missing DuckDuckGo results")
    return rows


def news_query(query):
    return bool(re.search(r"новост|\bnews\b|что (?:происходит|произошло)", query, re.I))


def news_terms(query):
    """Filter the public daily digest locally. No search terms go to Wikifeeds."""
    general = {
        "news", "today", "latest", "recent", "current", "events", "world", "in", "of",
        "the", "and", "what", "happened", "is", "happening", "now", "about", "top",
        "новости", "новостей", "новость", "сегодня", "сейчас", "свежие", "главные",
        "актуальные", "последние", "новое", "нового", "произошло", "происходит",
        "события", "дня", "за", "день", "в", "на", "и", "мире", "мира", "что", "о",
    }
    return {w for w in re.findall(r"\w+", query.casefold()) if w not in general}


def digest_results(data, params, origin):
    rows = data.get("news", [])
    if not isinstance(rows, list):
        raise ValueError("invalid news digest")
    terms = params["pocket_topics"]
    results = []
    for row in rows[:30]:
        if not isinstance(row, dict) or not isinstance(row.get("links"), list):
            continue
        story = clean_text(row.get("story"), 1200)
        words = re.findall(r"\w+", story.casefold())
        if not story or (terms and not any(
                term in words or (re.fullmatch(r"[а-яё]{5,}", term)
                                  and any(w.startswith(term[:-1]) for w in words))
                for term in terms)):
            continue
        for link in row["links"][:12]:
            try:
                url = public_url(link["content_urls"]["desktop"]["page"])
            except (KeyError, TypeError):
                continue
            if not url or not url.startswith("https://" + origin + "/wiki/"):
                continue
            title = clean_text(link.get("title"), 240).replace("_", " ")
            results.append({"url": url, "title": title or story[:240], "content": story,
                            "pocket_publisher": "Wikipedia"})
            break
    return results


def api_request(name):
    def request(query, params):
        global _last_gdelt
        if name == "pocket wiby":
            fields = {"q": query}
        elif name == "pocket gdelt":
            now = time.monotonic()
            if now - _last_gdelt < 5:
                from searx.exceptions import SearxEngineTooManyRequestsException
                raise SearxEngineTooManyRequestsException(suspended_time=max(1, 5 - int(now - _last_gdelt)))
            _last_gdelt = now
            fields = {"query": query, "format": "json", "mode": "artlist", "maxrecords": 12,
                      "sort": "datedesc", "timespan": "1d" if re.search(r"сегодня|сутки|\btoday\b", query, re.I) else "7d"}
        elif name == "pocket hn":
            days = 1 if re.search(r"сегодня|\btoday\b", query, re.I) else 7
            fields = {"query": query, "tags": "story", "hitsPerPage": 12,
                      "numericFilters": "created_at_i>" + str(int(time.time()) - days * 86400)}
        if name == "pocket wikifeeds":
            lang = "ru" if str(params.get("language", "")).startswith("ru") else "en"
            day = datetime.now(timezone.utc).strftime("%Y/%m/%d")
            params["url"] = f"https://{lang}.wikipedia.org/api/rest_v1/feed/featured/{day}"
            params["pocket_topics"] = news_terms(query)
        else:
            params["url"] = APIS[name][0] + "?" + urlencode(fields)
        params["method"] = "GET"
        params["allow_redirects"] = False
        params["headers"]["User-Agent"] = APP_AGENT
        params["headers"]["Accept"] = "application/json"
        return params
    return request


WIKI_HOSTS = ("ru.wikipedia.org", "en.wikipedia.org")


def read_api(response, hosts):
    from searx.network import raise_for_httperror
    raise_for_httperror(response)
    target = urlsplit(str(response.url))
    if target.scheme != "https" or target.netloc not in hosts:
        raise ValueError("unexpected API origin")
    if response.status_code != 200 or len(response.content) > MAX_RESPONSE:
        raise ValueError("invalid API response")
    return target.netloc, response.json()


def api_response(name):
    def parse(response):
        hosts = WIKI_HOSTS if name == "pocket wikifeeds" else (urlsplit(APIS[name][0]).netloc,)
        origin, data = read_api(response, hosts)
        if name == "pocket wiby":
            rows = data
        elif not isinstance(data, dict):
            raise ValueError("invalid API response")
        elif name == "pocket wikifeeds":
            return digest_results(data, response.search_params, origin)
        else:
            rows = data.get("articles" if name == "pocket gdelt" else "hits")
        if not isinstance(rows, list):
            raise ValueError("invalid search result")
        results = []
        for row in rows[:20]:
            if not isinstance(row, dict):
                continue
            url = public_url(row.get("URL" if name == "pocket wiby" else "url") or "")
            title = clean_text(row.get("Title" if name == "pocket wiby" else "title"), 240)
            if not url or not title:
                continue
            summary = clean_text(row.get("Snippet"), 1200) if name == "pocket wiby" else ""
            item = {"url": url, "title": title, "content": summary or title,
                    "pocket_headline_only": not summary, "pocket_publisher": urlsplit(url).hostname}
            if name == "pocket gdelt":
                try:
                    item["publishedDate"] = datetime.strptime(row["seendate"], "%Y%m%dT%H%M%SZ").replace(tzinfo=timezone.utc)
                except (KeyError, ValueError, TypeError):
                    pass
            if name == "pocket hn":
                try:
                    item["publishedDate"] = datetime.fromtimestamp(int(row["created_at_i"]), timezone.utc)
                except (KeyError, ValueError, OSError, OverflowError, TypeError):
                    pass
            results.append(item)
        return results
    return parse


def wiki_request(query, params):
    language = "ru" if str(params.get("language", "")).startswith("ru") else "en"
    params["url"] = "https://" + language + ".wikipedia.org/w/api.php?" + urlencode({
        "action": "query", "list": "search", "srsearch": query, "srlimit": 6,
        "srprop": "snippet", "format": "json", "utf8": 1})
    params["method"] = "GET"
    params["allow_redirects"] = False
    params["headers"]["User-Agent"] = APP_AGENT
    params["headers"]["Accept"] = "application/json"
    return params


def wiki_response(response):
    host, data = read_api(response, WIKI_HOSTS)
    if not isinstance(data, dict) or not isinstance(data.get("query"), dict):
        raise ValueError("invalid API response")
    rows = data["query"].get("search")
    if not isinstance(rows, list):
        raise ValueError("invalid search result")
    results = []
    for row in rows[:6]:
        if not isinstance(row, dict):
            continue
        page = row.get("pageid")
        if type(page) is not int or page < 1:
            continue
        title = clean_text(row.get("title"), 240)
        content = clean_text(row.get("snippet", ""), 1200)
        if title:
            results.append({"url": "https://" + host + "/?curid=" + str(page),
                            "title": title, "content": content or title,
                            "pocket_headline_only": not content, "pocket_publisher": "Wikipedia"})
    return results


def clean_text(value, limit):
    from html import unescape
    if not isinstance(value, str):
        return ""
    text = re.sub(r"<[^<>]*>", " ", value)
    return " ".join(unescape(text).split())[:limit]


def public_url(value):
    """Mirror WebQuery before accepting a provider URL. Never resolve hosts here."""
    try:
        if (not isinstance(value, str) or len(value) > 2048 or
                any(c.isspace() or ord(c) < 32 or ord(c) == 127 for c in value)
                or "\\" in value):
            return None
        p = urlsplit(value)
        if (p.scheme not in ("http", "https") or not p.hostname or
                p.username is not None or p.port == 0 or p.netloc.endswith(":")):
            return None
        host = p.hostname.lower().removesuffix(".")
        if (len(host) > 253 or "." not in host or host == "home.arpa" or
                host.endswith((".localhost", ".local", ".internal", ".home.arpa"))):
            return None
        labels = host.split(".")
        if any(not re.fullmatch(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", part) for part in labels):
            return None
        if re.fullmatch(r"[0-9]+|0x[0-9a-f]*", labels[-1]):
            address = ipaddress.IPv4Address(host)
            if (not address.is_global or address.is_multicast or
                    host.startswith(("192.0.0.", "192.88.99."))):
                return None
        return urlunsplit((p.scheme, p.netloc, p.path, p.query, ""))
    except (ValueError, TypeError):
        return None


class SearchFailure(Exception):
    def __init__(self, code, diagnostics):
        super().__init__(code)
        self.code, self.diagnostics = code, diagnostics


def failure_reason(error):
    """Fixed public categories only: no URL, query, exception message or traceback."""
    import socket
    import ssl
    import httpx
    from searx.exceptions import (SearxEngineCaptchaException,
                                  SearxEngineTooManyRequestsException,
                                  SearxEngineAccessDeniedException)
    chain, seen = [], set()
    while isinstance(error, BaseException) and id(error) not in seen:
        seen.add(id(error)); chain.append(error)
        error = error.__cause__ or error.__context__
    if any(isinstance(e, SearxEngineCaptchaException) for e in chain):
        return "captcha"
    if any(isinstance(e, SearxEngineTooManyRequestsException) for e in chain):
        return "rate_limited"
    if any(isinstance(e, SearxEngineAccessDeniedException) for e in chain):
        return "access_denied"
    if any(isinstance(e, ssl.SSLCertVerificationError) for e in chain):
        return "certificate"
    if any(isinstance(e, ssl.SSLError) for e in chain):
        return "tls"
    if any(isinstance(e, socket.gaierror) for e in chain):
        return "dns"
    if any(isinstance(e, (httpx.TimeoutException, TimeoutError)) for e in chain):
        return "timeout"
    if any(isinstance(e, (ValueError, RecursionError)) for e in chain):
        return "invalid_response"
    for e in chain:
        if isinstance(e, httpx.HTTPStatusError):
            code = e.response.status_code
            return "rate_limited" if code == 429 else "access_denied" if code in (401, 402, 403) else "http_error"
    if any(isinstance(e, (httpx.ConnectError, httpx.NetworkError, OSError)) for e in chain):
        return "connection"
    return "internal"


def install_diagnostics():
    from searx.search.processors import PROCESSORS
    for name in ENGINES:
        processor = PROCESSORS.get(name)
        if processor is None:
            continue
        original = processor.handle_exception

        def capture(container, error, *args, _original=original, _name=name, **kwargs):
            # Each lookup owns its ResultContainer, including late worker failures.
            container.__dict__.setdefault("pocket_failures", {})[_name] = failure_reason(error)
            return _original(container, error, *args, **kwargs)

        processor.handle_exception = capture

def initialize():
    # No general SearXNG webapp, network probe, plugins or unrelated engines.
    # JSON is also valid YAML; no secret or personal data is stored in settings.
    # The embedded engine omits SearXNG's unused browser UI. Its settings schema
    # still requires existing static/template directories, including on Android.
    empty_ui = Path(__file__).with_name("empty-ui")
    empty_ui.mkdir(exist_ok=True)
    settings = {
        "use_default_settings": {"engines": {"keep_only": list(ENGINES)}},
        "general": {"debug": False, "enable_metrics": False},
        "search": {"autocomplete": "", "formats": ["json"], "safe_search": 0},
        "server": {"secret_key": "pocket-search-has-no-web-session", "limiter": False,
                   "public_instance": False, "image_proxy": False},
        "outgoing": {"request_timeout": ENGINE_TIMEOUT, "max_request_timeout": ENGINE_TIMEOUT + 1,
                     "pool_connections": 6, "pool_maxsize": 3, "enable_http2": True},
        "valkey": {"url": False},
        "ui": {"static_path": str(empty_ui), "templates_path": str(empty_ui)},
        "engines": ([{"name": name, "disabled": False, "timeout": ENGINE_TIMEOUT} for name in PRIMARY_ENGINES] +
                    [{"name": name, "engine": "xpath", "search_url": url + "?q={query}",
                      "url_xpath": ".//link/text()", "title_xpath": ".//title/text()", "content_xpath": ".//description/text()",
                      "shortcut": shortcut, "categories": ["general"], "disabled": False, "timeout": ENGINE_TIMEOUT}
                     for name, (url, shortcut) in APIS.items()]),
    }
    # This file contains public configuration only, never the query or token.
    config = Path(__file__).with_name("settings.json")
    config.write_text(json.dumps(settings), encoding="utf-8")
    os.environ["SEARXNG_SETTINGS_PATH"] = str(config)
    logging.disable(logging.CRITICAL)  # engine exceptions may contain the query URL
    import searx
    import searx.cache
    import searx.sqlitedb
    searx.sqlitedb.SQLiteAppl.SQLITE_CONNECT_ARGS["uri"] = True
    # An in-process shared-memory SQLite DB per public engine cache. No file,
    # WAL, query, response, engine token, or suggestion survives the process.
    original = searx.cache.ExpireCacheCfg.__post_init__

    def memory_cache(self):
        self.db_url = "file:pocket_" + re.sub(r"\W", "_", self.name) + "?mode=memory&cache=shared"
        original(self)

    searx.cache.ExpireCacheCfg.__post_init__ = memory_cache
    import searx.search
    searx.search.initialize(check_network=False, enable_metrics=False)
    from searx.search.processors import PROCESSORS
    for name in APIS:
        PROCESSORS[name].engine.request = exa_request if name == EXA else api_request(name)
        PROCESSORS[name].engine.response = exa_response if name == EXA else api_response(name)
    PROCESSORS[DDG].engine.request = duckduckgo_request
    PROCESSORS[DDG].engine.response = duckduckgo_response
    PROCESSORS["wikipedia"].engine.request = wiki_request
    PROCESSORS["wikipedia"].engine.response = wiki_response
    install_diagnostics()
    from flask import Flask
    from flask_babel import Babel
    app = Flask("pocket_search")
    Babel(app)
    return app


def suspended_reason(error_type):
    # A paused engine skipped the network entirely. It cannot populate the
    # per-request exception hook. Never forward the provider's raw error.
    return {
        "searx.exceptions.SearxEngineTooManyRequestsException": "rate_limited",
        "searx.exceptions.SearxEngineAccessDeniedException": "access_denied",
        "searx.exceptions.SearxEngineCaptchaException": "captcha",
    }.get(error_type, "suspended")


def search(app, query, language, mode="auto"):
    global _last_exa
    from searx.search import Search
    from searx.search.models import SearchQuery, EngineRef
    # A user cannot select engines, invoke bangs or turn a result into a fetch.
    sources, seen, failed, diagnostics, attempted = [], set(), set(), {}, []
    # Include pacing and every stage in the Android loopback read budget (24 seconds).
    deadline = time.monotonic() + 21.0
    from searx.search.processors import PROCESSORS
    news = mode == "news" or (mode == "auto" and news_query(query))
    fallback = (("pocket gdelt",), ("pocket hn", "pocket wikifeeds")) if news else (("pocket wiby", "wikipedia"),)
    stages = ((EXA,), (DDG,)) if len(query) < 500 else ((EXA,),)
    stages += fallback
    if re.search(r"[а-яё]", query, re.I):
        language = "ru"
    with app.test_request_context("/search", method="POST"):
        for engines in stages:
            # A second model decision can arrive almost immediately. Space
            # refinements before starting the upstream timeout, never retry a 429.
            if EXA in engines and not PROCESSORS[EXA].suspended_status.is_suspended:
                wait = _last_exa + EXA_INTERVAL - time.monotonic()
                if wait > 0:
                    time.sleep(wait)
                _last_exa = time.monotonic()
            remaining = deadline - time.monotonic()
            if remaining < 0.25:
                break
            attempted.extend(engines)
            request = SearchQuery(query, [EngineRef(name, "general") for name in engines],
                                  lang="ru-RU" if language == "ru" else "en-US",
                                  engine_data={e: {"mode": "news" if news else "general"} for e in (EXA, DDG)},
                                  safesearch=0, pageno=1, timeout_limit=min(ENGINE_TIMEOUT, remaining))
            result = Search(request).search()
            hits = result.get_ordered_results()
            if news:
                hits = sorted(hits, key=lambda hit: hit.get("publishedDate") or datetime.min.replace(tzinfo=timezone.utc), reverse=True)
            for hit in hits:
                url = public_url(hit.get("url", ""))
                if not url or url in seen:
                    continue
                text = clean_text(hit.get("content", ""), 1200)
                title = clean_text(hit.get("title", ""), 240)
                if not text and not title:
                    continue
                seen.add(url)
                source = {"citation": "W" + str(len(sources) + 1), "url": url,
                          "title": title, "text": text or title}
                if DDG in engines:
                    source["engine"] = DDG
                if hit.get("pocket_headline_only") or not text:
                    source["headlineOnly"] = True
                published = hit.get("publishedDate")
                if isinstance(published, datetime):
                    source["published"] = published.isoformat()
                if hit.get("pocket_publisher"):
                    source["publisher"] = clean_text(hit["pocket_publisher"], 120)
                sources.append(source)
                if len(sources) == 6:
                    break
            failures = getattr(result, "pocket_failures", {})
            for engine, error_type, suspended in result.unresponsive_engines:
                failed.add(str(engine))
                diagnostics[str(engine)] = (suspended_reason(error_type) if suspended else
                                            failures.get(str(engine), "timeout"))
            if sources:
                break
        details = [{"engine": name, "reason": diagnostics[name]} for name in sorted(diagnostics)]
        if not sources and all(name in failed for name in attempted):
            raise SearchFailure("engines_unavailable", details)
        return {"query": query, "sources": sources, "failedEngines": sorted(failed),
                "diagnostics": details, "attemptedEngines": attempted,
                "engine": "SearXNG", "noEvidence": not sources, "mode": "news" if news else "general",
                "retryable": not sources and len(failed) < len(attempted)}


def serve(app, token):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.0"

        def log_message(self, *_):
            pass

        def handle(self):
            self.request.settimeout(3)
            super().handle()

        def do_POST(self):
            if self.path != "/search" or not hmac.compare_digest(
                    self.headers.get("Authorization", ""), "Bearer " + token):
                self.reply(403, {"error": "forbidden"})
                return
            if self.headers.get("Origin") or self.headers.get("Transfer-Encoding"):
                self.reply(403, {"error": "forbidden"})
                return
            try:
                size = int(self.headers.get("Content-Length", "0"))
                if not 0 < size <= MAX_BODY:
                    raise ValueError()
                body = json.loads(self.rfile.read(size))
                query, language, mode = body.get("query"), body.get("language", "ru"), body.get("mode", "auto")
                if (not isinstance(query, str) or not query.strip()
                        or len(query) > MAX_QUERY or language not in ("ru", "en")
                        or mode not in ("auto", "news", "general") or set(body) - {"query", "language", "mode"}):
                    raise ValueError()
            except (ValueError, TypeError, AttributeError):
                self.reply(400, {"error": "invalid_query"})
                return
            try:
                self.reply(200, search(app, query.strip(), language, mode))
            except SearchFailure as error:
                self.reply(502, {"error": error.code, "diagnostics": error.diagnostics, "retryable": False})
            except Exception:
                self.reply(502, {"error": "search_internal_error"})

        def reply(self, code, body):
            raw = json.dumps(body, ensure_ascii=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(raw)

    with HTTPServer(("127.0.0.1", 0), Handler) as server:
        server.timeout = 1
        print(json.dumps({"ready": True, "port": server.server_port}), flush=True)
        server.serve_forever(poll_interval=0.2)


def main():
    os.umask(0o077)
    os.setsid()
    try:
        # Kill the short-lived child when Android retires the hosting process.
        ctypes.CDLL(None).prctl(1, signal.SIGKILL, 0, 0, 0)
    except (AttributeError, OSError):
        pass
    signal.alarm(60)  # hard deadline, including imports and a stuck upstream
    line = sys.stdin.buffer.readline(4097)
    control = json.loads(line)
    token = control.get("token", "")
    if not isinstance(token, str) or not re.fullmatch("[a-f0-9]{64}", token):
        raise ValueError("invalid capability")
    serve(initialize(), token)


if __name__ == "__main__":
    try:
        main()
    except Exception:
        # No traceback: native host presents a fixed error without personal data.
        print(json.dumps({"ready": False, "error": "startup_failed"}), flush=True)
        sys.exit(1)
