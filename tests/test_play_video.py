"""Offline Play tests. Exercise pinned yt-dlp and urllib down to the TLS connection."""
import http.client
import io
import json
from pathlib import Path
import re
import socket
import ssl
import subprocess
import sys
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
TOOL = ROOT / 'app/src/main/assets/video/yt-dlp'
sys.path.insert(0, str(TOOL))
sys.path.insert(0, str(ROOT / 'distribution/play/video'))
import launcher as play

URL = 'https://school.example/lessons/123'
MEDIA = b'\0\0\0\x18ftypM4A ' + bytes(range(256)) * 10


def response(content, kind='video/mp4', status=200, extra=''):
    if isinstance(content, str):
        content = content.encode()
    headers = (f'HTTP/1.1 {status} Stub\r\nContent-Type: {kind}\r\n'
               f'Content-Length: {len(content)}\r\n{extra}\r\n')
    return headers.encode() + content


class StubSocket:
    def __init__(self, payload, requests):
        self.payload, self.requests = payload, requests

    def makefile(self, mode):
        return io.BytesIO(self.payload)

    def sendall(self, data):
        self.requests.append(data.decode())

    def close(self):
        pass


class Policy(unittest.TestCase):
    def test_file_only_hosts_agree_with_java(self):
        java = (ROOT / 'app/src/main/java/dev/pocketllama/video/PlayVideoPolicy.java').read_text()
        domains = re.findall(r'"([a-z0-9.-]+)"', java.split('FILE_ONLY = {')[1].split('};')[0])
        self.assertEqual(set(domains), set(play.FILE_ONLY))
        for host in domains:
            for value in (host, 'www.' + host.upper() + '.'):
                with self.assertRaises(play.FileRequired):
                    play.validate('https://' + value + '/test.mp4')

    def test_resolver_filters_each_lookup(self):
        def record(ip):
            return socket.AF_INET, socket.SOCK_STREAM, 6, '', (ip, 443)
        records = iter([[record('10.0.0.1'), record('8.8.8.8')], [record('127.0.0.1')]])
        lookup = play.public_resolver(lambda *args: next(records))
        self.assertEqual(lookup('school.example', 443), [record('8.8.8.8')])
        with self.assertRaises(play.FileRequired):
            lookup('school.example', 443)
        for ip in ('::1', 'fe80::1', '::ffff:127.0.0.1', '64:ff9b::a00:1', '100.64.0.1'):
            self.assertFalse(play.public_address(ip))
        self.assertTrue(play.public_address('64:ff9b::808:808'))

    @unittest.skipUnless(TOOL.is_file(), 'prepare-video.py supplies pinned yt-dlp')
    def test_cli_does_not_leak_webpage_or_arguments(self):
        command = [sys.executable, '-B', play.__file__, str(TOOL), '--ignore-config',
                   '--no-plugin-dirs', '--no-js-runtimes']
        version = subprocess.run(command + ['--version'], capture_output=True, timeout=15, check=True)
        self.assertEqual(version.stdout.strip(), b'2026.08.19')
        for options in (['--skip-download', '--print', 'metadata'], ['--output', '-']):
            blocked = subprocess.run(command + options + ['--', 'https://youtu.be/demo?key=private'],
                                     capture_output=True, timeout=15)
            self.assertNotEqual(blocked.returncode, 0)
            self.assertEqual(blocked.stdout, b'')
            self.assertEqual(blocked.stderr.strip(), b'POCKET_VIDEO_FILE_REQUIRED')


@unittest.skipUnless(TOOL.is_file(), 'prepare-video.py supplies pinned yt-dlp')
class Transport(unittest.TestCase):
    def setUp(self):
        self.responses, self.requests = [], []
        def connect(https):
            self.assertTrue(https._context.check_hostname)
            self.assertEqual(https._context.verify_mode, ssl.CERT_REQUIRED)
            https.sock = StubSocket(self.responses.pop(0), self.requests)
        self.enterContext(patch.object(http.client.HTTPSConnection, 'connect', connect))
        self.client = self.enterContext(play.transport())

    def test_direct_and_signed_without_extension(self):
        self.responses += [response(MEDIA), response(MEDIA, 'application/octet-stream')]
        url = URL + '?token=secret'
        info = play.media(self.client, url)
        self.assertEqual(info['filesize'], len(MEDIA))
        self.assertNotIn('secret', json.dumps(info))
        out = io.BytesIO()
        play.media(self.client, url, out)
        self.assertEqual(out.getvalue(), MEDIA)
        self.assertEqual(len(self.requests), 2)
        self.assertIn('Accept-Encoding: identity', self.requests[0])

    def test_no_implicit_redirects_credentials_or_extraction(self):
        for target in ('https://youtu.be/test', 'https://m.youtube.com./test',
                       'https://v.googlevideo.com/stream', 'https://cdn.example:80/test',
                       'http://cdn.example/test', 'https://user@cdn.example/file',
                       'https://localhost/file', 'https://127.0.0.1/a', 'file:///video'):
            self.responses.append(response('', status=302, extra=f'Location: {target}\r\n'))
            before = len(self.requests)
            with self.assertRaises(play.FileRequired):
                play.media(self.client, URL)
            self.assertEqual(len(self.requests), before + 1)

    def test_commons_file_and_no_forwarded_cookies(self):
        self.responses += [response('', status=302,
                                    extra='Location: https://upload.wikimedia.org/example\r\n'
                                          'Set-Cookie: id=secret\r\n'), response(MEDIA)]
        info = play.media(self.client, 'https://commons.wikimedia.org/wiki/File:Demo.webm')
        self.assertEqual(info['title'], 'Demo.webm')
        self.assertIn('GET /wiki/Special:Redirect/file/Demo.webm ', self.requests[0])
        self.assertNotIn('Cookie', self.requests[1])
        self.assertNotIn('Referer', self.requests[1])

    def test_reject_html_code_mislabelled_media_and_compression(self):
        for payload in (response('<video src="x.mp4">', 'text/html'),
                        response('<html>error</html>'), response(b'\x7fELF' * 512),
                        response(MEDIA, 'application/javascript'),
                        response(MEDIA, extra='Content-Encoding: gzip\r\n')):
            self.responses.append(payload)
            out = io.BytesIO()
            with self.assertRaises(play.FileRequired):
                play.media(self.client, URL, out)
            self.assertEqual(out.getvalue(), b'')

    def test_only_one_explicit_same_origin_attachment(self):
        for html in ('<video src="stream.mp4"></video>', '<a href="a.mp4">Download</a>',
                     '<a download href="https://other.example/a">',
                     '<a download href="a"><a download href="b">',
                     '<base href="https://other.example"><a download href="a">'):
            self.responses.append(response(html, 'text/html'))
            with self.assertRaises(play.FileRequired):
                play.media(self.client, URL)
        self.responses += [response('<a href="files/lesson" download>Media</a>', 'text/html'),
                           response(MEDIA)]
        out = io.BytesIO()
        play.media(self.client, URL, out)
        self.assertIn('GET /lessons/files/lesson ', self.requests[-1])
        self.assertEqual(out.getvalue(), MEDIA)

    def test_peertube_permission_and_download_endpoint(self):
        token = 'A' * 22
        link = 'https://school.example/w/' + token
        video = dict(name='Demo', privacy={'id': 1}, shortUUID=token, isLive=False,
                     downloadEnabled=True, files=[dict(fileDownloadUrl=URL, fileUrl=URL + '/wrong')])
        for changes in (dict(privacy={'id': 3}), dict(downloadEnabled=False), dict(isLive=True),
                        dict(requiresPassword=True), dict(files=[]), dict(shortUUID='wrong')):
            self.responses.append(response(json.dumps({**video, **changes}), 'application/json'))
            with self.assertRaises(play.FileRequired):
                play.media(self.client, link)
        self.responses += [response(json.dumps(video), 'application/json'), response(MEDIA)]
        self.assertEqual(play.media(self.client, link)['title'], 'Demo')
        self.assertIn('GET /api/v1/videos/' + token, self.requests[-2])
        self.assertIn('GET /lessons/123 ', self.requests[-1])
        video['downloadEnabled'] = False
        self.responses.append(response(json.dumps(video), 'application/json'))
        out = io.BytesIO()
        with self.assertRaises(play.FileRequired):
            play.media(self.client, link, out)
        self.assertEqual(out.getvalue(), b'')

    def test_vod_audio_rendition_and_fragmented_mp4(self):
        master = '#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,DEFAULT=YES,URI="en.m3u8"\n'
        vod = '#EXTM3U\n#EXT-X-MAP:URI="init.mp4"\n#EXTINF:4,\n1.m4s\n#EXT-X-ENDLIST\n'
        fragment = b'\0\0\0\xaamoof' + bytes(512)
        self.responses += [response(master, 'application/vnd.apple.mpegurl'),
                           response(vod, 'application/x-mpegURL'), response(MEDIA),
                           response(fragment)]
        out = io.BytesIO()
        info = play.media(self.client, URL, out)
        self.assertEqual(info['duration'], 4)
        self.assertEqual(out.getvalue(), MEDIA + fragment)
        self.assertIn('GET /lessons/en.m3u8 ', self.requests[1])

    def test_live_encryption_and_restricted_segments(self):
        for body in ('#EXTINF:4,\n1.ts\n',
                     '#EXT-X-KEY:METHOD=AES-128,URI="key"\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST',
                     '#EXTINF:4,\nhttps://v.googlevideo.com/1.ts\n#EXT-X-ENDLIST',
                     '#EXTINF:4,\nhttp://cdn.example/1.ts\n#EXT-X-ENDLIST'):
            self.responses.append(response('#EXTM3U\n' + body, 'application/x-mpegurl'))
            with self.assertRaises(play.FileRequired):
                play.media(self.client, URL, io.BytesIO())

    def test_limits(self):
        with self.assertRaises(play.Limit):
            play.manifest('#EXTM3U\n#EXTINF:21601,\n1.ts\n#EXT-X-ENDLIST', URL)
        with patch.object(play, 'MAX_BYTES', 2048), self.assertRaises(play.Limit):
            self.responses.append(response(MEDIA))
            play.media(self.client, URL)


if __name__ == '__main__':
    unittest.main()
