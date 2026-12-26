# Local read-aloud and voice profiles

The reader and meeting summaries share a player. **ZONOS3 · Auto** prefers the local ZONOS3-Mini CPU worker for the two stock voices. Choose **Pokka** before starting playback if speech has gaps or the phone gets warm. Stop playback to change engines. The choice applies to future stock-voice requests and new enrollments. Playback remembers the selection in private interface preferences.

Automatic selection uses Pokka when Android reports a low-memory device, when available memory is less than the system low-memory threshold plus 1,450 MiB, or when the Zonos executable or asset manifest is absent. The reserve is a conservative estimate pending measurements of peak resident memory on phones. A memory or thermal warning during playback stops the request. There is no mid-sentence engine switch or replay of already spoken text.

Before automatic selection and enrollment, the app sums all missing or incomplete Zonos assets, including the decoder needed for a future audition. It requires that much free space plus 64 MiB. It uses Pokka if the budget falls short. Each actual installation separately verifies its own storage and integrity.

Stock Zonos voices buffer up to 750 ms of audio before playback. Short utterances start as soon as the stream ends. After at least three seconds of measured audio, a cumulative producer wait exceeding 115% of audio duration selects Pokka for subsequent automatic stock requests for 15 minutes in the same app process. The timer excludes model startup and waits for the audio sink. Pausing disables measurement for the rest of the request. These are initial tuning values and require physical-device testing.

## Privacy and upgrade behavior

The user consents before sampling three to five seconds of 16 kHz mono audio from the microphone or an encrypted note. MECT-B2 runs in a separate process with only the speaker encoder loaded. It rejects short, quiet and severely clipped signals. It does not verify the identity of the speaker. Use only voices you have permission to reproduce.

An audition remains in memory until the user accepts it. A Z3V1 audition must play to completion before Save becomes available. A failed or cancelled preview leaves the previous encrypted profile intact. Saving replaces the one encrypted profile. The vault filename and authenticated data remain unchanged. The player checks the decrypted format before choosing a worker.

| Format | Contents | Worker |
| --- | --- | --- |
| PKV1 | 38–63 frames of 32 float32 values | Pokka Mini, 24 kHz |
| Z3V1 | 192 unnormalized float32 values with an 8-byte header | ZONOS3-Mini, 44.1 kHz |

A saved profile always uses its matching engine. A Z3V1 profile cannot be played by Pokka or older app versions. If memory is insufficient, select a stock voice and Pokka, or free memory and retry. To change a personal voice's engine, select a stock voice, choose the engine and create a new profile. Existing profiles remain intact until an explicit save or deletion.

Text, profile bytes and audio pass over private process pipes. The app does not create a WAV file or expose the sample to WebView. The native worker exits on parent death. Controls cancel the active child on stop, lock or backgrounding. The model installer copies only public assets to app-private, no-backup storage.

## Reproducible build

Use Python 3.11 or later, Git, CMake 3.22 or later, Ninja and the Android NDK. The tested Android toolchain was NDK r28c. Run these commands from the repository root.

```sh
python3 scripts/prepare-zonos.py
python3 scripts/build-zonos.py --ndk "$ANDROID_NDK_HOME"
```

[The lockfile](../zonos.lock.json) pins the [upstream runtime](https://github.com/Zyphra/ZONOS3-Mini/tree/9d9dfaae33f8b8303f22966e7b047fb976f261b2), ggml revision and [model assets](https://huggingface.co/Zyphra/ZONOS3-Mini/tree/8843977b1f3340c2bd8d7082692809ad5189e33c/gguf). The scripts verify each download by size and SHA-256 before publishing the cache entry. CMake applies Zyphra's convolution patch, which also declares the shared CPU API. The build creates an arm64-v8a executable named `libpocket_zonos.so` for Android's native library packaging. It uses a static C++ runtime and 16 KiB ELF load alignment.

The Zonos assets total 1,160,863,584 bytes. Allow additional space for the private installed copies. The 663 MB PTQ backbone has Q4_0 experts, Q8_0 mixers and an embedded tokenizer. The 452 MB ZAC keep2 decoder renders PCM. The 45 MB speaker encoder is installed separately on first enrollment. The stock voices use the publisher's Wyatt and Savannah embeddings. Both are US English presets and may introduce an accent when reading Russian. See [license notices](../notices/ZONOS3-Mini.txt).

## Streaming and limits

A request loads one backbone and one decoder. They share a CPU pool of two or four threads. The worker uses one KV-cached generation stream with speaker guidance scale 1. It decodes complete delayed codebook frames, discards the silence prefix and flushes the resampler tail. The first voiced frame is sent as soon as available. Later groups contain four frames. Pipe packets carry at most 8,192 PCM16 samples. AudioTrack controls playback speed and bounds buffering.

Input arrives as a complete reader request split into phrases. Audio streams before the full phrase has finished. The app does not consume partial LLM tokens. The built-in formatter handles Russian and English integers, leading-zero codes and common numeric dates. It does not provide Pokka's full inflection, currency, abbreviation or stress rules. Check dates, mixed-language passages and phone numbers with representative text. Generated pronunciation and voice similarity are probabilistic.

## Checks

```sh
bash scripts/test-core.sh
python3 scripts/build-zonos.py --host
python3 scripts/test-zonos.py
node scripts/test-tts-ui.cjs
```

The native smoke test uses public stock speech and enrolls a synthetic sample entirely in memory. A Windows x64 run on an Intel Core Ultra 9 185H produced 7.40 seconds of Russian and English audio in 14.31 seconds, with first PCM after 2.67 seconds including startup. Reusing a synthetic profile produced 1.93 seconds of audio in 4.03 seconds. A repeat with less concurrent load yielded 7.40 seconds in 7.11 seconds (first PCM 2.14 seconds, 55 packets). Profile reuse yielded 1.93 seconds in 2.99 seconds (first PCM 1.91 seconds, 14 packets). Both runs captured the first packet at the pipe. First audible playback also depends on prebuffering and the audio device. The UI suite uses a mocked Android bridge. Neither check measures Android latency, accent quality or speaker fidelity. Zyphra's [Pixel 9 measurements](https://www.zyphra.com/our-work/zonos3-mini) use WebGPU.

Before release, test in airplane mode on physical Android devices. Record cold and warm first audible sample, real-time factor, underruns, peak memory and thermal state. Exercise both stock voices, an existing PKV1 profile and a new Z3V1 audition. Verify stop, pause, resume, speed changes, lock, profile rejection and cancellation during installation. On a constrained device verify that stock voices use Pokka and personal profiles are never interpreted by the wrong worker.
