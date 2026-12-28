# Speaker labels in Pocket Llama

For saved audio, choose **GigaAM v4** for English and Russian or install a
**TinyASR** language pack in **Settings → Models → Speech recognition**.
Speaker labeling runs separately. Choose **Nemotron 3 Diarization Q8** for automatic detection of up
to eight voices. Choose **CAM++** to specify a speaker count. New recordings
use Nemotron by default unless an explicit count above one is requested.
Existing CAM++ work is retained until recognition is explicitly restarted
with different settings. Check speaker labels before relying on them.

## Runtime and privacy

`diarization.lock.json` pins the exact official model bytes, NeMo-Speech.cpp
commit and ggml/llama submodule. The native library contains only the relevant
CPU frontend, encoder, diarization and runtime code. Its static ggml symbols
are private. It uses portable ARMv8-A instructions and requires no GPU or
vendor SDK. It normally uses two threads. During concurrent recognition on
devices with at least eight logical CPUs it uses three if Android reports no
thermal pressure at startup. The dependency's complete upstream patch series is applied to
a build-directory copy, never to the source pin. Runtime/model notices ship
inside the APK.

The worker decrypts one second of 16 kHz mono PCM at a time in memory. No
plaintext WAV, external service or network request is used for diarization.
The upstream `v3-offline` preset uses a streaming speaker cache with larger
chunks; it is not a full-recording attention graph. Only a complete speaker
map is committed to encrypted SQLCipher. Cancellation and device pressure are
checked before and after native calls. Cancellation cannot interrupt a native
kernel in the middle; it discards its late output before committing. Interrupted
speaker identification restarts from the beginning, preserving channel identity;
completed transcription windows continue with their existing checkpoints.
For imported files and deferred recognition, the service can run the
Nemotron worker alongside Silero and GigaAM. This requires at least 30
seconds of audio, four logical CPUs and 2 GiB available memory on a device
outside low-RAM, power-saving and elevated thermal states. The two workers
read the same encrypted file independently. The main worker reports both
progress counters. CAM++, disabled labels and small jobs keep their existing
execution order.

Only the speaker map is written first. Until it is complete, at most
16,384 words in 2,048 recognition parts are held in memory. If this buffer
fills, resources become constrained, or recognition finishes first, the
service waits for the speaker model and drains the queued parts in order.
An interruption before the map is complete can require recognition of the
pending parts again. Committed checkpoints remain resumable. The existing
critical thermal and memory limits still stop the job.

## Persistence and compatibility

Database setup adds columns and tables idempotently and keeps
`user_version=4`. Records predating the engine column remain CAM++.
Version 4.0 uses a separate Android package, so the earlier application keeps
its own vault. Media format compatibility does not transfer that data.
Do not change engines while reusing a speaker map or transcription checkpoints.
Explicit configuration changes/restart clear the incompatible results together.

C++ Sortformer channels are zero-based. Pocket reserves zero for unknown and
stores channels 1–8. Intervals are clipped to the recording duration. The
[word matcher](../app/src/main/java/dev/pocketllama/voice/WordSpeakers.java)
processes one transcription checkpoint at a time. Each word receives one
label. Where Nemotron intervals overlap, the latest onset wins, with the
lower channel number breaking a tie. CAM++ instead weighs observations near
a window's center. Speaker labels do not split overlapping voices into
separate audio tracks.

Completed text, speaker names, edits and source audio retain their existing
format. A recording partly recognized with an older ASR model must start
recognition again before GigaAM v4 can process it. Keep the original
installation with its data. See [compatibility](COMPATIBILITY.md).

## Build and verification

```bash
python3 scripts/prepare-diarization.py
python3 scripts/build-diarization.py
bash scripts/test-voice-core.sh
```

Linux host JNI validation uses `scripts/build-diarization.py --host` and
`tests/NemotronNativeSmoke.java`, with the public 60-second AMI excerpt shipped
by the pinned dependency. The same Java adapter and encrypted PCM reader run
the same model used on Android. The AMI excerpt is CC BY 4.0. Its reference
annotation and provenance remain in the dependency's `test_files/diar/README.md`.

On 2026-10-26 the two-thread Linux x86_64 JNI run processed the 60-second
excerpt in 3,934 ms including model load, returned 25 intervals/three channels,
and passed a fresh silent-stream check. The measured child-process peak RSS was
215,428 KiB. These host measurements cover one smoke test. See the
[model comparison](MOBILE-MODELS-0.17.md) for quality tests and limitations.

The dedicated Android workflow runs real JNI/model/encrypted PCM on Android ART,
legacy schema 1/2/4 upgrades, database reopening by older and newer helpers, speaker-zero and
overlap attribution, transaction rollback, explicit engine switching and restart.
Its native model run uses x86_64 emulation. ARM64 on a physical Snapdragon,
MediaTek, Tensor and Exynos device still requires owner testing.
