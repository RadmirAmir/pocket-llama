# Live transcription on Android

Start a recording in Studio. Words appear under the waveform after the models load and the first tokens arrive. In Community, a number such as `#2` marks a speaker within that recording. The latest words can still be waiting for a speaker assignment. Stop saves the encrypted recording before waiting for the final words. In the Play APK, run speaker detection on the saved audio. **Transcribe again** lets you choose GigaAM v4 CTC or an installed TinyASR language, with Nemotron or CAM++ for speakers. TinyASR only runs on saved or imported media.

## What runs locally

- [GigaAM-v4](https://huggingface.co/ai-sage/GigaAM-v4), MIT, bilingual E2E RNN-T. [ai-babai's ONNX export](https://huggingface.co/ai-babai/gigaam-v4-onnx) uses the 640 ms INT8 encoder, FP32 frontend, predictor and joiner. The app keeps the overlap of the 320-sample Hann window, the convolution and attention caches, predictor state and an unfinished word across packets. Word times derive from 40 ms token emission frames. They are approximate.
- Community only. [Microsoft FASTDIAR Medium](https://github.com/microsoft/fastdiar/releases/tag/v0.1.0), 4.6M parameters, via [Duet's MIT ONNX package](https://huggingface.co/BNarayanaReddy/duet-models). The upstream project publishes an MIT license and a ReDimNet2 notice. The checkpoint is `fastdiar-medium-32df7509.pt`. Its ONNX graph includes preprocessing and returns 192-dimensional vectors every 80 ms. It receives the same continuous 16 kHz mono signal as ASR, including silence. Silero VAD shares the existing verified `speech/silero.onnx`. Only the VAD input receives level adjustment.
- The [clustering algorithm](https://arxiv.org/abs/2610.02941) is adapted for bounded mobile memory. Confidence uses a cosine threshold of 0.8 over ten frames. Cluster assignment uses 0.4. Each of at most twelve speakers retains 32 recent confident anchors to compute a normalized component-wise median. The 12-frame delay gives 960 ms of context before assigning the delayed label. The Android implementation uses a per-frame speech mask and omits global re-clustering and retrospective cluster merges. Label zero means insufficient evidence. Overlapping speech can receive only one label. These settings do not reproduce the paper's accuracy numbers.

## Recording and fallback

`RecorderService` appends PCM to the existing encrypted file first. A dedicated thread binds the service, sends each 320 ms packet and unbinds on shutdown. Only one packet can be in flight. The queue can hold 128 packets (40.96 s, 1.25 MiB) during model installation and warmup. Once an acknowledgement arrives with at most 36 packets still waiting, the limit drops to 36 (11.52 s). There is no inference queue on disk. The separate `:speechLive` process holds the cross-process model lease. Each recording has a new stream, sequence number, SQLCipher draft and Binder connection. Pausing retains the model state and does not insert audio. Locking or hiding Studio removes the preview from the WebView.

Streaming requires automatic speaker counting and the bundled models. The worker checks available memory (1.5 GiB before model loading and 768 MiB during inference), Android's low-memory signal and severe thermal throttling. An overrun, missing model, low resources, worker death or invalid output abandons the live draft. Recording continues independently. The user can run offline recognition afterwards.

On stop, the recorder releases the microphone and closes the encrypted audio file. The end packet contains the unused tail, possibly empty. The worker drains the frontend, pending word and speaker labels, then closes the sessions. Publication requires matching sample counts, an acknowledgement within 12 seconds and a nonempty transcript. SQLite publishes words and rebuilt turns in a single transaction. If every speaker is unknown, the transcript remains usable with `speakers_done=0`. Automatic speaker detection on saved audio defaults to Nemotron. Incomplete drafts stay out of offline checkpoints and are cleared on failure or crash recovery. The additional SQLCipher table leaves the database version unchanged.

## Reproduce

Run `python scripts/prepare-streaming.py` and `python scripts/prepare-speech.py` during the build, or use the existing runtime preparation script. They verify each asset's pinned SHA-256 and byte length. No model download runs on the phone. The six additional model files total about 259 MiB.

With a desktop ONNX Runtime 1.32.0 jar and a Java compiler, run

```sh
python scripts/test-streaming.py --ort /path/to/onnxruntime-1.32.0.jar \
    --fleurs /path/to/fleurs --report build/streaming-test/report.json
```

The FLEURS mirror must contain `ru/` and `en/`, each with `manifest.jsonl` and `audio.zip`. The test takes the first three manifest rows per language, concatenates them without gaps and records PCM hashes, timings, label counts and word error rate. The metric ignores case and punctuation and treats ё as е. It preserves differences such as digits versus written numbers. For an independent clip, replace the two dataset options with one or more mono 16 kHz signed little-endian PCM16 files. The probe prints the transcript in that mode.

[Recorded host results](../tests/fixtures/live-speech-host.json) are a short regression sample. Speaker counts by clip expose unstable labels. FLEURS has no reference diarization in this test, so neither DER nor a quality comparison with Nemotron is reported. Flush timing covers the final packet and model processing. It excludes queued microphone audio, Binder, file sync and SQLCipher publication.

The Android video regression suite also exercises staging across two SQLCipher connections, failed publication, immediate restart, rejected late writes and a return to Nemotron. Physical-device checks still needed include screen lock during capture, pause and resume, forced death of the speech worker, repeated short recordings, memory pressure and sustained throughput on different ARM SoCs.

## Speaker return probe

```sh
python tests/bench/live_speaker_return.py --ort /path/to/onnxruntime-1.32.0.jar \
    --fleurs /path/to/fleurs --report build/streaming-test/return.json
```

The optional CPU probe concatenates RU1, RU2 and EN1 in order A B C A C B without inserted gaps. It first replays entire recordings. A fresh stream then uses disjoint excerpts split at the quietest 100 ms window within 700 ms of each midpoint. Scores compare the most frequent nonzero ID before and after each return. Ties and missing IDs count as unmatched. One pass uses word starts. A separate pass queries the production speaker lookup every 80 ms, including its 400 ms lookback, so missing ASR output cannot hide a label. Three recording sources do not establish three distinct identities. This is a small consistency check without reference DER.

In the [Windows CPU run](../tests/fixtures/live-speaker-return.json), the 80 ms lookup retained all three dominant IDs in both sequences. Individual labels varied, especially on the split excerpts, where 35 of 358 nonzero lookups differed from the dominant ID of their excerpt. Word-level returns matched for 2 of 3 sources in both sequences. EN1 initially yielded one word with an unknown ID in the replay test. Its second excerpt yielded no words in the split test.
