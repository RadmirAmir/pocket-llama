"""Match PokkaAssets.java in the APK, install-time speech pack and Android test."""

def packaged_name(name):
    # aapt may unpack resources ending in .gz. The runtime reads the original gzip.
    return name + '.pokka' if name.endswith('.gz') else name
