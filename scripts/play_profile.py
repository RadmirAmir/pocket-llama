"""Reviewed Play overrides. Community upgrade identity and assets are independent."""
import hashlib
import json
import tinyasr_assets
from pathlib import Path


def config(root):
    base = json.loads((root / "distribution/release.json").read_bytes())
    profile = json.loads((root / "distribution/play/profile.json").read_bytes())
    if set(profile) != {"versionName", "versionCode", "publisher"} or profile["publisher"]["catalogUrl"]:
        raise ValueError("Unexpected Play override or external model catalog")
    return {**base, **profile, "play": True}


def notices(root):
    directory = root / "notices"
    names = json.loads((directory / "play-inventory.json").read_bytes())
    if not names or len(set(names)) != len(names) or any(
            Path(n).name != n or not n.endswith(".txt") or "/" in n or "\\" in n for n in names):
        raise ValueError("Invalid Play notice inventory")
    return [directory / n for n in sorted(names)]


def source(root, name):
    if name in ("model-catalog/catalog.signed.json", "model-catalog/bundled-key.txt"):
        return root / "distribution/play" / name
    if name == "streaming/manifest.json":
        return root / "distribution/play/streaming.json"
    if name in ("policy/ru.txt", "policy/en.txt"):
        return root / "distribution/play" / name
    return root / "app/src/main/assets" / name


def runtime(config):
    publisher = config["publisher"]
    return dict(channel="play", suryaEnabled=False, catalogUrl="",
                reportingUrl=publisher["reportingUrl"], privacyPolicyUrl=publisher["privacyPolicyUrl"],
                supportEmail=publisher["supportEmail"], publisher=publisher["name"])


POLICIES = {"policy/ru.txt", "policy/en.txt"}
NATIVE = frozenset("""
    libc++_shared.so libllama_cpu_dot.so libllama_cpu_fast.so libllama_cpu_generic.so
    libllama_cpu.so libllama_vulkan.so libonnxruntime.so libonnxruntime4j_jni.so
    libopencv_java4.so libpocket_nemotron.so libpocket_pokka.so libpocket_vulkan.so
    libpocket_zonos.so libsqlcipher.so libpython.so libtinyasr_cli.so
""".split())

# One source for the direct importer in the bundle and its generated APKs.
ADAPTERS = {
    'video/launcher.py': 'distribution/play/video/launcher.py',
    'video/personal.py': 'distribution/personal/video/personal.py',
    'search/server.py': 'distribution/play/search/server.py',
}
TOOLS = frozenset(ADAPTERS) | tinyasr_assets.ASSETS | frozenset("""
    video/yt-dlp video/python.zip video/runtime-id.txt
    search/python.zip search/runtime-id.txt search/search-source.zip
""".split())
PYTHON_BIN = 'lib/arm64-v8a/libpython.so'
PYTHON_SHA256 = '58ba29cfc5a6d88281c07b2b480fb1d8cce1b78f280b002347f792cfd9cf5901'


def prepare_tools(root):
    import play_python
    import play_search_sources
    import search_bundle
    import video_bundle

    video_bundle.inventory(root)
    search_bundle.inventory(root)
    directory = play_python.prepare(root)
    assets = root / 'app/src/main/assets'
    files = {name: assets / name for name in TOOLS}
    for name, relative in ADAPTERS.items():
        source = root / relative
        data = source.read_bytes()
        if not 0 < len(data) <= 128 * 1024:
            raise ValueError('Unexpected adapter size: ' + name)
        compile(data, name, 'exec')
        files[name] = source
    for name in ('python.zip', 'runtime-id.txt'):
        files['video/' + name] = directory / name
    files[play_search_sources.ASSET] = play_search_sources.build(root)
    files.update(tinyasr_assets.stage(root))
    return files


def verify_tools(root, archive, base):
    import play_python
    import play_search_sources

    prefix = base + 'assets/'
    for name, relative in ADAPTERS.items():
        source = root / relative
        if archive.read(prefix + name).replace(b'\r\n', b'\n') != source.read_bytes().replace(b'\r\n', b'\n'):
            raise ValueError('Stale Play adapter: ' + name)
    for path, sha in ((base + PYTHON_BIN, PYTHON_SHA256),
                      (prefix + 'video/python.zip', play_python.PLAY_SHA256),
                      (prefix + 'video/yt-dlp', play_python.TOOL_SHA256)):
        if hashlib.sha256(archive.read(path)).hexdigest() != sha:
            raise ValueError('Unexpected Play code: ' + path)
    if archive.read(prefix + 'video/runtime-id.txt') != play_python.STAMP:
        raise ValueError('Stale Play Python runtime ID')
    search = hashlib.sha256(archive.read(prefix + 'search/python.zip')).hexdigest()
    if archive.read(prefix + 'search/runtime-id.txt') != (search + '\n').encode('ascii'):
        raise ValueError('Stale Play search runtime ID')
    play_search_sources.validate_archive(archive, base, root)
    tinyasr_assets.verify(root, archive, base)
