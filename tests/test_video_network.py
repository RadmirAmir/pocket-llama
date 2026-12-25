"""Offline policy tests for the bundled video subprocess. Never open a socket."""
import importlib.util
from pathlib import Path
import socket
import unittest

SOURCE = Path(__file__).resolve().parents[1] / 'app/src/main/assets/video/launcher.py'
spec = importlib.util.spec_from_file_location('video_launcher', SOURCE)
launcher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(launcher)


def record(address, port=443):
    if ':' in address:
        return socket.AF_INET6, socket.SOCK_STREAM, 6, '', (address, port, 0, 0)
    return socket.AF_INET, socket.SOCK_STREAM, 6, '', (address, port)


class VideoNetwork(unittest.TestCase):
    def test_public_and_mobile(self):
        for address in ('8.8.8.8', '2606:4700:4700::1111', '::ffff:1.1.1.1', '64:ff9b::808:808'):
            with self.subTest(address=address):
                self.assertTrue(launcher.public_address(address))

    def test_local_and_special_purpose(self):
        for address in (
                'local', '0.0.0.0', '127.0.0.1', '10.2.3.4', '192.168.1.1', '172.16.0.2',
                '100.64.0.1', '169.254.1.1', '192.0.0.42', '192.88.99.1', '192.0.2.1',
                '224.0.0.1', '255.255.255.255', '::', '::1', 'fc00::2', 'fe80::1%wlan0',
                'fec0::1', 'ff02::1', '2001:db8::1', '2002:7f00:1::', '::ffff:127.0.0.1',
                '64:ff9b::a00:1', '64:ff9b:1::1'):
            with self.subTest(address=address):
                self.assertFalse(launcher.public_address(address))

    def test_each_lookup_is_filtered_without_resolving_twice(self):
        public = [record('2606:4700:4700::1111'), record('8.8.8.8')]
        answers = iter([[record('10.0.0.1'), *public], [record('127.0.0.1')]])
        resolve = launcher.public_resolver(lambda *args: next(answers), set())
        self.assertEqual(resolve('video.example', 443, 0, socket.SOCK_STREAM), public)
        with self.assertRaisesRegex(socket.gaierror, 'POCKET_NONPUBLIC_DESTINATION'):
            resolve('video.example', 443, 0, socket.SOCK_STREAM)

    def test_explicit_proxy_endpoint_only(self):
        env = {'http_proxy': 'http://127.0.0.1:9000', 'HTTPS_PROXY': 'https://cdn.example:8080',
               'https_proxy': 'https://127.0.0.2:bad', 'HTTP_PROXY': 'file://10.0.0.1:80'}
        proxies = launcher.proxy_endpoints(env)
        self.assertEqual(proxies, {('127.0.0.1', 9000)})
        resolve = launcher.public_resolver(lambda h, p: [record('127.0.0.1', p)], proxies)
        self.assertEqual(resolve('127.0.0.1', 9000), [record('127.0.0.1', 9000)])
        for host, port in (('cdn.example', 9000), ('127.0.0.1', 9001), ('127.0.0.2', 9000)):
            with self.assertRaises(socket.gaierror):
                resolve(host, port)


if __name__ == '__main__':
    unittest.main()
