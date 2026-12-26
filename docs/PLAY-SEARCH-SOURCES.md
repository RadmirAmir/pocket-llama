# Web search source for Pocket Llama on Google Play

The file `assets/search/search-source.zip` travels with the application. You can
export it without enabling web search. Extract it into a new, empty directory.
Read `notices/Play-Search.txt` for authorship, changes, redistribution rights
and third-party attribution. The complete AGPL v3 is in
`notices/SearXNG-AGPL-3.0.txt`. The root Apache license and NOTICE cover
Pocket files where no different license is indicated.

## What runs

The SearXNG process and Pocket Python adapter are licensed together under
AGPL-3.0-or-later. The files in `sources/` are the exact inputs identified
by `search-runtime.lock.json`. They include the full SearXNG tree with
translations, tests, assets and authors, CPython 3.12.11 headers and source,
libxml2, libxslt, lxml, msgspec, MarkupSafe and PyYAML. The pure Python
dependencies are unmodified wheels containing editable .py files and
their notices. Open each wheel as a ZIP. The other archives retain their
own licenses and build files.

Pocket changes as of 2026-12-26 are implemented directly in these files.
There is no additional patch queue.

* `scripts/prepare-search.py` compiles msgspec and lxml for Android API 29,
  linking libxml2, libxslt and libexslt statically into lxml. It generates
  searx/version_frozen.py, copies the upstream Python files and omits the
  browser UI from the installed runtime.
* `app/src/main/assets/search/server.py` in this export is the Play-specific
  server from `distribution/play/search/server.py` in the full project.
  It configures the headless scheduler, in-memory caches, provider adapters,
  result filters and diagnostics in the child process.
* The Java sources under `app/src/main/java/dev/pocketllama/` show the
  Android client and installation steps for reference. WebSearch starts
  the child using VideoRuntime, sends a random token via stdin, reads the
  assigned loopback port and uses authenticated HTTP POST /search with JSON
  query, language and mode. The client can terminate the process. The child
  listens only on 127.0.0.1. The client is unnecessary for a standalone run.

## Build the search assets

Use a clean working directory on Linux x86-64 with Python 3.12, GNU make,
pkg-config, standard build tools and Android NDK 28.2.13676358 (r28c).
Use the ZIP's root as the working directory. To link against the matching
interpreter without downloading extra build inputs, set the environment
variable BASE_APK to the path of your installed base APK. If unavailable,
leave BASE_APK unset to download the pinned toolchain input from Maven
Central. The following commands first verify the search dependencies.

```sh
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
mkdir -p .cache/video
cp -R sources .cache/search
python3 - <<'PY'
import hashlib, json, os, pathlib, zipfile
for item in json.loads(pathlib.Path('search-runtime.lock.json').read_bytes())['artifacts']:
    src = pathlib.Path('.cache/search') / item['name']
    if src.stat().st_size != item['bytes'] or hashlib.sha256(src.read_bytes()).hexdigest() != item['sha256']:
        raise ValueError(src)
target = pathlib.Path('.cache/video/ytdl.aar')
if os.environ.get('BASE_APK'):
    with zipfile.ZipFile(os.environ['BASE_APK']) as apk, zipfile.ZipFile(target, 'w') as aar:
        aar.writestr('jni/arm64-v8a/libpython.zip.so', apk.read('assets/video/python.zip'))
else:
    from scripts.pinned_download import fetch
    lock = json.loads(pathlib.Path('video-runtime.lock.json').read_bytes())
    aar, = (a for a in lock['artifacts'] if a['name'] == 'ytdl.aar')
    fetch(aar['url'], target, aar['sha256'], aar['bytes'])
PY
python3 scripts/prepare-search.py --abi arm64-v8a
```

The build reads the interpreter's configuration and shared library from
that ZIP. The Android Java library from the AAR is unused. The archive
includes its GPL v3 text for reference. The CPython source is the upstream
release used for headers. The Android interpreter is a shared general-purpose
runtime and has its own notices. Native build paths can affect binary hashes.

The three results in `app/src/main/assets/search/` are server.py, python.zip
and runtime-id.txt. Extract python.zip to a packages directory in a writable
private working directory alongside server.py. Set PYTHONPATH to its absolute
path. Use the matching Android CPython 3.12 with the environment shown in
VideoRuntime.java and run `python -B -s server.py` as a child. Send one line
of JSON containing token, a fresh 64-character lowercase hex string. Read
the ready and port fields written to stdout. Pass the token as a Bearer
credential on the local HTTP request. The search process exits automatically
after 60 seconds. Actual queries contact external providers.

## Test the exported adapter

In a disposable Python 3.12 virtual environment, use these commands to
recreate the Play overlay path and prepare host-compatible dependencies.
The preparation step installs the locked package versions from PyPI.
The tests use simulated HTTP responses with the real SearXNG scheduler.

```sh
mkdir -p distribution/play/search
cp app/src/main/assets/search/server.py distribution/play/search/
python3 scripts/prepare-search-host.py
python3 tests/test_play_search.py "$(cat build/search-host-source.txt)"
python3 tests/test_play_search_sources.py
```

For a separate live test, run `python3 scripts/test-play-search.py`. Add
`--broad-web` to test ordinary websites and local news and require a
non-Wikipedia source for each query. Use `--exa-rate-limit` to simulate an
Exa limit and exercise the live ReaderFunded fallback without exhausting
an actual Exa quota. Check the next providers separately with simulated
empty responses, errors and timeouts from ReaderFunded.
Use public test queries only. Inspect the attempted providers, diagnostics
and returned domains for both modes. A successful fallback can mask an
unavailable provider.

For general web searches and news, SearXNG first calls `web_search_exa` at
`https://mcp.exa.ai/mcp?tools=web_search_exa`. Each lookup sends one text
query and a fixed search instruction, including the date for news. Exa sees
the IP address and app version. [Exa MCP](https://exa.ai/mcp)
offers limited free access without a key. The adapter embeds no key.
See [connection limits](https://exa.ai/docs/get-started/exa-mcp),
[terms §1.2](https://exa.ai/terms) and [query privacy](https://exa.ai/privacy-policy).
Exa may use queries and results to provide and improve its services.
Keep personal information out of queries.

Exa is the only MCP call and uses HTTPS POST. If it fails, reaches a limit
or returns no usable sources, SearXNG automatically sends an HTTPS GET to
`https://readerfunded.com/api/search` in either mode. It passes the query
as `q`, the preferred language as `lang` and `top=10`. For news it adds
`sort=recent` and either `t=day` or `t=week`. Only for this news request,
the adapter drops generic news words on the device if topic words remain.

[ReaderFunded search](https://readerfunded.com/api#credit) is free for
any use with attribution. Show a clickable [ReaderFunded](https://readerfunded.com/)
credit with its results. Search needs no registration, API key or individually
negotiated agreement. The index covers only sites funded by their readers.
ReaderFunded logs the query and the app's User-Agent. See its
[API logging details](https://readerfunded.com/api#limits) and
[privacy policy](https://readerfunded.com/privacy).

If ReaderFunded fails or returns no usable results, the remaining providers
receive the original query according to the mode.

* General web search queries Wiby and Wikipedia in parallel.
* News search queries GDELT. If that also fails or returns no usable
  stories, the adapter queries Hacker News via Algolia and requests the
  [Wikipedia news feed](https://www.mediawiki.org/wiki/Wikifeeds) in
  parallel. The feed request specifies date and language only. The adapter
  filters the selected stories by topic on the device.

The first stage with usable results ends the lookup. ReaderFunded has an
eight-second timeout and each other engine has five seconds, subject to a
21-second limit for the entire lookup. The adapter never opens a browser
or fetches the result URLs separately.

## Maintaining a Play build

In the full repository, run `python3 scripts/play_search_sources.py` to
build `build/play-sources/search-source.zip` after preparing the runtimes.
Run it with `--verify PATH` to verify an export offline. It accepts an exact
allowlist of local files and all 42 upstream inputs, using their sizes and
SHA-256 digests. The Play lock records LF-normalized source hashes. Its
non-native runtime digest is SHA-256 over Python's default ASCII JSON of
the sorted mapping from every non-.so entry name to its lowercase SHA-256.
Review source and notice changes before updating the lock.

See the [SearXNG license](https://github.com/searxng/searxng/blob/15b0c8ef3ab02a86131040e5eabc0d5b82bb9470/LICENSE)
sections 1, 4–6 and 13. A deployment that offers a modified service to remote
users must also offer those users the corresponding source through the network.
