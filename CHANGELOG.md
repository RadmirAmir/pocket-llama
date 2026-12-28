# Changelog

## 4.1.3 · Multilingual transcription and model downloads · build 50

- Choose TinyASR for saved recordings, imported audio and video. Download 18 optional language packs covering 37 languages. Keep GigaAM v4 as the default for English and Russian.
- Use **Settings → Models** to manage speech packs, chat models, OCR and embeddings. Pause and resume individual downloads. Import a compatible GGUF or retrieve a missing language pack from the transcription form.
- Allow automatic speaker detection and recognition to run in parallel for longer files when the phone has enough resources. Continue interrupted work with the original recognizer and language.
- Offer separate Community and Play APKs for manual installation. Community keeps its existing package ID and live speaker labels. Play adds a fallback provider for web search, link import and optional content reports.
- [Release notes, download checks and upgrade guidance](docs/RELEASE-NOTES-4.1.3.md).

## 4.1.0 · Live transcription and local voices · build 47

- Upgrade the GitHub 4.0 edition in place with its established package and certificate.
- Stream GigaAM v4 and FASTDIAR Medium alongside encrypted recording. Keep the full-context recognition and speaker-labeling path for reprocessing.
- Add ZONOS3-Mini streaming audio and voice enrollment, retaining older Pokka profiles.
- Offer OpenOCRv2 and OvisOCR3 as verified opt-in scanner downloads and two new text models in the catalog. Add power-aware CPU limits and a selectable Vulkan runtime.
- See [release notes](docs/RELEASE-NOTES-4.1.0.md) and [Windows CPU measurements](docs/LOCAL-INFERENCE-RU.md).

## 4.0.0 · Pocket Llama for Android · build 46

- Ship the GitHub edition as `dev.pocketllama.community` with a dedicated signing identity. Earlier installations keep their encrypted data. There is no automatic transfer.
- Record and transcribe English and Russian with GigaAM v4. Pick source-linked excerpts from recordings and videos without adding a chat model. Check tasks, speakers and deadlines in detailed summaries.
- Read text and summaries aloud with Pokka Mini, including local voice profiles made with consent. Choose a PIN delay when switching apps.
- Scan mixed pages with PaddleOCR, select English-only receipts and choose a chat model based on available memory. The app code and inference assets carry forward the 0.17.1 changes [measured here](docs/MOBILE-UPDATE-0.17.1.md).
- Verify the rebuilt APK against its public signature, test installation and reinstall with a saved PIN, then publish exactly those bytes. [Release notes](docs/RELEASE-NOTES-4.0.0.md).

## 0.17.0 preview 1 · Android ARM64

- Install as Pocket Llama 17 in a separate vault. Keep [0.13.4](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1) and its signing path available for recovery.
- Use GigaAM v4 for both languages. Recover quiet turns after a louder voice, handle short tails in context and preserve the 12-second checkpoint IDs.
- Use PP-OCRv6 tiny detection and two bilingual readers. Keep long lines on the page, order tilted text, rotate new camera captures correctly and bound page and workbook allocations.
- Speak dates, codes, prices and measurements locally. Use the reader or listen to saved recorder and video summaries with a stock voice or an encrypted personal profile.
- Check device memory, free storage and current pressure before suggesting a model. Add a DOTPROD path alongside portable and I8MM CPU workers.
- Reduce repeated prompt text and model calls for video takeaways. Improve cross-language retrieval, avoid rescanning inactive library rows and limit the visible transcript.
- Protect dialogs on lock, preserve drafts through system Back, isolate interrupted downloads and bound optional network requests. Respect provider rate limits.
- Exercise the API 29 and 36 UI, install-time Play splits, native ARM64 models, encrypted data compatibility and offline speech probes. [Review](docs/MOBILE-REVIEW-0.17.md) · [Model results](docs/MOBILE-MODELS-0.17.md) · [Release notes](docs/RELEASE-NOTES-0.17.0.md)

## 0.16.1 preview · personal voice

- Create a voice from a five-second microphone sample or a 3–5 second segment of an encrypted local recording.
- Listen to the exact recording range and nudge the start in one-second steps. Keep speech options legible at large text sizes.
- Preview a new sentence before replacing the saved profile. Store the accepted profile encrypted and support removal from the reader.
- Speak both Russian and English with the saved voice in the standalone reader and in video and recording summaries.
- Install as Pocket Voice+ alongside earlier builds. [Setup and limitations](docs/RELEASE-NOTES-0.16.1.md)

## 0.16.0 preview · local speech synthesis

- Open Read aloud in Recordings or listen directly to a completed video or recorder summary.
- Stream Pokka Mini Q8 to Android at 24 kHz. Choose Russian or English, two voices per language and 0.8× to 1.5× playback. Automatic language selection runs per fragment.
- Keep generated audio in memory and stop playback on backgrounding, lock and headphone removal.
- Install as Pocket Voice alongside existing encrypted vaults. See [installation notes](docs/RELEASE-NOTES-0.16.0.md).

## 0.15.0 preview — bilingual offline speech and mobile inference

- Use one GigaAM v4 INT8 recognizer for both languages. Keep completed transcripts intact and require confirmation before restarting an incomplete transcript from a different model.
- Batch compatible PaddleOCR lines and reuse the same detector, recognizer and scratch buffer across document pages.
- Ship both ARM CPU profiles with hardware detection and a bounded startup fallback.
- Offer immediate, 30-second, one-minute and five-minute PIN prompts after backgrounding. Resume chat controls without restoring internet permission.
- Isolate the test install as Pocket Preview. See [installation and data safety](docs/RELEASE-NOTES-0.15.0.md).

## 0.13.3 — substantive video summaries and direct source navigation

- Require concrete video claims rather than topic labels such as «Фрагмент про…». Repair malformed content once within the existing inference budget and reject persistent placeholders.
- Keep up to five distinct key points, preserve amounts/dates/qualifications, and omit empty video sections. Keep the existing meeting-summary checkpoints.
- Deduplicate source references in generated and previously saved summaries. Source taps open the actual transcript turn directly, retaining its page through refreshes.
- Add Regenerate below saved summaries so old output can be rebuilt from the transcript with the new video prompt/cache version.
- Preserve the complete dev.pocketllama app and original signing identity; version code 36.

## 0.13.2 — background search and native agent turns

- Remove the search WebView, browser-session/CAPTCHA handoff and browser-page fallback. Use embedded SearXNG RSS/public API requests entirely in the background.
- Continue native action/result turns after tool execution: read evidence, refine or switch tools, then answer. Cap the mobile loop at three tool calls, five decisions, 1,024 planning input tokens and 96 output tokens.
- Fit at most six deduplicated passages, prioritizing web evidence for current facts. Explicit personal-source scope excludes Internet actions.
- Preserve the original prompt when no tool runs; do not claim web success from local-only evidence or mislabel required-web failure as context overflow.
- Extend real Android acceptance to public news/general HTTPS and absence of extra search windows. Keep the complete main app, original certificate and existing features; version code 35.

## 0.13.1 — mobile agent and on-device browser search

- Require a lookup for explicit web and current-news requests when the tool is enabled; preserve the topic for short search follow-ups and respect offline/private-source scope.
- Bound planning to 1,024 input tokens, 96 output tokens, two tool calls and three decisions including repair. Read prior evidence before refinement, suppress duplicate calls and avoid another model generation for hard search failures without sources.
- Read dated news through the real embedded SearXNG RSS pipeline. Mark headlines separately from full article text and fall back to browser search when feeds fail.
- Use a visible real Android WebView for general searches, with its normal networking/session and manual CAPTCHA handoff. Cancel on stop, consent revocation and vault lock.
- Verify live Russian/English news, actual Android CPython/TLS and WebView behavior. Preserve the main app package, original update certificate, all 14 native libraries and bundled speech/OCR/video features; version code 34.

## 0.12.0 — built-in SearXNG web search

- Connect Web search in Chat tools, with a native confirmation explaining that the current question and your public IP reach Internet search engines.
- Run the real SearXNG engine inside Pocket using the bundled Android Python runtime. No external SearXNG server, account or companion app is needed.
- Show Internet citations, source snippets and partial-provider failures. Keep chat history, attachments and personal-knowledge passages out of outgoing queries.
- Support Web search together with the existing encrypted personal-knowledge tool. Search starts off for a new chat and stops when cancelled, disconnected or locked.
- Ship the complete community update with the existing package and signing identity, version code 32, GigaAM, Moonshine and PaddleOCR. Preserve notes, recordings, scans, chats, optional Surya and RAG.

## 0.11.0-rc.3 — title-only notes in personal knowledge

- Include notes containing only a title in the signed community APK, with version code 31 for in-place upgrades from RC.2 and earlier community releases.
- Verify the RAG reader directly from the signed APK DEX in Android acceptance, alongside SQLCipher retrieval and existing notes/video checks.

## 0.11.0 — personal knowledge for local chat

- Explicitly connect Personal knowledge in Chat tools to search all active notes, edited audio/video transcripts, summaries and saved OCR.
- Optional pinned EmbeddingGemma 300M Q8_0 download with resume, integrity verification and model terms. Hybrid semantic/FTS5 search, encrypted incremental index and resumable embedding checkpoints.
- Source citations open notes, document pages and transcript timestamps. The chat model's tokenizer bounds evidence to its context.
- Embedded MCP JSON-RPC tool; disabled by default and disconnected for a new conversation. CPU embedding runs separately from the chat model to limit memory.

## 0.10.2 — copy audio transcripts

- Copy the complete audio transcript directly from its tab, including edited text, speaker names and timestamps.
- Copying includes unloaded pages and ignores the search filter. RU/EN labels and sensitive Android clipboard handling are preserved.

## 0.10.1 — single-line navigation labels

- Keep the five bottom-navigation captions on one line in RU/EN.
- Let longer labels such as «Настройки» use more space, remove excess button padding and retain full-size touch targets.
- Use a compact caption size on the narrowest screens. No data or model changes.

## 0.10.0 — encrypted notes and local search

- New Notes entry in the main navigation, with titles, text previews and recent edits.
- Native autosave with ordered draft snapshots, background/back flush and visible save/retry status.
- Literal title/body search, Russian case and е/ё handling, bounded result snippets and pagination.
- Pinning, plain-text checklists, searchable trash, restore and confirmed permanent deletion.
- Separate SQLCipher notes database under the existing vault key, PIN and secure local WebView origin; no model, account or network needed.
- RU/EN interface; user text is preserved verbatim. Added draft race tests, bilingual UI coverage and native persistence/search/encryption checks.

## 0.9.3 — restore video import in the community APK

- Fixed the missing `video/runtime-id.txt` in the 0.9.2 community APK. The generated runtime inventory now includes the marker and production launcher, alongside Python, yt-dlp and native executables.
- Validate every required video file and checksum in source, staging and the finished APK/AAB. An incomplete clean-build export now fails before signing.
- Test the loader using assets extracted from the signed APK. Android regression coverage includes native yt-dlp/QuickJS, encrypted download, audio decoding and preservation of older recordings.
- Show a translated update instruction when an installed video bundle is incomplete.
- Keep package ID, signing identity and data format. Existing interrupted imports can be resumed with “Retry import”.

## 0.9.2 — remove the separate Surya line detector

- Removed the CC BY-NC-SA line detector, its model/configuration, runtime class, conversion dependencies and download paths from every current distribution channel.
- Kept main Surya OCR 2 text, page layout, reading order and table recognition; optional table-grid refinement uses the same VLM. PaddleOCR remains bundled.
- Removed the precise-line overlay and offer table refinement only on pages containing tables, in EN/RU.
- Reclaim only the retired detector’s known private cache files on update. Preserve documents, manual corrections and downloaded Surya VLM/projector files.
- Keep the community package/update certificate and increment versionCode to 25. Main Surya license terms still apply.

## 0.9.1 — Surya returns to the free community edition

- Restored Surya OCR 2 text, layout, reading order, tables and optional precise line geometry in community.
- Bundled the existing pinned ONNX detector under CC BY-NC-SA 4.0 with attribution, modification notice and conversion source.
- Kept the APK compact: VLM/projector download once from the author (1.47 GB), with resume and SHA-256 checks.
- Added complete local model terms and an explicit acceptance action before setup, in EN/RU. Declining does not start a download.
- Preserved the community package and update certificate; installs over 0.9.0. No changes to vault format or inference engines.
- Kept the additional commercial-redistribution approval flags false and Play Surya disabled by default.

## 0.9.0 — English and Russian, fully local

- Persistent EN/RU setting across recorder, scanner, chat, PIN screens, dialogs and notifications.
- English ASR uses bundled Moonshine Streaming Medium with word timings; Russian ASR keeps GigaAM v3. Shared VAD and speaker grouping stay local.
- A transcript records its speech language. Resuming keeps its original engine; explicit re-recognition can use the newly selected language. Legacy transcripts migrate as Russian without changing their text.
- New chat instructions and generated summaries follow the selected interface language. Saved user content is preserved.
- Native Moonshine 0.1.5 and full ONNX Runtime 1.23.2 are pinned and checksum-verified. Both speech models are bundled in APKs / install-time speech packs for Play.
- English product screenshots and EN/RU user documentation.


## 0.8.0 — distribution preview

- Signed catalog of three pinned Qwen 3.5 GGUF files with device-memory recommendations.
- Foreground model downloads with pause/resume, restart recovery, bounded HTTP ranges, SHA-256 verification and atomic installation.
- CPU and bounded context defaults applied when selecting a catalog model; custom GGUF import retained.
- Separate personal, community and Google Play delivery profiles; install-time speech/OCR AI packs for Play.
- Built-in Surya package preparation without network in the personal update; verified existing models reused.
- Public profiles exclude restricted Surya models unless redistribution permissions are documented.
- Reviewed, editable, user-initiated answer reporting with a publisher-configured HTTPS endpoint.
- API 36 build configuration, source-only export, external signing and automated build/test workflow.

Physical-device and Play internal-track acceptance remain release prerequisites. See `docs/VALIDATION-0.8.0.md`.
