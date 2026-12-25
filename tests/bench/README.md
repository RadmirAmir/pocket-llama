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
