"""Private yt-dlp process with a scoped resolver and anonymous QuickJS transport.

The pinned adapter uses NamedTemporaryFile by default. Keep challenge scripts
and their URL/signature payloads in a memfd inherited only by the solver.
"""
import ctypes
import ipaddress
import os
import platform
import runpy
import signal
import socket
import sys
from urllib.parse import urlsplit


def public_address(value):
    """Classify a numeric socket address, including translated mobile networks."""
    try:
        address = ipaddress.ip_address(value)
    except ValueError:
        return False
    if address.version == 6:
        # A phone on an IPv6-only network can reach public IPv4 hosts via DNS64.
        if address.ipv4_mapped:
            address = address.ipv4_mapped
        elif address in _NAT64:
            address = ipaddress.IPv4Address(address.packed[-4:])
        elif address not in _UNICAST or address.sixtofour is not None or address.teredo is not None:
            return False
    if address.version == 4 and address.packed[:3] in (b'\xc0\x00\x00', b'\xc0\x58\x63'):
        return False
    return address.is_global and not address.is_multicast and not address.is_reserved


_NAT64 = ipaddress.ip_network('64:ff9b::/96')
_UNICAST = ipaddress.ip_network('2000::/3')


def proxy_endpoints(environment):
    # Only a literal endpoint explicitly supplied by the process environment
    # can be a private proxy. Never derive exceptions from the shared link.
    result = set()
    for name in ('http_proxy', 'https_proxy', 'HTTP_PROXY', 'HTTPS_PROXY'):
        try:
            url = urlsplit(environment.get(name, ''))
            if url.scheme in ('http', 'https') and url.hostname and url.port:
                result.add((str(ipaddress.ip_address(url.hostname)), url.port))
        except ValueError:
            pass
    return result


def public_resolver(lookup, proxies):
    def resolve(host, port, *args, **kwargs):
        # yt-dlp and the stdlib connect to the numeric sockaddr from these
        # records. Filter each lookup, including redirects and media segments.
        records = lookup(host, port, *args, **kwargs)
        accepted = []
        for record in records:
            address, service = record[4][:2]
            if public_address(address) or (
                    (host, port) in proxies and (address, service) == (host, port)):
                accepted.append(record)
        if not accepted:
            raise socket.gaierror(socket.EAI_NONAME, 'POCKET_NONPUBLIC_DESTINATION')
        return accepted
    return resolve


def memory_solver(self, source):
    from yt_dlp.extractor.youtube.jsc.provider import JsChallengeProviderError
    from yt_dlp.utils import Popen

    fd = -1
    try:
        if hasattr(os, 'memfd_create'):
            fd = os.memfd_create('pocket-js', 1)
        else:
            # Android 10 has the kernel syscall even when libc lacks its wrapper.
            number = {'aarch64': 279, 'x86_64': 319}.get(platform.machine())
            if number is None:
                raise OSError('Unsupported memory transport')
            fd = ctypes.CDLL(None, use_errno=True).syscall(number, b'pocket-js', 1)
            if fd < 0:
                raise OSError(ctypes.get_errno(), 'Cannot create memory transport')
        data = source.encode('utf-8')
        with os.fdopen(os.dup(fd), 'wb') as out:
            out.write(data)
        os.lseek(fd, 0, os.SEEK_SET)
        with Popen([self.runtime_info.path, '--script', '/proc/self/fd/' + str(fd)],
                   text=True, stdout=-1, stderr=-1, pass_fds=(fd,)) as process:
            stdout, stderr = process.communicate_or_kill()
            if process.returncode or stderr:
                raise JsChallengeProviderError('In-memory QuickJS solver failed')
        return stdout
    except OSError as error:
        raise JsChallengeProviderError('In-memory QuickJS transport unavailable') from error
    finally:
        if fd >= 0:
            os.close(fd)


def main():
    os.setsid()

    def stop(*_):
        os.killpg(os.getpgrp(), signal.SIGKILL)

    signal.signal(signal.SIGTERM, stop)
    # If Android kills the service, retire its downloader and solver too.
    parent = os.getppid()
    try:
        ctypes.CDLL(None).prctl(1, signal.SIGTERM, 0, 0, 0)
        if os.getppid() != parent:
            stop()
    except (AttributeError, OSError):
        pass

    socket.getaddrinfo = public_resolver(socket.getaddrinfo, proxy_endpoints(os.environ))
    tool = sys.argv.pop(1)
    sys.argv[0] = tool
    sys.path.insert(0, tool)
    from yt_dlp.extractor.youtube.jsc._builtin.quickjs import QuickJSJCP

    QuickJSJCP._run_js_runtime = memory_solver
    runpy.run_path(tool, run_name='__main__')


if __name__ == '__main__':
    main()
