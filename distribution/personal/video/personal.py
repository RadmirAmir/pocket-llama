"""User-initiated import of one authorized YouTube recording using the bundled yt-dlp extractor.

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
import time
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


# Request finite, sequential ranges. A single unbounded GET may be paced as
# playback. Never seek ahead, combine different formats or persist a signed URL.
CHUNK = 8 * 1024 * 1024


class MediaSink:
    """Count bytes accepted by the pipe, excluding the framed metadata."""
    def __init__(self, output):
        self.output = output
        self.offset = 0

    def write(self, data):
        if self.output.write(data) != len(data):
            raise OSError('Incomplete pipe write')
        self.offset += len(data)


def copy_media(transport, url, headers, output, expected=None):
    from yt_dlp.networking import Request
    from yt_dlp.networking.exceptions import SSLError, TransportError
    sink = MediaSink(output)
    redirects = retries = 0
    total = expected or None
    while True:
        check_cdn(url)
        written = sink.offset
        end = min(written + CHUNK, total or launcher.MAX_BYTES) - 1
        request = Request(url, headers={**headers, 'Range': f'bytes={written}-{end}'})
        check_cdn(request.url)
        try:
            with transport.send(request) as response:
                if response.status in (301, 302, 303, 307, 308):
                    location = response.headers.get('Location')
                    if not location or redirects >= 4:
                        raise Unavailable
                    redirects += 1
                    url = urljoin(url, location)
                    continue
                if response.status in (500, 502, 503, 504):
                    if response.headers.get('Retry-After'):
                        raise OSError('Media host busy')
                    raise launcher.Incomplete('Temporary media failure')
                if response.headers.get('Content-Encoding', 'identity') != 'identity':
                    raise Unavailable
                if response.status == 200 and not written:
                    return launcher.stream(response, sink)
                if response.status != 206:
                    raise Unavailable
                match = re.fullmatch(r'bytes ([0-9]+)-([0-9]+)/([0-9]+)',
                                     response.headers.get('Content-Range', ''))
                if not match:
                    raise Unavailable
                first, last, size = map(int, match.groups())
                if size > launcher.MAX_BYTES:
                    raise launcher.Limit
                if ((total is not None and total != size) or first != written or last < first
                        or last != min(end, size - 1)
                        or int(response.headers.get('Content-Length', -1)) != last - first + 1):
                    raise Unavailable
                total = size
                launcher.stream(response, sink, written, continuation=bool(written))
                if sink.offset != last + 1:
                    raise OSError('Incomplete range')
                if sink.offset == total:
                    return sink.offset
        except SSLError as error:
            raise OSError('Media transport failed') from error
        except (launcher.Incomplete, TransportError, TimeoutError, ConnectionResetError) as error:
            # Two retries per track, from the last byte accepted by the pipe.
            # Never retry access denials, rate limits or invalid response ranges.
            if retries >= 2 or sink.offset >= (total or launcher.MAX_BYTES):
                raise OSError('Media transfer interrupted') from error
            retries += 1
            time.sleep(0.5 * retries)


def write_metadata(metadata, output):
    # Binary frame, never a signed URL or arbitrary yt-dlp output. The Java
    # reader consumes exactly these bytes before accepting any media.
    payload = json.dumps(metadata, separators=(',', ':'), allow_nan=False).encode('utf-8')
    if len(payload) > 256 * 1024:
        raise Unavailable
    output.write(len(payload).to_bytes(4, 'big'))
    output.write(payload)
    output.flush()


def import_video(url, output, *, video=False, framed=False):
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
        if framed:
            write_metadata(metadata, output)
        headers = {'Accept-Encoding': 'identity'}
        for name in ('User-Agent', 'Accept', 'Accept-Language'):
            value = info.get('http_headers', {}).get(name)
            if value:
                headers[name] = value
        with launcher.transport() as transport:
            written = copy_media(transport, info['url'], headers, output, metadata.get('filesize'))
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
        import_video(argv[-1], sys.stdout.buffer, video=video,
                     framed='--pocket-metadata' in argv[2:-2])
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
