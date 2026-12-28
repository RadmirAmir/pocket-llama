# TinyASR command-line decoder

This program reads uncompressed TinyASR and Silero weights, recognizes local 16 kHz mono audio and writes JSON to standard output. It needs no GUI, network access, application package, JNI library, package manager or persistent service. It runs as an ordinary executable. The Android build uses a .so filename so APK installers can extract it into a native executable directory.

## License and sources

The wrapper and its scripts are released under GPL-3.0-or-later and come without warranty. The archive includes the GNU GPL text in COPYING. The unmodified [upstream TinyASR library](https://github.com/dkaraush/tinyasr/tree/39021c5372df3d311c9968583c60331e03ab097b) and its contributor notices are under upstream/. The upstream license is GPL-3.0-or-later. The wrapper uses the Rust API of this library. The source package also includes Rust and Android toolchain notices under notices/. The lock records the exact source and tool versions.

The source archive contains the CLI and build scripts plus all library modules used to build it. No model, test recording or transcript is part of this source archive. Provide a trusted raw .tzf file for the requested language and a raw silero_vad.onnx. Decompress .gz model files first. Model terms apply separately. The CLI checks file sizes but assumes the calling process has verified model provenance and integrity.

## Build on Windows x64

Use Python 3.11 or newer, tar.exe, the Visual Studio 2022 x64 Native Tools command prompt for the optional Windows build and an empty writable tool folder. Start PowerShell in the extracted source directory. To build from a checkout of the wrapper, place the pinned library source in a sibling folder named upstream, or pass --upstream with its path. Preserve LF endings. The source ZIP already has the correct tree. No download is performed by build.py.

The following PowerShell commands fetch and verify the pinned official tool archives. Review and accept the applicable Android SDK and NDK terms before obtaining the toolchain. Existing extracted archives can be reused.

~~~powershell
$tools = Join-Path $PWD 'tools'
New-Item -ItemType Directory -Force -Path $tools | Out-Null
$lock = Get-Content -LiteralPath tinyasr.lock.json -Raw | ConvertFrom-Json
foreach ($item in $lock.tool_archives) {
    $path = Join-Path $tools ([System.IO.Path]::GetFileName($item.url))
    curl.exe --fail --location --output $path $item.url
    if ($LASTEXITCODE -ne 0 -or (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $item.sha256) {
        throw 'Tool archive download or checksum failed'
    }
    tar.exe -xf $path -C $tools
    if ($LASTEXITCODE -ne 0) { throw 'Tool extraction failed' }
}
python -B build.py --tools $tools --out out/android --source-zip out/tinyasr-source.zip
~~~

The Android target is aarch64-linux-android at API 29. The NDK r28c Clang driver links a position-independent executable. The builder checks its architecture, interpreter, PIE flag, permissions and 16 KiB load alignment with llvm-readelf and saves a copy of the report. The Android build uses ordinary ARM64 features with no CPU-specific tuning. The command above also regenerates the redistributable source archive.

To test a modified library, edit upstream/ and add --modified to bypass the pinned source fingerprint. The fingerprint covers Cargo.toml, LICENSE, README.md, include/ and src/. Sort relative paths with forward slashes, then hash the concatenation of each UTF-8 name, one zero byte and that file's raw SHA-256 digest with SHA-256. The lock specifies the original file count and fingerprint.

In a Windows x64 Native Tools shell, run the optional host build and protocol test with a local speech sample. Use the same source directory.

~~~powershell
python -B build.py --tools tools --out out/windows --host
python -B smoke.py out/windows/tinyasr_cli.exe --model en-ru-uk.tzf --vad silero_vad.onnx --lang ru --pcm speech.pcm
~~~

## Use

On Android, copy the native executable to a writable executable directory available to your shell, mark it executable and run it directly. For a standalone check on a test device with USB debugging enabled, these commands transfer only the executable. Copy the chosen weights and raw test audio separately to the same device directory.

~~~sh
adb push out/android/libtinyasr_cli.so /data/local/tmp/tinyasr-cli
adb shell chmod 755 /data/local/tmp/tinyasr-cli
adb shell 'cd /data/local/tmp && ./tinyasr-cli --raw --model en-ru-uk.tzf --vad silero_vad.onnx --lang ru < speech.pcm > words.json'
~~~

For a single raw recording, use --raw with the executable for your platform. The input is signed 16-bit little-endian mono PCM, 16,000 samples per second, without a WAV header. This mode accepts one recording up to six hours, reads until EOF and writes one JSON array. An odd final byte or a failed decode causes a nonzero exit. Discard any partial output on failure.

The default protocol supports independent requests in one process. Use --model PATH --vad PATH --lang CODE and optionally --threads 2 --beam 4. A single model language is required. Allowed thread counts are 1 through 4 and beam widths 1 through 16. The model and VAD file size limits are 256 MiB and 16 MiB respectively.

* On success the program writes READY followed by LF and flushes.
* Each input request is an unsigned little-endian 32-bit sample count followed by exactly that many PCM samples in the same format. A block may contain 1 to 1,920,000 samples, at most 120 seconds.
* For each request it writes and flushes one UTF-8 JSON array followed by LF. The response limit is 1 MiB. Silence produces an empty array. Each word has numeric start and end in seconds relative to that block, string text, and boolean join. A true join attaches the word to its predecessor without inserting a space.
* Send clean EOF between blocks to exit. Diagnostic messages use stderr. Invalid arguments, out-of-range sizes, truncated inputs and decoding errors exit nonzero. Discard incomplete output.

Each block starts a new full-context Transcription with its own VAD state. Only the weights and worker pool are shared. Neither language detection nor the optional paragraph formatter runs in this decoder.
