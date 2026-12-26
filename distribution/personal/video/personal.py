"""User-initiated import of one authorized YouTube recording in a private APK.

Only the fixed metadata fields and the selected media bytes cross the pipe.
The companion launcher supplies the same DNS and stream bounds as direct links.
"""
import ctypes
import json
import math
import os
import re
import signal
import socket
import sys
from urllib.parse import urljoin, urlsplit

import launcher

WATCH = re.compile(r'https://www\.youtube\.com/watch\?v=([A-Za-z0-9_-]{11})')
VIDEO_FORMAT = 'bestvideo[protocol=https][ext=mp4][vcodec^=avc][height<=480]'
FORMAT = ('bestaudio[protocol=https][ext=m4a]/bestaudio[protocol=https][ext=webm]/'
          'best[protocol=https][ext=mp4][height<=480]')


class Unavailable(Exception):
    pass


class Silent:
    def debug(self, *_):
        pass
    warning = error = debug


def checked_media(info, video_id, *, video=False):
    if (not isinstance(info, dict) or info.get('id') != video_id or info.get('extractor_key') != 'Youtube'
            or info.get('_type', 'video') != 'video' or info.get('is_live') or info.get('is_upcoming')
            or info.get('live_status') not in (None, 'not_live', 'was_live')
            or info.get('has_drm') or info.get('protocol') != 'https'
            or (not video and info.get('acodec') in (None, 'none'))
            or (video and (info.get('ext') != 'mp4' or not str(info.get('vcodec')).startswith('avc')
                           or info.get('acodec') != 'none' or not 0 < info.get('height', 0) <= 480))
            or (info.get('age_limit') or 0) >= 18):
        raise Unavailable
    seconds = info.get('duration')
    if not isinstance(seconds, (int, float)) or not math.isfinite(seconds) or seconds <= 0:
        raise Unavailable
    if seconds > launcher.MAX_SECONDS or (info.get('filesize') or 0) > launcher.MAX_BYTES:
        raise launcher.Limit
    check_cdn(info['url'])
    return {k: info[k] for k in ('id', 'duration', 'extractor_key', 'title', 'live_status',
                                  'filesize', 'filesize_approx') if k in info}


def check_cdn(url):
    if not isinstance(url, str) or len(url) > 32768 or re.search(r'[\x00-\x20\x7f\\]', url):
        raise Unavailable
    media = urlsplit(url)
    if (media.scheme != 'https' or media.username is not None or media.port not in (None, 443)
            or not re.fullmatch(r'[a-z0-9.-]+\.googlevideo\.com', media.hostname or '')
            or media.path != '/videoplayback'):
        raise Unavailable


def copy_media(transport, url, headers, output):
    from yt_dlp.networking import Request
    for _ in range(5):
        check_cdn(url)
        request = Request(url, headers=headers)
        check_cdn(request.url)
        with transport.send(request) as response:
            if response.status in (301, 302, 303, 307, 308):
                location = response.headers.get('Location')
                if not location:
                    raise Unavailable
                url = urljoin(url, location)
                continue
            if response.status != 200 or response.headers.get('Content-Encoding', 'identity') != 'identity':
                raise Unavailable
            return launcher.stream(response, output)
    raise Unavailable


def import_video(url, output, *, video=False):
    match = WATCH.fullmatch(url)
    if not match:
        raise Unavailable
    from yt_dlp import YoutubeDL
    from yt_dlp.extractor.youtube import YoutubeIE
    # No persisted login, cache, external tools, remote components or script runtime.
    opts = dict(format=VIDEO_FORMAT if video else FORMAT, noplaylist=True, proxy='', cachedir=False,
                socket_timeout=20, retries=0, extractor_retries=0, quiet=True, no_warnings=True,
                logger=Silent(), js_runtimes={}, remote_components=[], fixup='never')
    with YoutubeDL(opts, auto_init=False) as client:
        client.add_info_extractor(YoutubeIE())
        info = client.extract_info(url, download=False, ie_key='Youtube')
        metadata = checked_media(info, match[1], video=video)
        if output is None:
            return metadata
        headers = {'Accept-Encoding': 'identity'}
        for name in ('User-Agent', 'Accept', 'Accept-Language'):
            value = info.get('http_headers', {}).get(name)
            if value:
                headers[name] = value
        with launcher.transport() as transport:
            written = copy_media(transport, info['url'], headers, output)
            if metadata.get('filesize') and written != metadata['filesize']:
                raise OSError('Incomplete transfer')


def main(argv):
    if sys.platform.startswith(('linux', 'android')):
        parent = os.getppid()
        ctypes.CDLL(None).prctl(1, signal.SIGKILL, 0, 0, 0)
        if parent == 1 or os.getppid() != parent:
            return 1
    if len(argv) < 5 or argv[-2] != '--':
        raise Unavailable
    socket.getaddrinfo = launcher.public_resolver(socket.getaddrinfo)
    os.environ['YTDLP_NO_PLUGINS'] = '1'
    sys.path.insert(0, argv[1])
    inspect = '--skip-download' in argv[2:-2]
    video = '--pocket-video-track' in argv[2:-2]
    if inspect:
        print(json.dumps(import_video(argv[-1], None, video=video)))
    elif '--output' in argv[2:-2]:
        import_video(argv[-1], sys.stdout.buffer, video=video)
    else:
        raise Unavailable
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main(sys.argv))
    except launcher.Limit:
        print('POCKET_VIDEO_LIMIT', file=sys.stderr)
    except OSError:
        print('POCKET_VIDEO_NETWORK', file=sys.stderr)
    except Exception:
        print('POCKET_YOUTUBE_UNAVAILABLE', file=sys.stderr)
    sys.exit(1)
