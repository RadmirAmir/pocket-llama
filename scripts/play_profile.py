"""Reviewed Play overrides. Community upgrade identity and assets are independent."""
import json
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
    libpocket_zonos.so libsqlcipher.so
""".split())
