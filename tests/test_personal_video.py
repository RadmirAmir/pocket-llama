"""Offline boundaries of the direct single-video import in Play and local APKs."""
import io
import json
from unittest.mock import patch
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(ROOT / 'distribution/personal/video'), str(ROOT / 'distribution/play/video'),
                str(ROOT / 'app/src/main/assets/video/yt-dlp')]
import personal

ID = 'aBc-3_dE456'
URL = 'https://r1---sn-a.googlevideo.com/videoplayback?test=1'
META = dict(id=ID, extractor_key='Youtube', duration=61.2, live_status='not_live',
            title='Sample', acodec='aac', filesize=2000, protocol='https', url=URL,
            http_headers={'Authorization': 'PRIVATE'}, description='PRIVATE')


class Response(io.BytesIO):
    def __init__(self, data=b'', status=200, **headers):
        super().__init__(data)
        self.headers = headers
        self.status = status


class Transport:
    def __init__(self, responses):
        self.responses = list(responses)
        self.requests = []
        self.ranges = []

    def send(self, request):
        self.requests.append(request.url)
        self.ranges.append(request.headers.get("Range"))
        return self.responses.pop(0)


class PersonalVideoTests(unittest.TestCase):
    def test_only_metadata(self):
        info = personal.checked_media(META, ID)
        self.assertEqual(set(info), {'id', 'extractor_key', 'duration', 'title', 'filesize', 'live_status'})
        self.assertNotIn('PRIVATE', str(info))
        self.assertNotIn(URL, str(info))

    def test_video_track_requires_bounded_h264(self):
        track = dict(META, ext='mp4', acodec='none', vcodec='avc1.4D401E', height=480)
        self.assertEqual(personal.checked_media(track, ID, video=True)['id'], ID)
        for bad in [dict(ext='webm'), dict(height=1080), dict(vcodec='av01'), dict(acodec='aac')]:
            with self.subTest(bad=bad), self.assertRaises(personal.Unavailable):
                personal.checked_media(dict(track, **bad), ID, video=True)

    def test_unsupported(self):
        for bad in [dict(has_drm=True), dict(live_status='is_upcoming'), dict(is_live=True),
                    dict(acodec='none'), dict(id='z' * 11), dict(protocol='m3u8_native'),
                    dict(_type='playlist'), dict(age_limit=18), dict(duration=float('nan'))]:
            with self.subTest(bad=bad), self.assertRaises(personal.Unavailable):
                personal.checked_media({**META, **bad}, ID)

    def test_limits(self):
        for bad in [dict(duration=21601), dict(filesize=512 * 1024**2 + 1)]:
            with self.assertRaises(personal.launcher.Limit):
                personal.checked_media({**META, **bad}, ID)

    def test_only_canonical_watch(self):
        for invalid in ['http://www.youtube.com/watch?v=' + ID, 'https://youtu.be/' + ID,
                        'https://www.youtube.com/watch?v=' + ID + '&list=123',
                        'https://www.youtube.com/watch?v=' + ID + '/other']:
            with self.assertRaises(personal.Unavailable):
                personal.import_video(invalid, None)

    def test_redirect_scoped_to_media_host(self):
        for url in ['http://site.googlevideo.com/videoplayback', 'https://127.0.0.1/',
                    'https://site.googlevideo.com.example.org/videoplayback', 'https://example.org/a',
                    'https://a@edge.googlevideo.com/videoplayback', 'https://a.googlevideo.com:90/videoplayback',
                    '/redirect', '//metadata.internal/a']:
            t = Transport([Response(status=302, Location=url)])
            with self.subTest(url=url), self.assertRaises(personal.Unavailable):
                personal.copy_media(t, URL, {}, io.BytesIO())
            self.assertEqual(t.requests, [URL])

    def test_follow_only_verified_media(self):
        payload = b'0000ftyp' + b'0' * 1024
        t = Transport([Response(status=302, Location='/videoplayback?test=2'),
                       Response(payload, **{'Content-Type': 'audio/mp4', 'Content-Length': str(len(payload))})])
        out = io.BytesIO()
        self.assertEqual(personal.copy_media(t, URL, {}, out), len(payload))
        self.assertEqual(out.getvalue(), payload)
        self.assertEqual(t.requests, [URL, URL[:-1] + '2'])

    def test_framed_metadata_contains_no_private_fields(self):
        out = io.BytesIO()
        info = personal.checked_media(dict(META, title="Диалог\n🎤"), ID)
        personal.write_metadata(info, out)
        length = int.from_bytes(out.getvalue()[:4], "big")
        self.assertEqual(length, len(out.getvalue()) - 4)
        self.assertEqual(json.loads(out.getvalue()[4:]), info)
        self.assertNotIn(b'PRIVATE', out.getvalue())
        with self.assertRaises(personal.Unavailable):
            personal.write_metadata(dict(title="a" * (256 * 1024)), out)

    @staticmethod
    def fragment(data, extent, size=None):
        return Response(data, 206, **{'Content-Type': 'audio/mp4', 'Content-Range': extent,
                                      'Content-Length': str(size if size is not None else len(data))})

    @patch.object(personal, 'CHUNK', 1024)
    def test_sequential_ranges(self):
        head = b'0000ftyp' + b'h' * 1016
        tail = b'm' * 9
        for expected in (None, 1033):
            t = Transport([self.fragment(head, 'bytes 0-1023/1033'),
                           Response(status=307, Location='/videoplayback?next=1'),
                           self.fragment(tail, 'bytes 1024-1032/1033')])
            out = io.BytesIO()
            self.assertEqual(personal.copy_media(t, URL, {}, out, expected), 1033)
            self.assertEqual(out.getvalue(), head + tail)
            self.assertEqual(t.ranges, ['bytes=0-1023', 'bytes=1024-1032', 'bytes=1024-1032'])

    @patch.object(personal, 'CHUNK', 1024)
    def test_invalid_or_incomplete_range(self):
        head = b'0000ftyp' + b'h' * 1016
        for extent in ['bytes 0-1023/1033', 'bytes 1024-1032/1034', 'bytes 1025-1032/1033',
                       'bytes 1024-1033/1033', 'bytes 1024-1031/1033', 'bytes */1033', '']:
            t = Transport([self.fragment(head, 'bytes 0-1023/1033'), self.fragment(b'm' * 9, extent)])
            with self.subTest(extent=extent), self.assertRaises(personal.Unavailable):
                personal.copy_media(t, URL, {}, io.BytesIO())
        for response, error in [(Response(head), personal.Unavailable),
                                (self.fragment(b'm', 'bytes 1024-1032/1033'), personal.Unavailable),
                                (Response(status=403), personal.Unavailable)]:
            t = Transport([self.fragment(head, 'bytes 0-1023/1033'), response])
            with self.assertRaises(error):
                personal.copy_media(t, URL, {}, io.BytesIO())
        for response, error in [
                (self.fragment(head, 'bytes 0-1023/536870913'), personal.launcher.Limit),
                (self.fragment(b'not media', 'bytes 0-8/9'), personal.launcher.FileRequired)]:
            with self.assertRaises(error):
                personal.copy_media(Transport([response]), URL, {}, io.BytesIO())

    @patch('personal.time.sleep')
    @patch.object(personal, 'CHUNK', 1024)
    def test_resume_only_transient_failures(self, sleep):
        from yt_dlp.networking.exceptions import TransportError, SSLError
        head = b'0000ftyp' + b'h' * 1016
        t = Transport([self.fragment(head, 'bytes 0-1023/1033'),
                       self.fragment(b'm', 'bytes 1024-1032/1033', 9),
                       Response(status=503), self.fragment(b'a' * 8, 'bytes 1025-1032/1033')])
        out = io.BytesIO()
        self.assertEqual(personal.copy_media(t, URL, {}, out), 1033)
        self.assertEqual(out.getvalue(), head + b'm' + b'a' * 8)
        self.assertEqual(t.ranges[-2:], ['bytes=1025-1032'] * 2)
        self.assertEqual(sleep.call_count, 2)
        for error, attempts in [(TransportError('timeout'), 3), (SSLError('tls'), 1)]:
            with patch.object(t, 'send', side_effect=error) as send:
                with self.assertRaises(OSError):
                    personal.copy_media(t, URL, {}, io.BytesIO())
                self.assertEqual(send.call_count, attempts)
        t = Transport([Response(status=503, **{'Retry-After': '120'})])
        with self.assertRaises(OSError):
            personal.copy_media(t, URL, {}, io.BytesIO())
        self.assertEqual(t.requests, [URL])

    def test_refusals_and_truncation(self):
        for response, error in [(Response(status=403), personal.Unavailable),
                                (Response(b'captcha'), personal.launcher.FileRequired),
                                (Response(status=429), personal.Unavailable)]:
            t = Transport([response])
            with self.assertRaises(error):
                personal.copy_media(t, URL, {}, io.BytesIO())
            self.assertEqual(t.requests, [URL])


if __name__ == '__main__':
    unittest.main()
