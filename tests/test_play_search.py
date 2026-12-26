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


PARALLEL_DATA = {'results': [
    {'url': 'https://developer.android.com/camera', 'title': 'Android',
     'excerpts': ['# CameraX', '[documentation](https://example.org/extra)'], 'publish_date': '2026-12-24'},
    {'url': 'https://example.org/page?a=1&b=2', 'title': 'Reference', 'publish_date': '2026-99-99'},
    {'url': 'https://developer.android.com/camera#second', 'title': 'UNTRUSTED'},
    {'url': 'http://127.0.0.1/', 'title': 'UNTRUSTED'},
    {'url': 'javascript:void(0)', 'title': 'UNTRUSTED'},
    {'url': 'https://example.org/ignored', 'title': None},
    None,
]}


def exa_result(text):
    return {'jsonrpc': '2.0', 'id': 1, 'result': {'content': [{'type': 'text', 'text': text}]}}


def parallel_event():
    envelope = exa_result(json.dumps(PARALLEL_DATA))
    envelope['result']['structuredContent'] = PARALLEL_DATA
    return ('event: message\r\ndata: ' + json.dumps(envelope) + '\r\n\r\n').encode()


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

    def test_parallel_rejects_invalid_keys(self):
        for key in ['x' * 513, 'x\r\nHost: proxy', 'non ascii', 'я', None, False, {}]:
            with self.assertRaises(ValueError):
                search.parallel_request(key)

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
            elif name == search.PARALLEL:
                payload = self.responses.get(name, exa_result('{"results":[]}'))
            else:
                payload = self.responses[name]
            status, payload = payload if isinstance(payload, tuple) else (200, payload)
            if isinstance(payload, Exception):
                raise payload
            args = {'content': payload} if isinstance(payload, bytes) else {'json': payload}
            if name in (search.EXA, search.PARALLEL) and isinstance(payload, bytes):
                args['headers'] = {'content-type': 'text/event-stream'}
            return SXNG_Response(status, request=httpx.Request(params['method'], params['url']), **args)

        for name, engine in self.engines.items():
            engine.suspended_status.resume()
            stack.enter_context(patch.object(engine, '_send_http_request',
                                             side_effect=lambda params, n=name: respond(n, params)))

    def test_parallel_after_exa_429_returns_evidence_and_avoids_more_requests(self):
        self.responses = {search.EXA: (429, b'{}'), search.PARALLEL: parallel_event()}
        query = 'Android CameraX & q=test'
        for attempt in range(2):
            result = search.search(self.app, query, 'en', 'general')
            self.assertEqual(result['attemptedEngines'], [search.EXA, search.PARALLEL])
            self.assertEqual(result['diagnostics'], [{'engine': search.EXA, 'reason': 'rate_limited'}])
            hits = result['sources']
            self.assertEqual([s['url'] for s in hits], ['https://developer.android.com/camera',
                                                        'https://example.org/page?a=1&b=2'])
            self.assertEqual([s['citation'] for s in hits], ['W1', 'W2'])
            self.assertTrue(all(h['engine'] == search.PARALLEL for h in hits))
            self.assertEqual(hits[0]['text'], 'CameraX documentation')
            self.assertTrue(hits[1]['headlineOnly'])
            self.assertNotIn('UNTRUSTED', str(hits))
            params = self.params[search.PARALLEL]
            self.assertEqual(params['url'], 'https://mcp.parallel.ai/mcp?tools=web_search')
            self.assertEqual(params['method'], 'POST')
            self.assertFalse(params['allow_redirects'])
            self.assertEqual(params['cookies'], {})
            self.assertEqual(params['headers']['User-Agent'], search.APP_AGENT)
            self.assertNotIn('Authorization', params['headers'])
            self.assertEqual(params['json']['params']['name'], 'web_search')
            self.assertEqual(params['json']['params']['arguments']['search_queries'], [query])
            self.assertTrue(hits[0]['published'].startswith('2026-12-24'))
            self.assertNotIn('published', hits[1])
        self.assertEqual(self.calls, [search.EXA, search.PARALLEL, search.PARALLEL])

    def test_exa_json_rpc_quota_is_suspended(self):
        self.responses = {search.EXA: {'jsonrpc': '2.0', 'id': 1,
                          'error': {'code': -32000, 'message': 'RateLimit exceeded PRIVATE'}},
                          search.PARALLEL: parallel_event()}
        for _ in range(2):
            result = search.search(self.app, 'documentation', 'en')
            self.assertEqual(result['diagnostics'], [{'engine': search.EXA, 'reason': 'rate_limited'}])
            self.assertEqual(len(result['sources']), 2)
            self.assertNotIn('PRIVATE', str(result))
        self.assertEqual(self.calls.count(search.EXA), 1)

    def test_parallel_news_and_exa_rpc_limit(self):
        blocked = {'jsonrpc': '2.0', 'id': 1, 'result': {'isError': True,
                   'content': [{'type': 'text', 'text': 'quota reached PRIVATE'}]}}
        self.responses = {search.EXA: blocked, search.PARALLEL: exa_result(json.dumps(PARALLEL_DATA))}
        for query in ['новости Нефтекамска сегодня', 'Нефтекамск']:
            result = search.search(self.app, query, 'en', 'news')
            self.assertEqual(result['mode'], 'news')
            self.assertEqual(len(result['sources']), 2)
            self.assertNotIn('PRIVATE', str(result))
            args = self.params[search.PARALLEL]['json']['params']['arguments']
            self.assertEqual(args['search_queries'], [query])
            self.assertIn('recent news', args['objective'])
        self.assertEqual(self.calls, [search.EXA, search.PARALLEL, search.PARALLEL])

    def test_parallel_rate_limit_moves_to_remaining_providers(self):
        for failure in [(429, b'{}'), {'jsonrpc': '2.0', 'id': 1, 'error': {'message': 'quota PRIVATE'}}]:
            self.engines[search.PARALLEL].suspended_status.resume()
            self.calls.clear()
            self.responses = {search.PARALLEL: failure,
                              'pocket wiby': [], 'wikipedia': {'query': {'search': [{'pageid': 2, 'title': 'Test'}]}}}
            for _ in range(2):
                result = search.search(self.app, 'lookup', 'en')
                self.assertEqual(result['diagnostics'], [{'engine': search.PARALLEL, 'reason': 'rate_limited'}])
                self.assertEqual(result['sources'][0]['url'], 'https://en.wikipedia.org/?curid=2')
                self.assertNotIn('engine', result['sources'][0])
                self.assertNotIn('PRIVATE', str(result))
            self.assertEqual(self.calls.count(search.PARALLEL), 1)

    def test_parallel_session_key_is_only_sent_to_parallel(self):
        secret = 'TEST-KEY-ONLY'
        self.responses = {search.PARALLEL: (401, b'{}'), 'pocket wiby': [],
                          'wikipedia': {'query': {'search': [{'pageid': 7, 'title': 'OK'}]}}}
        with patch.object(self.engines[search.PARALLEL].engine, 'request', search.parallel_request(secret)):
            result = search.search(self.app, 'question', 'ru')
        self.assertCountEqual(self.calls, [search.EXA, search.PARALLEL, 'pocket wiby', 'wikipedia'])
        self.assertEqual(self.calls.count(search.PARALLEL), 1)
        self.assertNotIn(secret, str(result))
        self.assertNotIn(secret, Path(search.__file__).with_name('settings.json').read_text(encoding='utf-8'))
        for provider, request in self.params.items():
            if provider == search.PARALLEL:
                self.assertEqual(request['headers'].pop('Authorization'), 'Bearer ' + secret)
                self.assertFalse(request['allow_redirects'])
            self.assertNotIn(secret, str(request))

    def test_parallel_rejects_unusable_data_and_wrong_origin(self):
        import httpx
        from searx.extended_types import SXNG_Response
        url = search.PARALLEL_URL
        for origin, status, mime, content in [
                (url, 302, 'text/event-stream', parallel_event()),
                (url, 200, 'text/event-stream', b'  '),
                (url, 200, 'application/json', json.dumps(exa_result('{"results":{}}')).encode()),
                (url, 200, 'application/json', json.dumps(exa_result('{"results":[]}') | {'id': 2}).encode()),
                (url, 200, 'application/json', json.dumps(exa_result('{"results":[]}') | {'method': 'run'}).encode()),
                (url, 200, 'application/json', b'x' * (search.MAX_RESPONSE + 1)),
                (url, 200, 'text/html', parallel_event()),
                ('https://example.org/', 200, 'text/event-stream', parallel_event())]:
            resp = SXNG_Response(status, request=httpx.Request('POST', origin),
                                 content=content, headers={'content-type': mime})
            with self.assertRaises(ValueError):
                search.parallel_response(resp)

    def test_parallel_long_query_and_six_result_limit(self):
        query = 'я' * search.MAX_QUERY
        entries = [{'url': 'https://example.org/' + str(i), 'title': 'Page', 'excerpts': ['x' * 4000]}
                   for i in range(10)]
        self.responses = {search.PARALLEL: exa_result(json.dumps({'results': entries}))}
        result = search.search(self.app, query, 'ru')
        self.assertEqual(self.params[search.PARALLEL]['json']['params']['arguments']['search_queries'], [query])
        self.assertEqual(len(result['sources']), 6)
        self.assertTrue(all(len(s['text']) == 1200 for s in result['sources']))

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
        self.assertCountEqual(self.calls, [search.EXA, search.PARALLEL, 'pocket wiby', 'wikipedia'])

    def test_primary_success_avoids_fallback_and_orders_dates(self):
        self.responses['pocket gdelt'] = {'articles': [
            {'url': 'https://example.org/a', 'title': 'First', 'seendate': '20260101T101010Z'},
            {'url': 'https://example.org/b', 'title': 'Second', 'seendate': '20260102T101010Z'},
        ]}
        result = search.search(self.app, 'science', 'en', 'news')
        self.assertEqual(self.calls, [search.EXA, search.PARALLEL, 'pocket gdelt'])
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
        self.responses = {search.EXA: b'bad', search.PARALLEL: b'bad', 'wikipedia': {'error': 'PRIVATE'}, 'pocket wiby': b'X' * (search.MAX_RESPONSE + 1)}
        with self.assertRaises(search.SearchFailure) as failure:
            search.search(self.app, 'question', 'ru')
        self.assertEqual(failure.exception.code, 'engines_unavailable')
        self.assertEqual([e['reason'] for e in failure.exception.diagnostics], ['invalid_response'] * 4)


if __name__ == '__main__':
    unittest.main()
