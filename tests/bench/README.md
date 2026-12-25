# Comparing Pocket Llama on one host

The inputs here are generated, checked-in fixtures or public model assets. Use trusted local source trees. The harness compiles and executes Java from both. It does not use an installed application, recordings, a signing key or an existing database.

## Paired Java runs

Use Python 3.11+, JDK 17 on PATH and a checkout containing the reference tag. Run these commands in the repository root. For Windows, use the same paths and either PowerShell or Git Bash. The runner chooses the classpath separator for the host OS.

```sh
git worktree add --detach build/reference-016 914af3392469da539f3d823266204ecdf5ce03f8
python3 scripts/prepare-test-deps.py
python3 tests/bench/host_compare.py --reference build/reference-016 --trials 5 --output build/paired.json
```

The default cases cover chat streaming, a vision request body, retrieval, encrypted audio, resampling, text preparation for the reader and PDF/XLSX export. The runner uses a temporary directory and refuses to replace a previous JSON report. In these default workloads each case must agree across both builds and every trial before the report is written. Checks include ordered IDs, sample and token fingerprints, the PDF checksum and hashes of every XML member of the workbook. A matching fingerprint only establishes agreement on that input.

For OCR, gallery and speech, also provide the Android API 36 SDK, a Java 21 runtime, Pillow and PyYAML. Restore the locked assets with the existing preparation scripts or pass `--models PATH` pointing at a local copy containing the `speech` and `ocr` subfolders. You can extract those two directories from a verified preview APK. The manifest hashes are checked before launching ONNX Runtime.

```sh
python3 scripts/prepare-speech.py
python3 scripts/prepare-ocr.py
python3 tests/bench/prepare_ocr.py --names v5-v5 --without-fonts
curl -fL https://repo.maven.apache.org/maven2/org/jsoup/jsoup/1.21.2/jsoup-1.21.2.jar -o build/jsoup.jar
curl -fL https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.23.2/onnxruntime-1.23.2.jar -o build/ort.jar
curl -fL https://repo.maven.apache.org/maven2/org/robolectric/android-all/16-robolectric-13921718-2/android-all-16-robolectric-13921718-2.jar -o build/android-all.jar

python3 tests/bench/host_compare.py --reference build/reference-016 \
  --java21 "$JAVA21_HOME/bin/java" --android-jar "$ANDROID_HOME/platforms/android-36/android.jar" \
  --android-all build/android-all.jar --ort build/ort.jar --jsoup build/jsoup.jar \
  --reference-ocr build/bench/ocr-assets/reference --ocr-forms --cases html gallery speech ocr sse upload rag pcm resample narration export surya \
  --trials 5 --output build/paired-all.json
```

The runner pins those three host dependencies by SHA-256. It uses the same JSON dependency as the host tests. For the gallery it uses Android's JSON and streaming reader classes and a synthetic storage context. Only the gallery, speech and OCR cases run on Java 21. You can run any subset with `--cases`. The `html` case includes a separate, untimed comparison of complete parsed output or expected exception class on 5,000 generated fragments.

The `ocr` case requires the original 0.16.1 model files under `--reference-ocr`. The app assets supply the candidate. Each tree must produce stable raw fingerprints on all runs. The expanded boxes and model scores can change between trees. The probe requires the exact eight lines including spaces in both single and batched modes, plus all 38 synthetic regions at their expected locations in reading order. All remaining OCR workloads require identical checksums across trees.

The optional `--ocr-forms` runs both CPU graphs on 21 rotations of one generated two-column bilingual form from −10° to +10°. It reports exact page matches, page matches ignoring ASCII spaces and agreement of the unordered field lists with duplicates. Check the output under `forms.pages` for missed fields or spacing changes. This targeted reading order regression cannot estimate accuracy on real documents.

### Reading the results

Each trial starts a fresh JVM per tree and case, alternating which tree goes first. All inner runs use warm-ups, identical batches and the same virtual processor count. Workload-specific counts live in [mobile](mobile/) and the JSON. Each row in the CSV summary gives the median of the per-JVM medians in nanoseconds and allocated bytes per operation. The JSON also contains per-JVM p90 and minimum times and correctness evidence. No wall-clock threshold gates an Android release.

* Allocation counters measure only the calling Java thread. They exclude native buffers, other threads, RSS and a device's memory pressure. A value of zero in a warmed loop says nothing about model loading costs.
* The reference adapters for ranking and image serialization reproduce their former inline loops with an in-memory corpus and a checksum sink. The current adapters call the extracted components. SQL, sockets and actual token generation are outside those two timers.
* `ocr-8-*` runs both Paddle networks on a generated bilingual page using the same fixture as the Android test. `gigaam-input-12s` and `campplus-input-1.6s` cover feature preparation. There are separate, untimed checks of the models. `silero-step` runs the recurrent ONNX detector. The TTS cases cover input segmentation only.
* `gallery` uses 12 synthetic encrypted documents with eight pages and 40 recognized lines each. `pcm` reopens a generated 15-minute file. The keys used for these fixtures never enter an APK.

## Other probes

```sh
python3 tests/bench/voice_library_sql.py
python3 tests/bench/note_previews.py
python3 tests/bench/rag_cleanup.py
python3 tests/bench/runtime_unpack.py path/to/opencv-4.12.0.aar

npm install --no-save --ignore-scripts playwright@1.62.1 axe-core@4.11.1
npx playwright install chromium
node tests/bench/chat_stream.cjs build/reference-016
node tests/bench/chat_stream.cjs
node tests/bench/voice_library.cjs --reference build/reference-016
node tests/bench/voice_library.cjs
node scripts/test-translations.cjs --bench
```

For a local Chromium executable set `CHAT_QA_BROWSER`. Browser runs use a synthetic bridge. The recording library probe verifies scroll and keyboard focus across progress updates and visits 2,051 rows on the current build. The SQLite scripts exercise seeded in-memory databases. Separate Android tests run actual SQLCipher, microphone, camera, WebView and CPU model probes.

For GGUF, compile the same reader probe against each tree. On Windows quote the paths with spaces. Replace `app` with `build/reference-016/app` in the first command to measure the reference. A real file is optional.

```sh
javac --release 11 -encoding UTF-8 -d build/meta \
  app/src/main/java/dev/pocketllama/core/GgufMetadata.java \
  app/src/main/java/dev/pocketllama/core/GgufReader.java tests/bench/GgufRead.java
java -Xmx24m -cp build/meta dev.pocketllama.bench.GgufRead 151936 3
java -Xmx24m -cp build/meta dev.pocketllama.bench.GgufRead --file path/to/model.gguf 3
```

## 0.17 public speech and image tests

Read [model results and data credits](../../docs/MOBILE-MODELS-0.17.md) before downloading. These are optional, multi-gigabyte local runs. Keep inputs, outputs, model caches and intermediate vectors outside version control. Make separate output directories for each experiment. Use Python 3.11+, Java 21, the jars above, Pillow, PyYAML, NumPy and PyArrow. The following snippets use Bash with JDK 21 on PATH and the models from the paired setup. The comparison checkouts require the full project history.

### Speech

The baseline checkout exposes the original windowing behavior through the same input protocol. The host probe starts a new VAD for each recording. Timing excludes initial ASR model loading. The series test joins three complete clips at a time, with 80 ms of additional silence. A lower real-time factor means faster processing on that host.

```sh
git worktree add --detach build/speech-before 1e0b434a32b0e78bb3521bdfed2fdbcc0112094e
python3 tests/bench/fleurs.py --ort build/ort.jar --prepare --out build/bench/single
python3 tests/bench/fleurs.py --ort build/ort.jar --engine build/speech-before --out build/bench/single-before
python3 tests/bench/fleurs.py --ort build/ort.jar --series --out build/bench/series
python3 tests/bench/fleurs.py --ort build/ort.jar --series --engine build/speech-before --out build/bench/series-before
python3 tests/bench/fleurs_noise.py --ort build/ort.jar --prepare --out build/bench/noise
for ctc in int8 int4 fp16; do
  python3 tests/bench/fleurs.py --ort build/ort.jar --prepare --calibration-only \
    --ctc "$ctc" --out "build/bench/asr-$ctc"
done
```

`--prepare` downloads and verifies the specified public assets. Omit it for offline runs. The alternate CTC tests require the normal speech pack and isolate the selected weights in a temporary directory. They leave the packaged model unchanged. Per-clip JSONL includes error counts, duration, data split and timings. Keep clips in manifest order when pairing them. `unseenText` excludes matches to normalized calibration transcripts within each language.

### Scanner

Download [the pinned Russian corpus](https://huggingface.co/datasets/metrika-labs/ru-ocr-benchmark-hard/tree/35c69fc442c92fd9d208e74ac679b8989cea2751) to `$HARD` with its `pages/` directory intact and the [SROIE test parquet](https://huggingface.co/datasets/jsdnrs/ICDAR2019-SROIE/tree/bffe40c26759f3376ec2b3ae9031dbba54cd587c/data) to `$SROIE`. The scripts check the image manifest and parquet hashes. Only use the small `sample` subsets when tuning. The full report separates the held-out pages. Synthetic fixtures also require the pinned fonts.

```sh
git worktree add --detach build/ocr-before 07842ca8dc7c343d75aa72b53477d067dda87e11
python3 tests/bench/prepare_ocr.py --names v5-v5 dt-rc dt-rs
for rev in mobile before; do
  args=(--ort build/ort.jar --out "build/bench/ocr-$rev")
  if [[ $rev == before ]]; then
    args+=(--engine build/ocr-before --names v5-v5)
  fi
  python3 tests/bench/ocr.py "${args[@]}"
  python3 tests/bench/ocr.py "${args[@]}" --holdout
  python3 tests/bench/ocr.py "${args[@]}" --perspective
  python3 tests/bench/ocr.py "${args[@]}" --hard full --hard-root "$HARD"
  python3 tests/bench/ocr.py "${args[@]}" --receipts full --sroie-file "$SROIE"
done
python3 -m unittest discover -s tests/bench -p 'test_ocr_metrics.py'
```

For other single-recognizer pairs select the corresponding source revision, assets from [ocr-candidates.json](ocr-candidates.json) and a fresh output directory. Never compare different scripts with a mismatched alphabet. The Java probe runs the app's CPU paths. Pillow's decoding, rasterization and JPEG pipeline are host specific.

### ARM64 Linux and the reader

The [Linux ARM64 job](../../.github/workflows/android.yml) specifies the JDK, Python and native toolchain dependencies. Use a Linux AArch64 CPU, the reference checkout above and a clean build directory. The accelerated run needs the same files as the preceding chat run. It tests only instruction sets supported by the kernel.

```sh
for mode in models paired reader chat accelerated; do
  bash tests/bench/arm_cpu.sh "$mode" || exit 1
done
```

The reader uses the same Pokka bundle in both revisions. It emits short synthetic clips and private test profiles under `build/`. Compare the independent [holdout prompts](spoken-holdout.json) with the [exploratory prompts](spoken-values.json). A transcription match checks how a second model hears a value. The CAM++ score checks an embedding preference for the source among two synthetic voices. Neither evaluates naturalness.

For text only, copy [spoken_forms.rs](spoken_forms.rs) to the binary directory created by the reader job. Supply uncompressed slices of shard 99 from the [Google text normalization archive](https://www.kaggle.com/datasets/richardwilliamsproat/text-normalization-for-english-russian-and-polish). The script hashes the required prefix before reading labels. Use `--part 91` and the corresponding inputs for development.

```sh
src=build/pokka-aarch64-unknown-linux-gnu/rust
cp tests/bench/spoken_forms.rs "$src/pokka-core/src/bin/"
cargo +1.100.1 build --locked --release --manifest-path "$src/Cargo.toml" -p pokka-core --bin spoken_forms
bundle=.cache/pokka/$(python3 -c 'import json; print(json.load(open("pokka.lock.json"))["revision"])')
reader=(--worker "$src/target/release/spoken_forms" --bundle "$bundle")
python3 tests/bench/spoken_forms.py --lang ru --part 99 --shard "$RU99" "${reader[@]}"
python3 tests/bench/spoken_forms.py --lang en --part 99 --shard "$EN99" "${reader[@]}"
```

Optional standalone comparisons use isolated Python environments, `runorm==2.0.4` with locally prepared weights for Russian and `wetext==0.2.1` for English. Confirm the model terms and dependencies first. Replace the two reader options with `--external --runorm-root "$RUNORM_ROOT"` or `--external`, respectively. The external engines process the identical text without Pokka.

### Local generation and retrieval

Use a host `llama-server` from [llama.lock](../../llama.lock) and its matching libraries. Supply a trusted local binary as `$SERVER`. Preload the entries needed for your experiment into `$MODELS` with the exact filenames, revisions and digests in [chat-candidates.json](chat-candidates.json), [embedding-candidates.json](embedding-candidates.json) and [rag-model.lock.json](../../rag-model.lock.json). Check the terms for each model before retrieving it. These tests never send the fixture text to a model provider. They communicate with a temporary server on loopback.

```sh
local_args=(--server "$SERVER" --models "$MODELS")
python3 tests/bench/chat.py "${local_args[@]}" --names fast balanced --trials 3
python3 scripts/test-summary-live.py --server "$SERVER" --model "$BALANCED_GGUF" \
  --json-jar build/test-deps/json.jar --context 2048 \
  --video-fixture tests/fixtures/video-summary-varied-84.json --out build/bench/video-ru
git show 0df3da1236dc5fadd06b012361e15831198edeeb:app/src/main/java/dev/pocketllama/rag/RagRanker.java > build/RagRanker.java
old=(--replay --rrf-source build/RagRanker.java)
for suite in retrieval xquad; do
  extra=()
  if [[ $suite == xquad ]]; then extra+=(--input "$XQUAD"); fi
  python3 "tests/bench/$suite.py" "${local_args[@]}" "${extra[@]}"
  python3 "tests/bench/$suite.py" "${local_args[@]}" "${extra[@]}" "${old[@]}"
done
python3 tests/bench/retrieval.py "${local_args[@]}" --holdout
python3 tests/bench/retrieval.py "${local_args[@]}" --holdout "${old[@]}"
```

Set `$XQUAD` to the directory containing `xquad.en.json` and `xquad.ru.json` from the [pinned revision](https://github.com/google-deepmind/xquad/tree/7d30520c717524000f0d9d2f9c10a069acd9d285). The second pass reuses vectors and lexical matches to isolate ranking. The reports count each language direction separately. Remove the chat `--names fast balanced` filter only when the other six weights are available. For the meeting fixture omit `--video-fixture`. Repeat with `--english`, `--inject-length` or [the English video](../fixtures/video-summary-en-84.json) in a fresh output directory. See [the results](../../docs/MOBILE-MODELS-0.17.md) for interpretation.

## 0.17.1 reader, English receipts and meetings

Run the commands below with Bash, the host dependencies above, and an empty output directory for each comparison. Use the same four-thread CPU server and 2048-token context across the meeting runs. Reports use Java wall time around selection with an already running server. They exclude loading the GGUF and transcribing audio. On the host, the highlights probe reads the input from memory. SQLite, encryption, audio decoding, Android services and WebView rendering are outside the timer.

### Reader and receipts

Use the ARM64 host reader job above or two identically built binaries for your CPU, one from [0.17.0](https://github.com/RadmirAmir/pocket-llama/tree/96d3fed1b7ae83c9ece45af2fe65bf8e5d9cd876) and one from this checkout. Give `--reference` and `--current` the actual `pocket-tts` executables. The reader tests require the pinned `pokka` bundle, speech assets, ORT jar and Java 21, plus the Java compiler on PATH. `--profiles` recreates the same five seconds of stock speech and enrolls a synthetic voice in memory. Keep the scratch directory private. Never supply personal audio or an enrolled profile.

```bash
rt=(--reference "$OLD_TTS" --current "$NEW_TTS" --pokka "$bundle"
    --speech "$SPEECH" --ort build/ort.jar --java21 "$JAVA21"
    --out build/bench/reader-171)
python3 tests/bench/spoken.py "${rt[@]}" --codes
for mode in stock profiles; do
  more=()
  if [[ $mode == profiles ]]; then more=(--profiles); fi
  python3 tests/bench/spoken.py "${rt[@]}" --codes --holdout "${more[@]}"
  python3 tests/bench/spoken.py "${rt[@]}" --codes --repeated "${more[@]}"
  python3 tests/bench/spoken.py "${rt[@]}" --holdout "${more[@]}"
done

python3 tests/bench/spoken_forms.py "${reader[@]}" --reference-worker "$OLD_FORMS" \
  --lang en --part 99 --shard "$EN99"

python3 tests/bench/ocr.py --ort build/ort.jar --java21 "$JAVA21" \
  --names mobile english --receipts full --sroie-file "$SROIE" \
  --mobile "$OCR171" --out build/bench/receipts-171
```

`OLD_FORMS` and `reader` refer to the two `spoken_forms` binaries built as above. Repeat for both languages and both shards. [Code fixtures](spoken-codes.json) measure the digits in order. Keep development, holdout and repeat results separate. Long runs influenced the final grouping rule. Count an ASR homophone as an error. Check the current and reference PCM files byte for byte for the independent date and amount controls. The two receipt modes share the detector and geometry. `OCR171` must contain all six files in the app’s OCR manifest. On SROIE the amount check only searches the recognized text. It cannot identify the correct field.

After the [standalone frontend setup](#arm64-linux-and-the-reader), use `--with-normalizers` for a paired audio experiment. Point `RUNORM_ROOT` at the directory containing `models/` and make the pinned [RuModernBERT-small](https://huggingface.co/deepvk/RuModernBERT-small/tree/06d09cc59b2c4f61cb84e398e96e17aeead5b8b8) snapshot available in the local Hugging Face cache. The prepared environment used RUNorm 2.0.4 and WeText 0.2.1. Both passes use the identical Pocket worker. The second pass first normalizes whole RU prompts with RUNorm and whole EN prompts with WeText. Keep the task files, target transcriptions and speaker presets identical. Read the results for equivalent renderings as well as errors.

```bash
export HF_HUB_OFFLINE=1 TRANSFORMERS_OFFLINE=1
both=(--reference "$NEW_TTS" --current "$NEW_TTS" --pokka "$bundle"
      --speech "$SPEECH" --ort build/ort.jar --java21 "$JAVA21"
      --with-normalizers "$RUNORM_ROOT" --out build/bench/reader-171)
python3 tests/bench/spoken.py "${both[@]}"
python3 tests/bench/spoken.py "${both[@]}" --codes
python3 tests/bench/spoken.py "${both[@]}" --holdout
python3 tests/bench/spoken.py "${both[@]}" --codes --holdout
python3 tests/bench/spoken.py "${both[@]}" --codes --repeated
```

### Meeting data

Use Python 3.11+, PyArrow, the pinned JSON jar from `scripts/prepare-test-deps.py` and a JDK. Keep these two [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) source trees separate. Preserve the folder names, file names, bytes and original license notices. The scripts verify the required files locally by hash.

- [Veche-Bench by artem-tish](https://huggingface.co/datasets/artem-tish/veche-bench/tree/a0ab08d6887b64995d076b475a87310953a51138) supplies Russian role-play meetings. Put `data_raw/<meeting>/annotations.json` and `data_raw/<meeting>/<meeting>.json` under `VECHE` for all nine folders. This probe uses text only.
- [Meeting Notes Extractive v1 by Jvachier](https://huggingface.co/datasets/Jvachier/meeting-notes-extractive-v1/tree/74d1a4c0e6594e6f53db4b5c878d15ffdfdbed44) supplies English sentence labels. Put `data/ami/sentences/test.parquet` and `data/synthetic/sentences/test.parquet` under `NOTES`. The AMI subset derives from the [AMI Meeting Corpus](https://groups.inf.ed.ac.uk/ami/corpus/). Keep its sparse labels separate from generated dialogue.

```bash
data=(--veche "$VECHE" --notes "$NOTES")
chat=(--server "$SERVER" --models "$MODELS" --context 2048)
python3 tests/bench/meetings.py "${data[@]}" "${chat[@]}" --name balanced \
  --engine "$CHECKOUT_0170" --out build/bench/before
for size in sample full; do
  more=()
  if [[ $size == full ]]; then more=(--long); fi
  python3 tests/bench/meetings.py "${data[@]}" "${more[@]}" \
    --name highlights --out "build/bench/$size-quick"
  python3 tests/bench/meetings.py "${data[@]}" "${chat[@]}" "${more[@]}" \
    --name balanced --out "build/bench/$size-qwen2b"
  python3 tests/bench/meetings.py "${data[@]}" "${chat[@]}" "${more[@]}" \
    --name fast --family ru --out "build/bench/$size-qwen08b"
done
```

`CHECKOUT_0170` must be a trusted source checkout of the tag above. The runner compiles and executes Java from it. For `highlights`, the JVM runs with `-Xmx32m` and needs neither weights nor a server. For generation use the pinned server and the exact filenames in [chat-candidates.json](chat-candidates.json). Keep each corpus separate with `--family ru`, `--family ami` or `--family en`. Both source trees are still validated.

The default selection takes up to two disjoint 20-turn windows per Russian meeting near aligned assignment evidence, 20 AMI windows near an annotation when possible, and 30 middle windows from synthetic English meetings. SHA-256 sorting fixes the choice and order. `--long` uses full transcripts from nine Russian, two AMI and eight synthetic meetings. These overlap the short test. The script escapes literal citation markers and collapses whitespace. For Russian it lowercases, maps ё to е and looks for a whole contiguous sequence shared by a turn and the annotation, with the shorter side at least five words. For English, labels attach to individual sentences. A label can mark context or a reply.

`verbatim` counts bullets whose text, after whitespace and NFC normalization and removal of the link, task fields and a terminal truncation mark, occurs in a cited turn. `tasksHits` and `decisionsHits` count labeled turn numbers cited in that section. `Anywhere` also counts matches in the overview and other sections. `hardNegativeLinks` counts marked distractors cited as tasks or decisions. These counts cannot certify that an action was agreed, that the speaker is correct, or that a useful paraphrase was wrong. The report stores source hashes and aggregates. The working directory contains a temporary copy of the public text.

### Following a reply in key excerpts

To compare the effect of the extra source after a short response, use [the earlier app files](https://github.com/RadmirAmir/pocket-llama/tree/95b081fdd9925436b96861376291df5dc395c8c6) in `BEFORE_REPLY`. Put the corresponding `validation.parquet` beside each English `test.parquet`. The following runs use every complete, non-overlapping group of 20 sentences starting at offset zero within each conversation. They discard the short remainder at the end of each conversation. They overlap earlier probes. The additional English results informed the final cue list.

```bash
for split in validation test; do
  for variant in before after; do
    src="$PWD"
    if [[ $variant == before ]]; then src="$BEFORE_REPLY"; fi
    python3 tests/bench/meetings.py --notes "$NOTES" --name highlights \
      --partition "$split" --engine "$src" --out "build/bench/reply-$variant-$split"
  done
done
```

The additional quote may appear only in the overview. Check both the count of citations and the evidence found anywhere. `negativeAnywhere` counts unique marked distractors linked in any section. Only the overview can grow. `--partition` skips Veche and cannot be combined with model generation or `--long`.

### Optional Russian specialist

The [vdovich Russian meeting model](https://huggingface.co/vdovich/Qwen3.5-0.8B-russian-summary/tree/1b76b50c8e894a4ebe28d60fe75b1c26a9fe2e94) provides MLX weights under Apache 2.0. Copy its six pinned `bf16/` files to `BF16`. Use NumPy and the converters from the [same llama.cpp revision as the server](https://github.com/ggml-org/llama.cpp/tree/1b70350c92563449576bcbbf552994b1d1ed847d). The conversion restores the HF names, 18 convolution axes and 61 normalization offsets for this specific text model. No remote Python code is required from the model repository.

```bash
out=build/bench/ru-meeting
python3 tests/bench/prepare_ru_meeting.py "$BF16" "$out/hf"
python3 "$LLAMA_CPP/convert_hf_to_gguf.py" --no-mtp --outtype bf16 \
  --outfile "$out/ru08-bf16.gguf" --model-name RussianSummary08 "$out/hf"
llama-quantize "$out/ru08-bf16.gguf" "$out/ru08-q5.gguf" Q5_K_M 2
python3 tests/bench/meetings.py "${data[@]}" --family ru --name ru-meeting \
  --server "$SERVER" --models "$out" --out "$out/sample"
python3 tests/bench/meetings.py "${data[@]}" --family ru --name ru-meeting \
  --server "$SERVER" --models "$out" --long --out "$out/long"
python3 tests/bench/chat.py --server "$SERVER" --models "$out" --names ru-meeting \
  --trials 3 --out "$out/chat"
python3 tests/bench/chat.py --server "$SERVER" --models "$MODELS" --names fast \
  --trials 3 --out "$out/chat-fast"
```

The general chat test keeps its eight-model default. The Russian specialist is evaluated only when explicitly named. The output directory `hf` must be new. The test requires the exact converted bytes recorded in [meetings.py](meetings.py). Converter, serializer or CPU differences may affect the hash. Investigate any mismatch before using a different build. The app has no automatic download for this derivative. The experiment holds Pocket's citation contract fixed. The author's free-form prompts and summary-quality evaluation are different tasks. See the [0.17.1 results](../../docs/MOBILE-UPDATE-0.17.1.md).
