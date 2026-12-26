"""Offline Play search contracts. Supply a prepared SearXNG path to test the scheduler too."""
from contextlib import ExitStack
import importlib.util
import json
from pathlib import Path
import socket
import sys
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parents[1]
HOST = None
if __name__ == '__main__' and len(sys.argv) > 1 and Path(sys.argv[1]).is_dir():
    HOST = Path(sys.argv.pop(1))
    sys.path.insert(0, str(HOST))
spec = importlib.util.spec_from_file_location('play_search', ROOT / 'distribution/play/search/server.py')
search = importlib.util.module_from_spec(spec)
spec.loader.exec_module(search)


DDG_PAGE = b"""<html><body><div id="links">
<div class="result web-result"><h2><a href="https://developer.android.com/camera">Android</a></h2>
<a class="result__snippet"><b>CameraX</b> documentation<script>UNTRUSTED</script></a></div>
<div class="result web-result result--ad"><h2><a href="https://ads.example/">UNTRUSTED</a></h2></div>
<div class="web-result"><h2><a href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fpage%3Fa%3D1%26b%3D2&amp;rut=x">Reference</a></h2></div>
<div class="web-result"><h2><a href="/l/?uddg=http%3A%2F%2F127.0.0.1%2F">UNTRUSTED</a></h2></div>
<div class="web-result"><h2><a href="/l/?uddg=https://a.example&amp;uddg=https://b.example">UNTRUSTED</a></h2></div>
<div class="web-result"><h2><a href="javascript:void(0)">UNTRUSTED</a></h2></div>
<div class="web-result"><h2><a href="https://duckduckgo.com/y.js">UNTRUSTED</a></h2></div>
</div></body></html>"""


def exa_result(text):
    return {'jsonrpc': '2.0', 'id': 1, 'result': {'content': [{'type': 'text', 'text': text}]}}


def digest_story(title, text, url):
    link = {'title': title, 'content_urls': {'desktop': {'page': url}}}
    return {'story': text, 'links': [link]}


DIGEST = {'news': [
    digest_story('Москва', 'В <b>Москве</b> открыли музей.', 'https://ru.wikipedia.org/wiki/Moscow'),
    digest_story('Омск', 'Новости Омска.', 'https://ru.wikipedia.org/wiki/Omsk'),
    digest_story('Москва', 'Москва', 'https://example.org/wiki/no'),
    digest_story('Москва', 'Москва', 'http://127.0.0.1/'),
    None,
]}


class PlayProviderTests(unittest.TestCase):
    def test_fixed_api_routes_and_request_parameters(self):
        query = 'Linux today & tags=all?'
        for name, host in [('pocket wiby', 'wiby.me'), ('pocket hn', 'hn.algolia.com'),
                           ('pocket gdelt', 'api.gdeltproject.org'), ('wikipedia', 'ru.wikipedia.org')]:
            fn = search.wiki_request if name == 'wikipedia' else search.api_request(name)
            with patch.object(search, '_last_gdelt', -100), patch.object(search.time, 'time', return_value=100000):
                args = fn(query, {'headers': {}, 'language': 'ru-RU'})
            url = urlsplit(args['url'])
            self.assertEqual((url.scheme, url.netloc, args['method']), ('https', host, 'GET'))
            self.assertFalse(args['allow_redirects'])
            self.assertEqual(args['headers']['User-Agent'], search.APP_AGENT)
            fields = parse_qs(url.query)
            key = {'wikipedia': 'srsearch', 'pocket wiby': 'q'}.get(name, 'query')
            self.assertEqual(fields[key], [query])
            if name == 'pocket gdelt':
                self.assertEqual(fields['timespan'], ['1d'])
            if name == 'pocket hn':
                self.assertEqual(fields['numericFilters'], ['created_at_i>13600'])
                self.assertEqual(fields['tags'], ['story'])

    def test_digest_local_filter_and_language(self):
        request = search.api_request('pocket wikifeeds')
        for query, titles in [('новости сегодня', ['Москва', 'Омск']), ('Москва новости', ['Москва']),
                              ('новости Нефтекамск', [])]:
            args = request(query, {'headers': {}, 'language': 'ru-RU'})
            self.assertRegex(args['url'], r'^https://ru\.wikipedia\.org/api/rest_v1/feed/featured/\d{4}/\d{2}/\d{2}$')
            self.assertNotIn(query, json.dumps(args['headers'], ensure_ascii=False))
            hits = search.digest_results(DIGEST, args, 'ru.wikipedia.org')
            self.assertEqual([h['title'] for h in hits], titles)
            self.assertNotIn('<b>', str(hits))
        self.assertTrue(request('science', {'headers': {}})['url'].startswith('https://en.wikipedia.org/'))

    def test_untrusted_links_and_markup(self):
        for url in (None, 123, 'javascript:alert(1)', 'https://x@host.test', 'http://192.168.0.1/',
                    'file:///private', 'http://localhost/', 'http://foo.local/', 'http://internal.home.arpa/'):
            self.assertIsNone(search.public_url(url))
        self.assertEqual(search.clean_text('<b>Text</b> &amp; more', 8), 'Text & m')
        self.assertEqual(search.clean_text({'title': 'invalid'}, 80), '')


@unittest.skipUnless(HOST, 'Provide the SearXNG host directory to run scheduler integration tests')
class PlaySchedulerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        work = tempfile.TemporaryDirectory()
        cls.addClassCleanup(work.cleanup)
        search.__file__ = str(Path(work.name) / 'server.py')
        # Windows asyncio constructs a local socket pair while creating its event loop.
        connect = socket.socket.connect
        def local_only(sock, address):
            if address[0] not in ('127.0.0.1', '::1'):
                raise AssertionError('unexpected startup network')
            return connect(sock, address)

        with patch.object(socket.socket, 'connect', local_only):
            cls.app = search.initialize()
        from searx.search.processors import PROCESSORS
        cls.engines = PROCESSORS
        assert set(PROCESSORS) == set(search.ENGINES)

    def setUp(self):
        import httpx
        from searx.extended_types import SXNG_Response

        self.responses = {}
        self.calls = []
        self.params = {}
        stack = ExitStack()
        self.addCleanup(stack.close)
        stack.enter_context(patch.object(search, '_last_gdelt', -100))
        stack.enter_context(patch.object(search, 'EXA_INTERVAL', 0))
        stack.enter_context(patch.object(socket.socket, 'connect', side_effect=AssertionError('unexpected network')))

        def respond(name, params):
            self.calls.append(name)
            self.params[name] = params
            if name == search.EXA:
                payload = self.responses.get(name, exa_result(''))
            elif name == search.DDG:
                payload = self.responses.get(name, b'<div id="links"></div>')
            else:
                payload = self.responses[name]
            status, payload = payload if isinstance(payload, tuple) else (200, payload)
            if isinstance(payload, Exception):
                raise payload
            args = {'content': payload} if isinstance(payload, bytes) else {'json': payload}
            if name == search.EXA and isinstance(payload, bytes):
                args['headers'] = {'content-type': 'text/event-stream'}
            if name == search.DDG:
                args['headers'] = {'content-type': 'text/html; charset=utf-8'}
            return SXNG_Response(status, request=httpx.Request(params['method'], params['url']), **args)

        for name, engine in self.engines.items():
            engine.suspended_status.resume()
            stack.enter_context(patch.object(engine, '_send_http_request',
                                             side_effect=lambda params, n=name: respond(n, params)))

    def test_duckduckgo_after_exa_429_returns_evidence_and_avoids_more_requests(self):
        self.responses = {search.EXA: (429, b'{}'), search.DDG: DDG_PAGE}
        query = 'Android CameraX & q=test'
        for attempt in range(2):
            result = search.search(self.app, query, 'en', 'general')
            self.assertEqual(result['attemptedEngines'], [search.EXA, search.DDG])
            self.assertEqual(result['diagnostics'], [{'engine': search.EXA, 'reason': 'rate_limited'}])
            hits = result['sources']
            self.assertEqual([s['url'] for s in hits], ['https://developer.android.com/camera',
                                                        'https://example.org/page?a=1&b=2'])
            self.assertEqual([s['citation'] for s in hits], ['W1', 'W2'])
            self.assertTrue(all(h['engine'] == 'duckduckgo' for h in hits))
            self.assertEqual(hits[0]['text'], 'CameraX documentation')
            self.assertTrue(hits[1]['headlineOnly'])
            self.assertNotIn('UNTRUSTED', str(hits))
            params = self.params[search.DDG]
            self.assertEqual(params['url'], 'https://html.duckduckgo.com/html/')
            self.assertEqual(params['method'], 'POST')
            self.assertFalse(params['allow_redirects'])
            self.assertEqual(params['cookies'], {})
            self.assertEqual(params['headers']['User-Agent'], search.APP_AGENT)
            self.assertEqual(params['data'], {'q': query, 'kl': 'us-en', 'b': ''})
        self.assertEqual(self.calls, [search.EXA, search.DDG, search.DDG])

    def test_exa_json_rpc_quota_is_suspended(self):
        self.responses = {search.EXA: {'jsonrpc': '2.0', 'id': 1,
                          'error': {'code': -32000, 'message': 'RateLimit exceeded PRIVATE'}},
                          search.DDG: DDG_PAGE}
        for _ in range(2):
            result = search.search(self.app, 'documentation', 'en')
            self.assertEqual(result['diagnostics'], [{'engine': search.EXA, 'reason': 'rate_limited'}])
            self.assertEqual(len(result['sources']), 2)
            self.assertNotIn('PRIVATE', str(result))
        self.assertEqual(self.calls.count(search.EXA), 1)

    def test_duckduckgo_news_and_rpc_limit(self):
        blocked = {'jsonrpc': '2.0', 'id': 1, 'result': {'isError': True,
                   'content': [{'type': 'text', 'text': 'quota reached PRIVATE'}]}}
        self.responses = {search.EXA: blocked, search.DDG: DDG_PAGE}
        for query, period in [('новости Нефтекамска сегодня', 'd'), ('Нефтекамск', 'w')]:
            result = search.search(self.app, query, 'en', 'news')
            self.assertEqual(result['mode'], 'news')
            self.assertEqual(len(result['sources']), 2)
            self.assertNotIn('PRIVATE', str(result))
            self.assertEqual(self.params[search.DDG]['data'], {'q': query, 'kl': 'ru-ru', 'b': '', 'df': period})
        self.assertEqual(self.calls, [search.EXA, search.DDG, search.DDG])

    def test_duckduckgo_challenge_falls_back_once_without_redirecting(self):
        for status in (200, 202):
            self.engines[search.DDG].suspended_status.resume()
            self.calls.clear()
            self.responses = {search.DDG: (status, b'<form id="challenge-form"></form>' + DDG_PAGE),
                              'pocket wiby': [], 'wikipedia': {'query': {'search': [{'pageid': 2, 'title': 'Test'}]}}}
            for _ in range(2):
                result = search.search(self.app, 'lookup', 'en')
                self.assertEqual(result['diagnostics'], [{'engine': search.DDG, 'reason': 'captcha'}])
                self.assertEqual(result['sources'][0]['url'], 'https://en.wikipedia.org/?curid=2')
                self.assertNotIn('engine', result['sources'][0])
            self.assertEqual(self.calls.count(search.DDG), 1)

    def test_duckduckgo_rejects_unusable_pages_and_wrong_origin(self):
        import httpx
        from searx.extended_types import SXNG_Response
        for url, status, mime, content in [
                (search.DDG_URL, 302, 'text/html', DDG_PAGE),
                (search.DDG_URL, 200, 'text/html', b'  '),
                (search.DDG_URL, 200, 'text/html', b'<html>unexpected</html>'),
                (search.DDG_URL, 200, 'text/html', b'x' * (search.MAX_RESPONSE + 1)),
                (search.DDG_URL, 200, 'text/javascript', DDG_PAGE),
                ('https://example.org/', 200, 'text/html', DDG_PAGE)]:
            resp = SXNG_Response(status, request=httpx.Request('POST', url),
                                 content=content, headers={'content-type': mime})
            with self.assertRaises(ValueError):
                search.duckduckgo_response(resp)

    def test_duckduckgo_skips_long_query_without_truncating(self):
        self.responses = {'pocket wiby': [], 'wikipedia': {'query': {'search': []}}}
        result = search.search(self.app, 'x' * 500, 'en')
        self.assertNotIn(search.DDG, result['attemptedEngines'])
        self.assertNotIn(search.DDG, self.calls)
        self.assertTrue(result['noEvidence'])

    def test_exa_general_call_sse_no_secondary_requests(self):
        content = ('Title: <b>Python</b> docs\nURL: https://docs.python.org/3/\nPublished: N/A\n'
                   'Author: N/A\nHighlights:\n# Py\n[Docs](https://example.org/) <em>guide</em>\n'
                   'URL: http://127.0.0.1/ignored\n\n---\n\nTitle: Private\nURL: http://192.168.0.1/\n'
                   '\n---\n\nTitle: Reference\nURL: https://example.org/ref\nPublished: 2026-12-23T12:00:00Z\n'
                   'Author: Project\nText: Details')
        payload = json.dumps(exa_result(content))
        self.responses = {search.EXA: ('event: message\r\ndata: {"method":"progress"}\r\n\r\n'
                                      'data: ' + payload + '\r\n\r\n').encode()}
        result = search.search(self.app, 'Python & a=1', 'en')
        self.assertEqual(self.calls, [search.EXA])
        req = self.params[search.EXA]
        self.assertEqual((req['method'], req['url'], req['allow_redirects']), ('POST', search.EXA_URL, False))
        self.assertEqual(req['headers']['User-Agent'], search.APP_AGENT)
        self.assertEqual(req['json']['method'], 'tools/call')
        self.assertEqual(req['json']['params']['name'], 'web_search_exa')
        args = req['json']['params']['arguments']
        self.assertEqual(set(args), {'query', 'numResults', 'objective'})
        self.assertEqual(args['query'], 'Python & a=1')
        self.assertIn('official', args['objective'])
        self.assertEqual(result['diagnostics'], [])
        self.assertEqual({row['url'] for row in result['sources']},
                         {'https://docs.python.org/3/', 'https://example.org/ref'})
        self.assertTrue(any('Docs guide' in r['text'] for r in result['sources']))

    def test_exa_news_date_order(self):
        self.responses = {search.EXA: exa_result(
            'Title: Archive\nURL: https://example.com/old\nPublished: N/A\nAuthor: A\nText: Archive\n---\n'
            'Title: New\nURL: https://example.com/new\nPublished: 2026-12-25T01:02:03Z\nAuthor: A\nText: News')}
        result = search.search(self.app, 'Нефтекамск', 'ru', 'news')
        self.assertEqual(self.calls, [search.EXA])
        self.assertIn('recent', self.params[search.EXA]['json']['params']['arguments']['objective'])
        self.assertEqual(result['sources'][0]['title'], 'New')
        self.assertEqual(result['sources'][0]['published'], '2026-12-25T01:02:03+00:00')

    def test_exa_invalid_rpc_rate_limits_and_query_language(self):
        for bad in (b'<script>alert(0)</script>', {**exa_result('PRIVATE'), 'id': 2},
                    {'jsonrpc': '2.0', 'id': 1, 'method': 'tools/call', 'params': {'name': 'other'}},
                    b'X' * (search.MAX_RESPONSE + 1),
                    {'jsonrpc': '2.0', 'id': 1, 'result': {'isError': True,
                      'content': [{'type': 'text', 'text': 'PRIVATE: rate limit'}]}}):
            self.engines[search.EXA].suspended_status.resume()
            self.responses = {search.EXA: bad, 'pocket wiby': [],
                              'wikipedia': {'query': {'search': [{'title': 'Москва', 'pageid': 1}]}}}
            result = search.search(self.app, 'Москва', 'en')
            self.assertEqual(len(result['sources']), 1)
            self.assertEqual(result['sources'][0]['url'], 'https://ru.wikipedia.org/?curid=1')
            self.assertEqual(result['failedEngines'], [search.EXA])
            self.assertNotIn('PRIVATE', str(result))
        self.assertEqual(result['diagnostics'][0]['reason'], 'rate_limited')

    def test_general_mixed_results_and_malformed_rows(self):
        self.responses = {
            'wikipedia': {'query': {'search': [None, {'pageid': 7, 'title': 'Example', 'snippet': '<b>Fact</b>'}]}},
            'pocket wiby': [{'URL': 'http://127.0.0.1/', 'Title': 'Private'},
                            {'URL': 'https://example.org/', 'Title': 'Page', 'Snippet': 'Some text.'}],
        }
        result = search.search(self.app, 'question', 'en')
        self.assertEqual(result['failedEngines'], [])
        self.assertEqual({row['text'] for row in result['sources']}, {'Fact', 'Some text.'})
        self.assertCountEqual(self.calls, [search.EXA, search.DDG, 'pocket wiby', 'wikipedia'])

    def test_primary_success_avoids_fallback_and_orders_dates(self):
        self.responses['pocket gdelt'] = {'articles': [
            {'url': 'https://example.org/a', 'title': 'First', 'seendate': '20260101T101010Z'},
            {'url': 'https://example.org/b', 'title': 'Second', 'seendate': '20260102T101010Z'},
        ]}
        result = search.search(self.app, 'science', 'en', 'news')
        self.assertEqual(self.calls, [search.EXA, search.DDG, 'pocket gdelt'])
        self.assertEqual(result['sources'][0]['title'], 'Second')
        self.assertTrue(result['sources'][0]['headlineOnly'])

    def test_empty_primary_runs_both_fallbacks_and_throttles_next_primary(self):
        self.responses = {'pocket gdelt': {'articles': []}, 'pocket wikifeeds': DIGEST,
                          'pocket hn': {'hits': [{'title': 'HN', 'url': 'https://example.org/h', 'created_at_i': 100}]}}
        for _ in range(2):
            result = search.search(self.app, 'Москва новости', 'ru')
            self.assertEqual({h['title'] for h in result['sources']}, {'Москва', 'HN'})
        self.assertEqual(self.calls.count('pocket gdelt'), 1)
        self.assertIn({'engine': 'pocket gdelt', 'reason': 'rate_limited'}, result['diagnostics'])

    def test_invalid_json_and_offline_hn_keep_wikipedia(self):
        import httpx
        self.responses = {'pocket gdelt': b'<html>PRIVATE</html>', 'pocket wikifeeds': DIGEST,
                          'pocket hn': httpx.ConnectError('PRIVATE')}
        result = search.search(self.app, 'новости сегодня', 'ru')
        self.assertEqual(len(result['sources']), 2)
        self.assertNotIn('PRIVATE', str(result))
        self.assertIn({'engine': 'pocket gdelt', 'reason': 'invalid_response'}, result['diagnostics'])

    def test_all_failures_are_reported_without_exception_text(self):
        self.responses = {search.EXA: b'bad', search.DDG: b'bad', 'wikipedia': {'error': 'PRIVATE'}, 'pocket wiby': b'X' * (search.MAX_RESPONSE + 1)}
        with self.assertRaises(search.SearchFailure) as failure:
            search.search(self.app, 'question', 'ru')
        self.assertEqual(failure.exception.code, 'engines_unavailable')
        self.assertEqual([e['reason'] for e in failure.exception.diagnostics], ['invalid_response'] * 4)


if __name__ == '__main__':
    unittest.main()
