# Python packaged for Google Play

The Play build derives a separate ARM64 CPython 3.12.11 archive for link import and search. [play_python.py](../scripts/play_python.py) reads the restored inputs, validates their SHA-256 digests and writes only to `.cache/play-python/`. Community keeps the original video archive and marker. The Play installer receives both derived files under `assets/video/`.

## Reproduce and check

On a fresh Linux x86-64 build host, set `ANDROID_NDK_HOME` to the NDK pinned by [search-runtime.lock.json](../search-runtime.lock.json). Run `python scripts/prepare-video.py` followed by `python scripts/prepare-search.py` to restore the ARM64 inputs. With those inputs present the following two steps are offline apart from a loopback test.

```sh
python scripts/play_python.py
python tests/test_play_python.py -v
```

The reference repack used CPython 3.12.4 and zlib 1.3.1. The input pins account for Unix and Windows ZIP creator identifiers. The output has sorted names, a fixed 1980 timestamp, Unix file attributes and DEFLATE compression. A digest mismatch stops preparation. Inspect any changed inputs, licenses and compression environment before updating pins.

| File | SHA-256 |
| --- | --- |
| [Source AAR](../video-runtime.lock.json) | `579b5fb480892b1abc2b218c2089699d52759cc8d7ba256bf876453f0365faef` |
| Original normalized ZIP, Unix | `5ce8af75bd44f82fe2330408b82d2947fe322374b60fe3ba67d3f2086c2198e0` |
| Original normalized ZIP, Windows | `3a6c414c7a5da9ca554749c3dc368791626d862a34e36a1b57d273f9c68596ad` |
| ARM64 `libpython.so` launcher | `58ba29cfc5a6d88281c07b2b480fb1d8cce1b78f280b002347f792cfd9cf5901` |
| Play ZIP, 11,149,868 bytes | `f3bfef90215822ebdad025d89a776040be9ff397b3d7a46303ecb177054e4f66` |
| Play `runtime-id.txt`, 65 bytes | `4e906c023a7915a55cf5d9fe1fa3374d457da05ddc709e46ecc8559cc9fe0199` |

The marker contains the hexadecimal SHA-256 of the concatenated raw ZIP and yt-dlp digests, followed by LF. Its distinct value makes [VideoRuntime](../app/src/main/java/dev/pocketllama/video/VideoRuntime.java) reinstall both inputs on upgrade from an older bundle. It refreshes the Python entry points for direct media and YouTube imports separately.

## Component review

The original ZIP contains 942 files and 189 ELF entries including expanded symlinks. The Play ZIP contains 710 files and 108 ELF entries. Its top-level library allowlist matches the shared objects required by the retained extensions, the launcher and the two native search modules. The Android system supplies only `libc.so`, `libdl.so` and `libm.so` for these dependencies.

* The filter omits all copies of GNU Readline, History, GDBM and their `readline`, `_gdbm` and `_dbm` bindings. It also omits [Mutagen](https://github.com/quodlibet/mutagen), a GPL audio-tagging dependency in the input. The pinned yt-dlp uses Mutagen for optional thumbnail embedding. Pocket imports audio without embedding thumbnails. The filter also drops the QuickJS static library, unused curses and crypt bindings, test extensions and surplus aliases.
* [CPython terms](../notices/CPython-LICENSE.txt) and [additional notices](../notices/Play-Python.txt) cover the interpreter, incorporated code, SQLite 3.50.4, OpenSSL 3.5.2, zlib 1.3.1, bzip2 1.0.8, Expat 2.7.3, libffi, [liblzma 5.8.1](https://github.com/tukaani-project/xz/blob/v5.8.1/COPYING), Android support, POSIX semaphore support and [PyCryptodome 3.23.0](https://www.pycryptodome.org/src/license). Retain [Apache 2.0](../notices/OpenSSL-LICENSE.txt) and [SQLite](../notices/SQLite.txt) alongside those files.
* Both workers have access to the same [certifi 2026.7.22](https://pypi.org/project/certifi/2026.7.22/#files) root set. The filter copies `certifi/cacert.pem` from the search ZIP unchanged to `usr/etc/tls/cert.pem`. The 121-certificate file matched its source tarball by SHA-256. The [notice](../notices/Play-Python.txt) includes the source URL, hashes and [MPL 2.0](https://www.mozilla.org/en-US/MPL/2.0/).
* The [Termux package license statement](https://github.com/termux/termux-packages/blob/1f2af5fa7d2841db372ff0ab1b13d5807e83821b/LICENSE.md) applies the individual package terms to package patches. The [dated recipe snapshot](https://github.com/termux/termux-packages/tree/1f2af5fa7d2841db372ff0ab1b13d5807e83821b/packages) supplies license references for libffi, libandroid-support, wcwidth and libandroid-posix-semaphore. The [upstream AAR](https://github.com/yausername/youtubedl-android/tree/0.18.1) identifies the delivered binaries. Its exact Termux build revisions remain unverified. The wrapper JAR is excluded.

## Verification scope

The real-input tests rebuild from a corrupt cache, validate both APK and AAB entry layouts, parse the certificate set and inspect ARM64 ELF alignment and `DT_NEEDED` records. A separate host CPython process runs the pinned yt-dlp against a loopback HTTP server with the omitted modules blocked. It compares the downloaded M4A with the original bytes. These tests skip when the large local inputs are missing. For release evidence, confirm that all tests ran, verify the actual package and exercise both workers on Android hardware. The host run cannot confirm Android linker behavior, provider terms or store review. [Search and video distribution obligations](PLAY-RUNTIMES.md) require separate review.
