"""Offline boundaries of the sideload-only single video import."""
import io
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

    def send(self, request):
        self.requests.append(request.url)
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

    def test_refusals_and_truncation(self):
        for response, error in [(Response(status=403), personal.Unavailable),
                                (Response(b'captcha'), personal.launcher.FileRequired),
                                (Response(b'0000ftyp', **{'Content-Length': '80'}), OSError)]:
            t = Transport([response])
            with self.assertRaises(error):
                personal.copy_media(t, URL, {}, io.BytesIO())
            self.assertEqual(t.requests, [URL])


if __name__ == '__main__':
    unittest.main()
