# Architecture of Pocket Llama 4.0

[Build](BUILDING.md) · [0.17.1 results](MOBILE-UPDATE-0.17.1.md) · [0.17 review](MOBILE-REVIEW-0.17.md) · [Model evaluation](MOBILE-MODELS-0.17.md) · [Release and rollback](RELEASE.md)

The Android app hosts local HTML screens, Java platform code and CPU inference workers. The GitHub edition uses `dev.pocketllama.community` and a dedicated signing certificate. Its vault is isolated from CI, personal and older public installations. Keystore aliases, encrypted media formats and the [0.13.4 recovery point](../AGENTS.md) remain intact. The 4.0 Android application logic and inference models match the [0.17.1 measurements](MOBILE-UPDATE-0.17.1.md). The package name, label, signature and distribution mechanism changed.

## Resource ownership

| Resource | Owner | Lifetime and handoff |
| --- | --- | --- |
| UI access | `AccessSession`, `GateSession`, `SecureActivity` | Process-local grant and generation. Suspend access before leaving a screen. Verify the current generation before accepting delayed work. |
| Screen requests | `UiHost`, `native-rpc.js`, activity bridges | Only approved local assets and actions. Each screen has its own pending requests and view state. |
| Encrypted data | `Vault`, `VaultMigration`, keyed stores and `ChunkedFile` | Keep the vault key independent of the PIN. Publish a new file only after the writer closes successfully. |
| Recording and playback | `RecorderService`, `RecordingPlayer`, `PokkaPlayer` | User-initiated recording can continue in the background. Interactive playback, auditions and voice enrollment belong to the visible session. |
| Heavy jobs | `ModelLease`, job-specific services | A canonical path and a file lock exclude competing heavy workers within and across app processes. Stop requests remain observable while waiting. |
| ASR and speakers | `SpeechService`, `RecognitionCheckpoints`, `SpeechModels` | Stream encrypted PCM through separate stages. Keep model sessions scoped to their stage. |
| OCR | `OcrService`, `OcrEngine`, `SuryaPipeline` | Sequential pages, lazy CPU sessions, cancellable execution and per-page state. Manual corrections survive interrupted work. |
| Chat and summaries | `ChatTurn`, `ChatApi`, `LocalSummary`, `SummaryService`, `TranscriptHighlights` | Bound context, resolve citations to stored turns and keep the last usable result until commit. |
| Private model processes | `PrivateModelServer`, runtime-specific adapters | Per-run launch, readiness, cancellation and retirement. Chat, embeddings and generative OCR have different deadlines and stop conditions. |
| Model assets | `BundledAssets`, `VerifiedDownload`, `CatalogRepository` | Check length and digest against pinned metadata, keep partial files separate and publish complete assets atomically. |

## Lifecycle and UI

The six-digit PIN gate and the encrypted data key have distinct lifetimes. On backgrounding, the UI is covered and the current grant is invalidated. Only the duration preference persists. A foreground return before the elapsed-time deadline on an unlocked phone can issue a new grant once. Screen off, manual lock and process death require the PIN again. Native dialogs also carry `FLAG_SECURE` and are dismissed on lock. An already running foreground service has its own lifetime. See [security](SECURITY.md).

The local screens share correlation and cleanup through `PocketRpc.create`. An Android adapter sends `call(requestId, action, JSON.stringify(args))`. A reply resolves the corresponding promise. Duplicate, late and unknown replies are ignored. Timeouts release UI resources. A write can still finish on the native side, so a timeout must be reconciled against stored state before repeating a mutation. Permission callbacks recheck the open session and selected operation.

Studio reads run separately from controls. The library pages recordings before counting speakers. Progress updates retain cards, focus and scroll. Transcript text loads on demand and the visible window is bounded. Note edits stage incremental changes before their durable save. Back navigation closes the current surface first and releases the editor. A native adapter handles API 33 and newer, with a legacy path for Android 10–12.

## Speech and resumability

`SpeechService` owns notifications, wake lock, thermal and memory checks, the model lease, the encrypted file and the recognizer. `SpeechRecognizer` takes mono 16 kHz PCM and returns words with absolute millisecond timestamps. The Android-free `Transcription` loop borrows one buffer. Its four dependencies are audio reads, checkpoints, a cancellation guard and progress.

1. Silero receives 512-sample blocks. A fast and a slow peak envelope follow the recording. When the volume drops, the detector can boost its scratch buffer by at most 16×, with the boosted peak capped at 4% of full scale. Recognition, speaker grouping and playback keep the original signal. `SpeechRegions` converts its scores to ordered, padded sample ranges and commits up to 64 spans at once. A completed VAD pass is reused. Saved legacy engine markers require an explicit restart before mixing incompatible partial transcripts.
2. For speaker grouping, reuse bounded PCM windows. Commit the final turns and completion state together. Speaker labels are approximate group assignments.
3. Feed every stored region to `accept` in order, including completed regions, then call `finish`. The next region provides the midpoint of the intervening silence. One pair of pending offsets is sufficient.
4. Number each 192,000-sample core (12 seconds) from zero, including skipped parts. With at most 3 seconds left after a core, GigaAM can decode both in one call. Each core still has an independent completion marker. Grouping is determined by the region, so resuming a missing tail sees the same signal.
5. Decode with up to 320 ms beyond region edges and 640 ms on internal edges, clipped to the recording. At most 255,360 samples fit in the reusable buffer. Word midpoints choose the owning half-open interval. Outer bounds cannot cross the midpoint of a silence shared with another region.
6. Check the guard after inference. Commit the eligible words and the completion marker atomically, including empty output. Clear the borrowed samples on success or error. Recreate the loop for a retry.

Changing the VAD span order or the 12-second core would change the meaning of stored part IDs and needs a migration or an explicit clean restart. Widening model context can change text on pending parts. Completed text stays in place.

`WordSpeakers` keeps the half-open midpoint rule for point queries and overlapping Nemotron windows. For a CAM++ word whose midpoint falls just outside a confident, unanimous set of windows, it can borrow the adjacent word’s label when the word touches the outer boundary within 80 ms. A rejected window, disagreement, interior gap or different checkpoint prevents that correction.

## Local speech synthesis and voice profiles

`SpeechText` produces bounded phrases for the standalone reader, a recording summary or video takeaways. Original Markdown, links, display text and citation positions remain untouched. Android sends the optional profile and the request to the Pokka process over stdin. Text, microphone audio and profile values stay out of command arguments. The native worker picks the language per phrase, expands spoken forms including explicitly labeled digit strings and delegates tokenization to the pinned Pokka frontend. It streams framed 24 kHz mono samples back with the original phrase index. Pausing waits for a signal and cancellation can release a blocked pipe off the main thread.

After consent, `VoiceEnrollment` accepts a short microphone sample or an excerpt from an encrypted recording. The 16 kHz path resamples to the 24 kHz Mimi input. The worker rejects quiet or clipped samples. It checks the header, frame count and finite values of the PKV1 profile. Audition precedes explicit encrypted save. One saved profile can be replaced or deleted independently of its source recording.

## Scanner and OCR

Camera2 ownership, rotation, edge previews and shutter deadlines are serialized. The scanner bounds input size, transforms the page once and reads gallery metadata without loading every page. The normal CPU recognizer runs one tiny PP-OCRv6 detector and chooses between two bilingual recognition graphs. It starts with the mobile PP-OCRv5 recognizer, checks script evidence after region one and if needed after region five, and uses the wider Cyrillic PP-OCRv6 recognizer for the remaining regions of a Cyrillic page. Sparse pages stay on the first graph.

Both bilingual graphs share a verified alphabet. The sampler preserves the full quadrilateral, including for lines wider than 3,200 input columns. Reducing horizontal resolution can still lose characters. Detection components use scanline spans. Adjacent equal strides can share a batch, with at most four regions and a combined 1,280-column batch budget. Each recognizer calibrates separately on real 320-column lines. Keep batching only if the first four-line batch saves at least 5% per line against the best warmed single. If a batch fails, retry as single lines before publishing any row from that batch.

New documents start with the offline bilingual reader. English-only mode uses the same detector and an English PP-OCRv5 mobile recognizer with its own alphabet. Its engine skips the script switch and does not open either bilingual graph. A stored Surya selection is respected when available. The Play variant offers only the two local modes.

Optional Surya uses its own generation limits, layout parser and HTML allowlist. The public Play profile excludes it. PDF and workbook export stream their output, preserving edited text and rejecting conflicting table spans.

## Language models and evidence

CPU selection uses Linux capability masks and a portable ARMv8-A dispatcher. The launcher requires FP16 and DOTPROD for the middle tier. The highest tier also requires I8MM. The worker checks the parent lifetime. The generic profile remains available when acceleration is disabled or unsupported. The catalog uses credible device capacity, live headroom, the low-RAM flag and free storage. The startup estimate and live memory pressure checks have separate roles. See [device profiles](COMPATIBILITY.md).

The [chat planner](AGENT.md) validates a completed action before executing any enabled tool. [Web search](SEARCH.md) receives a bounded query. A local model can include pieces of personal context in that query. [Personal search](RAG.md) runs the embedder and chat model sequentially. The index retains a bounded set of semantic and lexical candidates, then discounts redundant excerpts. Final evidence has an exact tokenizer budget.

`LocalSummary` asks the model to select turn identifiers. `MeetingEvidence` reconstructs meeting quotes from the transcript, checks category and attribution cues in English and Russian and keeps owner and deadline separate. `MeetingNotes` assembles the linked points. A task can be missed if it is only implied. A valid quote can still be an unhelpful selection or contain an ASR error. Video summarization groups adjacent turns, shares repeated speaker labels inside a prompt and keeps the original positions of selected quotes.

`TranscriptHighlights` also works without a chat model. One pass accumulates word frequencies into a fixed table. A second pass keeps a bounded set of candidates across the timeline. A penalty for term overlap limits repetition. The cursors close before publication. `SummaryService` preserves the prior result if a refresh stops. Switching away from a paused job asks before discarding progress. `SpeechText` can read the saved result without inference by the chat model.

## Extension and verification

Keep the Android-specific service, database and permission boundaries explicit. A new runtime should implement the smallest matching contract and carry its own lifecycle and cancellation tests. Reusing the web screens on another OS still requires native storage, playback, background processing and transport adapters.

Run the [host comparisons](../tests/bench/README.md), the Android workflow and the [physical-device checks](RELEASE.md) for the relevant path. Compare cold and warm resource use with task outputs. Host throughput, Linux ARM benchmarks and emulator navigation answer different questions. Physical phone latency, battery use and thermal behavior remain hardware measurements.
