"""Generic Play importer. Single YouTube videos are handled separately by personal.py.

No CLI dispatch, platform extractors, browser cookies, external tools or code
downloads. stdout is one metadata object or a stream into Java's encrypted file.
"""
import ctypes
import ipaddress
import json
import math
import os
import re
import signal
import socket
import sys
from html.parser import HTMLParser
from urllib.parse import unquote, urljoin, urlsplit
from urllib.request import HTTPSHandler, OpenerDirector

MAX_BYTES = 512 * 1024 * 1024
MAX_SECONDS = 6 * 3600
MAX_MANIFEST = 2 * 1024 * 1024
FILE_ONLY = tuple("""
    youtube.com youtu.be youtube-nocookie.com googlevideo.com ytimg.com
    youtube.googleapis.com youtubeeducation.com youtubekids.com youtubei.googleapis.com
    vimeo.com vimeocdn.com dailymotion.com dai.ly dmcdn.net
    tiktok.com tiktokcdn.com tiktokv.com instagram.com cdninstagram.com
    facebook.com fb.watch fbcdn.net twitter.com x.com twimg.com
    twitch.tv ttvnw.net rutube.ru vkvideo.ru vk.com vk.ru ok.ru
    netflix.com nflxvideo.net disneyplus.com primevideo.com spotify.com
    soundcloud.com sndcdn.com
""".split())
NAT64 = ipaddress.ip_network('64:ff9b::/96')
UNICAST = ipaddress.ip_network('2000::/3')
LABEL = re.compile(r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?')
USER_AGENT = 'PocketLlama/4 (https://github.com/RadmirAmir/pocket-llama)'


class FileRequired(Exception):
    pass


class Limit(Exception):
    pass


def validate(url):
    if len(url) > 4096 or re.search(r'[\x00-\x20\x7f\\]', url):
        raise FileRequired
    parsed = urlsplit(url)
    host = (parsed.hostname or '').removesuffix('.')
    labels = host.split('.')
    if (parsed.scheme != 'https' or parsed.port not in (443, None)
            or parsed.username is not None or parsed.netloc.endswith(':')
            or len(host) > 253 or len(labels) < 2 or not all(map(LABEL.fullmatch, labels))
            or re.fullmatch('(?:[0-9]+|0x[0-9a-f]*)', labels[-1])
            or host.endswith(('.localhost', '.internal', '.local'))
            or any(host == d or host.endswith('.' + d) for d in (*FILE_ONLY, 'home.arpa'))):
        raise FileRequired
    return parsed


def public_address(value):
    try:
        addr = ipaddress.ip_address(value)
    except ValueError:
        return False
    if addr.version == 6:
        if addr.ipv4_mapped:
            addr = addr.ipv4_mapped
        elif addr in NAT64:
            addr = ipaddress.IPv4Address(addr.packed[-4:])
        elif addr not in UNICAST or addr.sixtofour is not None or addr.teredo is not None:
            return False
    if addr.version == 4 and addr.packed[:3] in (b'\xc0\x00\x00', b'\xc0\x58\x63'):
        return False
    return addr.is_global and not addr.is_multicast and not addr.is_reserved


def public_resolver(lookup):
    def resolve(host, port, *args, **kwargs):
        # Filter the actual sockaddr used for connect, including DNS64 and every retry.
        records = [r for r in lookup(host, port, *args, **kwargs)
                   if r[4][1] == 443 and public_address(r[4][0])]
        if not records:
            raise FileRequired
        return records
    return resolve


def transport():
    from yt_dlp.networking._urllib import UrllibRH

    class MediaTransport(UrllibRH):
        # Use the pinned TLS and request/response handling with an HTTPS-only
        # opener. No implicit redirects, proxies, cookies or unbounded inflation.
        def _create_instance(self, **kwargs):
            opener = OpenerDirector()
            opener.add_handler(HTTPSHandler(context=self._make_sslcontext()))
            opener.addheaders = []
            return opener

    return MediaTransport(logger=None, timeout=20, prefer_system_certs=True)


def fetch(client, url):
    from yt_dlp.networking import Request

    for _ in range(6):
        validate(url)
        request = Request(url, headers={'User-Agent': USER_AGENT, 'Accept-Encoding': 'identity'})
        validate(request.url)
        response = client.send(request)
        if response.status == 200 and response.headers.get('Content-Encoding', 'identity') == 'identity':
            return response
        with response:
            location = response.headers.get('Location')
            if not location or response.status not in (301, 302, 303, 307, 308):
                raise FileRequired
            url = urljoin(request.url, location)
    raise FileRequired


def content_type(response):
    return response.headers.get('Content-Type', '').split(';')[0].strip().lower()


def document(response):
    data = response.read(MAX_MANIFEST + 1)
    if len(data) > MAX_MANIFEST:
        raise FileRequired
    return data.decode('utf-8-sig')


class DownloadLink(HTMLParser):
    """A publisher can explicitly mark a single same-origin attachment on a lesson page."""
    href = None

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if tag == 'base' and 'href' in attrs:
            raise FileRequired
        if tag == 'a' and 'download' in attrs and attrs.get('href'):
            if self.href and self.href != attrs['href']:
                raise FileRequired
            self.href = attrs['href']

    def target(self, response):
        self.feed(document(response))
        self.close()
        if not self.href:
            raise FileRequired
        target = urljoin(response.url, self.href)
        if validate(target).hostname != validate(response.url).hostname:
            raise FileRequired
        return target


def resolve_source(client, url, info):
    parsed = validate(url)
    host = parsed.hostname.removesuffix('.')
    if host == 'commons.wikimedia.org' and parsed.path.startswith('/wiki/File:'):
        name = parsed.path[len('/wiki/File:'):]
        if not name or '/' in unquote(name):
            raise FileRequired
        info.update(title=unquote(name)[:160], extractor_key='Wikimedia Commons')
        return 'https://commons.wikimedia.org/wiki/Special:Redirect/file/' + name

    peer = re.fullmatch(r'/(?:w|videos/watch|videos/embed)/([a-zA-Z0-9-]{20,36})/?', parsed.path)
    if not peer:
        return url
    with fetch(client, f'https://{host}/api/v1/videos/{peer[1]}') as response:
        if content_type(response) != 'application/json':
            raise FileRequired
        video = json.loads(document(response))
    if (video.get('downloadEnabled') is not True or video.get('isLive') is not False
            or video.get('privacy', {}).get('id') != 1 or video.get('requiresPassword')
            or peer[1] not in (video.get('uuid'), video.get('shortUUID'))):
        raise FileRequired
    duration = video.get('duration', 0)
    if not 0 <= duration <= MAX_SECONDS:
        raise Limit
    info.update(title=video['name'][:160], extractor_key='PeerTube', duration=duration)
    # Only the publisher's download endpoint. Never derive it from playback URLs.
    files = list(video.get('files', []))
    for playlist in video.get('streamingPlaylists', []):
        files.extend(playlist.get('files', []))
    choices = [entry for entry in files if entry.get('fileDownloadUrl')]
    if not choices:
        raise FileRequired
    return min(choices, key=lambda f: f.get('size') or MAX_BYTES + 1)['fileDownloadUrl']


def manifest(text, base):
    from yt_dlp.utils import parse_m3u8_attributes

    lines = [line.strip() for line in text.splitlines() if line.strip()]
    if not lines or lines[0] != '#EXTM3U':
        raise FileRequired
    variants, audio, parts = [], [], []
    total = 0.0
    for index, line in enumerate(lines):
        if line == '#EXT-X-KEY:METHOD=NONE':
            continue
        if line.startswith(('#EXT-X-KEY', '#EXT-X-SESSION-KEY', '#EXT-X-BYTERANGE',
                            '#EXT-X-I-FRAMES-ONLY', '#EXT-X-GAP', '#EXT-X-PART:')):
            raise FileRequired
        if line.startswith('#EXT-X-MEDIA:'):
            attrs = parse_m3u8_attributes(line.split(':', 1)[1])
            if attrs.get('TYPE') == 'AUDIO' and attrs.get('URI'):
                audio.append((attrs.get('DEFAULT') != 'YES', attrs['URI']))
        elif line.startswith('#EXT-X-MAP:'):
            attrs = parse_m3u8_attributes(line.split(':', 1)[1])
            if 'BYTERANGE' in attrs or parts:
                raise FileRequired
            parts.append(urljoin(base, attrs['URI']))
        elif line.startswith('#EXTINF:'):
            duration = float(line.split(':', 1)[1].split(',')[0])
            if not math.isfinite(duration) or duration <= 0:
                raise FileRequired
            total += duration
        elif not line.startswith('#'):
            previous = lines[index - 1]
            if previous.startswith('#EXT-X-STREAM-INF:'):
                attrs = parse_m3u8_attributes(previous.split(':', 1)[1])
                variants.append((int(attrs['BANDWIDTH']), line))
            elif previous.startswith('#EXTINF:'):
                parts.append(urljoin(base, line))
            else:
                raise FileRequired
    if audio or variants:
        if parts:
            raise FileRequired
        return urljoin(base, min(audio or variants)[1]), [], 0
    if '#EXT-X-ENDLIST' not in lines or not parts or total <= 0:
        raise FileRequired
    if total > MAX_SECONDS or len(parts) > 21601:
        raise Limit
    for part in parts:
        validate(part)
    return None, parts, total


def media_header(data):
    return (data.startswith((b'OggS', b'fLaC', b'ID3', b'\x1aE\xdf\xa3', b'#!AMR'))
            or data.startswith(b'RIFF') and data[8:12] in (b'WAVE', b'AVI ')
            or data[4:8] in (b'ftyp', b'moov', b'moof', b'styp', b'sidx', b'mdat', b'emsg')
            or len(data) > 1 and data[0] == 0xff and data[1] & 0xe0 == 0xe0
            or len(data) > 376 and data[0] == data[188] == data[376] == 0x47)


class Incomplete(OSError):
    pass


def stream(response, output, written=0, *, continuation=False):
    kind = content_type(response)
    if not (kind.startswith(('audio/', 'video/')) or kind in (
            '', 'application/octet-stream', 'application/ogg', 'application/mp4', 'binary/octet-stream')):
        raise FileRequired
    size = int(response.headers.get('Content-Length', 0))
    if size < 0 or size + written > MAX_BYTES:
        raise Limit
    data = response.read(512)
    if not continuation and not media_header(data):
        raise FileRequired
    if output is None:
        return size
    start = written
    while data:
        written += len(data)
        if written > MAX_BYTES:
            raise Limit
        output.write(data)
        data = response.read(65536)
    if size and size != written - start:
        raise Incomplete('Incomplete response')
    return written


def media(client, url, output=None):
    host = validate(url).hostname
    info = {'extractor_key': host, 'title': host}
    url = resolve_source(client, url, info)
    for level in range(4):
        with fetch(client, url) as response:
            if (level == 0 and info['extractor_key'] == host
                    and content_type(response) == 'text/html'):
                url = DownloadLink().target(response)
                continue
            if (content_type(response) not in ('application/vnd.apple.mpegurl', 'application/x-mpegurl',
                                               'audio/mpegurl', 'audio/x-mpegurl')
                    and not urlsplit(response.url).path.lower().endswith('.m3u8')):
                info['filesize'] = stream(response, output)
                return info
            url, parts, duration = manifest(document(response), response.url)
        if not url:
            info['duration'] = duration
            if output is not None:
                written = 0
                for part in parts:
                    with fetch(client, part) as response:
                        written = stream(response, output, written)
            return info
    raise FileRequired


def main(argv):
    # Android Linux child lifetime, including if the service process dies.
    if sys.platform.startswith(('linux', 'android')):
        parent = os.getppid()
        ctypes.CDLL(None).prctl(1, signal.SIGKILL, 0, 0, 0)
        if parent == 1 or os.getppid() != parent:
            return 1
    socket.getaddrinfo = public_resolver(socket.getaddrinfo)
    os.environ['YTDLP_NO_PLUGINS'] = '1'
    sys.path.insert(0, argv[1])
    if argv[-1] == '--version':
        from yt_dlp.version import __version__
        print(__version__)
        return 0
    if argv[-2] != '--':
        raise FileRequired
    inspect = '--skip-download' in argv[2:-2]
    with transport() as client:
        result = media(client, argv[-1], None if inspect else sys.stdout.buffer)
    if inspect:
        print(json.dumps(result))
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main(sys.argv))
    except Limit:
        print('POCKET_VIDEO_LIMIT', file=sys.stderr)
    except (FileRequired, ValueError, TypeError, KeyError, AttributeError):
        print('POCKET_VIDEO_FILE_REQUIRED', file=sys.stderr)
    except Exception:
        # Signed URLs, headers and server diagnostics never cross the pipe.
        print('POCKET_VIDEO_NETWORK', file=sys.stderr)
    sys.exit(1)
