# Pocket Llama 0.17 mobile engineering review

[Install the hardware preview](RELEASE-NOTES-0.17.0.md) · [Model experiments](MOBILE-MODELS-0.17.md) · [All paired medians](MOBILE-BENCHMARKS-0.17.json) · [Reproduction](../tests/bench/README.md) · [Architecture](ARCHITECTURE.md)

## Scope and priorities

The starting point was [0.16.1 preview source](https://github.com/RadmirAmir/pocket-llama/tree/914af3392469da539f3d823266204ecdf5ce03f8). The preserved [0.13.4 release](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1) is the compatibility and recovery reference. The primary target is a Galaxy A with 8 GB. Smaller ARM64 phones must still be able to record, scan, open notes and use the reader without a chat model. The UI must survive a return from another app, a long import, an interrupted download and the loss of its process.

The initial inventory covered 581 tracked entries. The source review included the 140 Java files (9,238 lines), local HTML, JavaScript and styles, packaged Python entry points, manifest and resources, nine native files, 95 scripts, five tool files, nine workflow files and 99 test and fixture files. These are baseline counts. Some of the original lines held entire methods. Changes separated code by owner and failure mode. Each group has tests for the behavior it protects.

Machine-readable data such as vocabulary lists, signed catalogs, layouts of downloaded archives and model pins received structural or digest checks. Binary files, generated data and third-party implementations have a different assurance level. This review provides neither an independent security audit nor general proof of correctness for upstream engines.

## Where the work runs

| Boundary | What could go wrong | Change and check |
| --- | --- | --- |
| Activity and vault | A dialog, pending permission result or late bridge callback could outlive the unlocked view. | [SecureActivity](../app/src/main/java/dev/pocketllama/security/SecureActivity.java) protects each dialog window and dismisses it on lock. Permission callbacks recheck the current operation. Keyed storage opens on demand. The emulator covers process death, lock and a staged [migration](../app/src/main/java/dev/pocketllama/security/VaultMigration.java) failure. |
| Studio | Timer refreshes rebuilt lists, triggered hidden transcript work and reset focus. | [StudioJobs](../app/src/main/java/dev/pocketllama/voice/StudioJobs.java) separates read work from controls. Keep one active refresh, ignore stale replies, suspend idle work and request transcript pages only when needed. Handle keyboard and system Back in the active window. |
| Recording and playback | Stopping during startup, deleting during a job or seeking in pause could race other owners. | Serialize claim and deletion, commit final turns with status, reuse one decrypted window, release audio focus on exit and signal blocked playback on cancellation. Preserve encrypted PCM compatibility and checkpoint numbering. |
| Recognition and reader | Repeated arrays and overlapping work consumed memory. A short tail lost its left context. | [Transcription](../app/src/main/java/dev/pocketllama/voice/Transcription.java) batches adjacent audio in a bounded buffer. Each session owns its tensors. [VoiceProfiles](../app/src/main/java/dev/pocketllama/tts/VoiceProfiles.java) maintains one encrypted opt-in profile. The Rust reader writes bounded audio packets. |
| Scanner | A large connected component, a very long line or overlapping camera callbacks could exhaust memory or lose a page. | Serialize Camera2 lifetime. Limit raster size to 12 MP and 4,096 pixels per side. Transform the quadrilateral once. Limit detector component storage by scanline spans. [OcrBatchPolicy](../app/src/main/java/dev/pocketllama/photo/OcrBatchPolicy.java) bounds recognition batches. Verify rotation, order, English receipts and long lines. |
| Chat and summaries | Long events, repeated prompt measurements, late responses and a failed retry could disrupt the UI or replace useful data. | Bound [event reads](../app/src/main/java/dev/pocketllama/core/SseReader.java) before appending, update existing cards, batch exact token counts and retain the last usable summary until a successful replacement. Replay recording and video fixtures with citations. |
| Inference | An interrupted startup could leave a worker running or hold a model across tasks. | [PrivateModelServer](../app/src/main/java/dev/pocketllama/inference/PrivateModelServer.java) owns startup, readiness and shutdown on a worker. [ModelLease](../app/src/main/java/dev/pocketllama/voice/ModelLease.java) coordinates across processes. Exercise stop during generation followed by a new English request. |
| Search and retrieval | A noisy lexical result could bury a cross-language match. An invalid provider item could lose a full response. | Scan stored vectors once and retain a bounded candidate set. Verify [ranking](../app/src/main/java/dev/pocketllama/rag/RagRanker.java) on identical embeddings. Validate URLs and filter sources individually. A provider pause has its own status and cooldown. |
| Model imports and delivery | A cancelled replacement could remove a working model. Debug assets could enter an APK. | Parse [GGUF metadata](../app/src/main/java/dev/pocketllama/core/GgufReader.java) through a bounded window. Verify staged files before replacement. One [asset inventory](../scripts/app_assets.py) checks APK, install-time packs and native libraries. |

These choices follow Android guidance on [ownership and lifecycle](https://developer.android.com/topic/architecture/recommendations), [unresponsive main threads](https://developer.android.com/topic/performance/anrs/diagnose-and-fix-anrs), [SQLite projections and indexes](https://developer.android.com/topic/performance/sqlite-performance-best-practices), [audio focus](https://developer.android.com/media/optimize/audio-focus), [system Back](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture) and [accessibility](https://developer.android.com/guide/topics/ui/accessibility/apps). The app retains its existing Java, WebView, native and encrypted storage interfaces. This kept the testable file and worker contracts intact.

## Privacy and lifetime

The default PIN grace is 60 seconds after a normal background transition. The user can select immediate, 30 seconds, one minute or five minutes. Screen off, explicit lock and a fresh process require authentication. An ongoing permitted recording can continue in the background. No grace token persists across process death. A short grace period lets another person holding the unlocked device resume Pocket. Set it to immediate for sensitive work.

Only trusted application pages receive the native bridge. Treat imported content and model output as untrusted data. Keep [WebView bridges](https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges) out of arbitrary navigation, use [secure windows](https://developer.android.com/security/fraud-prevention/activities) for private content and keep cleartext model traffic on loopback. Internet search, URL imports and model downloads involve external services. The [search data flow](SEARCH.md) identifies what leaves the phone. Feedback requires a configured publisher endpoint and explicit review. It does not attach recordings or voice profiles.

The [ONNX Runtime Java session](https://onnxruntime.ai/docs/api/java/ai/onnxruntime/OrtSession.html) and its caller-provided outputs have separate lifetimes. One active run owns each reusable buffer until completion. Cancellation and closure must be ordered even when initiated from different threads. Tests cover changing shapes, the final partial block, repeated execution and restart. Buffers holding recording data are cleared where owned. Runtime, JVM and OS copies may outlive those buffers.

## Before and after

The [ARM64 comparison job](https://github.com/RadmirAmir/pocket-llama/actions/runs/51814004965/job/160185318693) ran native Linux on four Neoverse-N2 virtual CPUs. Each number below is a median of three fresh process medians, alternating the two source trees. The first column identifies the exact [probe](../tests/bench/mobile/). Values run from 0.16.1 to the 0.17 implementation. The CPU results do not predict foreground latency, heat or battery use on a Galaxy A.

| Workload | ms per operation | Allocated bytes on the calling Java thread |
| --- | ---: | ---: |
| `sse-4000` | 2.492 → 1.249 | 4,599,824 → 873,528 |
| `rag.rank4096` | 8.490 → 3.129 | 13,101,096 → 255,104 |
| `ocr-upload-6MiB` | 58.398 → 6.399 | 69,210,224 → 13,912 |
| `gigaam-input-12s` | 9.169 → 7.845 | 307,016 → 0 |
| `silero-step` | 0.193 → 0.153 | 6,432 → 544 |
| `pcm-read-2048-frames` | 33.953 → 30.300 | 10,961,416 → 2,434,360 |
| `ocr-38-rows` | 18.776 → 6.483 | 10,186,976 → 191,512 |
| `ocr-8-BATCH` | 414.129 → 410.311 | 8,278,304 → 157,352 |
| `tts-mixed-summary` | 4.311 → 2.705 | 3,552,568 → 776,552 |
| `pdf-4x90` | 22.306 → 9.011 | 31,644,432 → 2,649,208 |
| `xlsx-5000` | 6.982 → 3.567 | 9,861,200 → 406,704 |

The [full table](MOBILE-BENCHMARKS-0.17.json) includes all 35 paired Linux workloads and 38 Windows workloads. Windows used five fresh JVMs per side for each workload group. Some background experiments overlapped on the Windows machine, so use the Linux comparison for timing. Model weights, native buffers, other threads, storage and OS caches are outside the allocation counter. A zero in the GigaAM row describes the warmed feature loop. The OCR upload case measures request serialization. The TTS row measures text segmentation. The eight-line OCR case executes both networks and shows little timing change despite much lower Java allocation.

Costs also increased in a few places. The scaled raster uses another 20,528 bytes of scratch storage. The long-space Surya guard allocates 78,688 bytes versus 69,456. Faster workbook compression changed the Windows fixture from 23,026 to 23,189 bytes. The XML members remained identical. The harness also checked 5,000 generated HTML fragments and separate OCR fingerprints. Exact ordered fields on one bilingual form rose from 5 to 21 across 21 rotations. This repeats one form and is a regression test for geometry.

### Library and navigation

- In a Chromium fixture with 100 rows and 21 progress changes, the old page replaced 2,100 cards. The current page retains all of them, including keyboard focus and scroll position. The long-list check visits 2,051 entries.
- Opening a recording no longer requests hidden transcript pages. A synthetic first open fell from five bridge calls and 1,103 hidden transcript nodes to one snapshot and zero hidden transcript nodes. Jumping to citation 201 goes directly to its source. Traversing 1,007 turns retained at most 200. The [test](../scripts/test-transcript-ui.cjs) exercises both languages, stale replies and lock.
- On host SQLite 3.45.3, paging before speaker counting on 800 recordings and 100,000 turns changed the oldest-first median from 25.40 to 3.33 ms and mixed order from 10.69 to 3.70 ms. Newest-first was 3.27 to 3.31 ms. For 20 recordings it was 0.246 to 0.300 ms. The [replay](../tests/bench/voice_library_sql.py) uses an in-memory database. Android encryption and storage are separate tests.
- The [frontend job](https://github.com/RadmirAmir/pocket-llama/actions/runs/51815246139/job/160189301035) checks 36 navigation layouts per language through 200% scaling, 1,641 strings and status phrases, and reader, notes, chat, scanner, keyboard and bridge behavior. Browser focus checks and automated accessibility rules cannot establish usability with TalkBack on a physical phone.

### Native memory and CPU dispatch

The portable ARMv8-A worker is the fallback. An accelerated worker requires FP16 and DOTPROD, and the highest instruction set also requires I8MM. The dispatcher checks [kernel HWCAPs](https://docs.kernel.org/arch/arm64/elf_hwcaps.html) in accordance with [Android feature detection](https://developer.android.com/ndk/guides/cpu-features). The selection is independent of the vendor name. Turning acceleration off uses the portable path.

While [the pinned llama.cpp loader](https://github.com/ggml-org/llama.cpp/blob/1b70350c92563449576bcbbf552994b1d1ed847d/src/llama-model-loader.cpp#L1699-L1735) was synchronously copying quantized weights into its [CPU repack buffers](https://github.com/ggml-org/llama.cpp/blob/1b70350c92563449576bcbbf552994b1d1ed847d/ggml/src/ggml-cpu/repack.cpp#L5149-L5163), the original file pages remained resident too. [The pinned build patch](../scripts/apply-native-patches.py) now advises the kernel that it can drop the fully copied interior pages of that read-only shared mapping. The guard excludes ordinary mapped tensors, locked weights, validation and lazy loading. The [helper](../native/mapped_weights.h) rounds inward using the system page size. [Boundary tests](../tests/MappedWeightsTests.cpp) cover 4, 16 and 64 KiB and re-reading the file. See [Android memory advice](https://developer.android.com/topic/performance/memory/guide/page-advice) and [Linux madvise](https://man7.org/linux/man-pages/man2/madvise.2.html).

| Model and CPU path | Peak RSS, MiB | Warm file RSS, MiB | First visible text, ms |
| --- | ---: | ---: | ---: |
| 0.8B DOTPROD | 1,343 → 915 | 597 → 77 | 448 → 449 |
| 0.8B I8MM | 1,343 → 915 | 597 → 77 | 415 → 416 |
| 2B DOTPROD | 3,018 → 1,996 | 1,437 → 97 | 1,059 → 1,058 |
| 2B I8MM | 3,018 → 1,996 | 1,437 → 97 | 972 → 971 |

These are means of two trial summaries per configuration on the same Linux runner, before and after page advice. Each trial contained 20 prompts. All 160 corresponding answers and finish reasons matched **within** CPU path. Different CPU kernels can give different generations. The anonymous portion for 2B stayed near 1,582 MiB. The improvement is in mapped file RSS. File pages can already be reclaimable and may stay in the system cache. A drop in process RSS does not imply an identical increase in available RAM. We kept the catalog's conservative memory estimates.

The generic 2B run averaged 3,572 ms to first text and 13.75 generated tokens/s. The updated DOTPROD and I8MM runs averaged 19.54 and 18.52 tokens/s respectively. Disabling repacking altogether gave smaller peaks around 1,601 MiB and longer first-text times of 2,337 and 2,287 ms. These values exclude initial server startup. Native Linux provides a way to exercise the instructions independently of Android emulation.

## Verification boundaries

| Check | Evidence |
| --- | --- |
| API 29 x86_64 emulator | [Disposable Android 10 test package](https://github.com/RadmirAmir/pocket-llama/actions/runs/51815246139/job/160189300890) built from app sources. Real launcher, PIN, WebView, legacy Back, reopening chat and restoring a draft after process loss. |
| API 36 x86_64 emulator | [Installed preview](https://github.com/RadmirAmir/pocket-llama/actions/runs/51815246139/job/160189301062) with the isolated package identity. Return before and after one minute, process loss, permission and consent, camera rotation and two encrypted pages, notes, draft restoration, three chat reopens and Back. |
| Storage and runtime | [Android runtime tests](https://github.com/RadmirAmir/pocket-llama/actions/runs/51815246139/job/160189301082) cover Keystore, SQLCipher, interrupted migration, cold reopen, local search, video and the packaged process boundary. |
| Speech and scanner | [CPU probes](https://github.com/RadmirAmir/pocket-llama/actions/runs/51815246139/job/160189301129) exercise English and Russian GigaAM, Silero, CAM++, speaker JNI, OCR, Pokka, profile creation and deletion, AudioTrack and cancellation with emulator-compatible binaries. |
| Real local generation | [Android Qwen 0.8B](https://github.com/RadmirAmir/pocket-llama/actions/runs/51814004965/job/160185318841) ran Russian, cancelled an active request, generated in English, checked the meeting and released the model lock. The x86_64 test worker is separate from the APK's ARM64 binaries. |
| Host and network | [Host checks](https://github.com/RadmirAmir/pocket-llama/actions/runs/51815246139/job/160189301065) include deterministic fixtures and opt-in CI probes against public endpoints. Live provider availability can change. |

The [earlier workflow](https://github.com/RadmirAmir/pocket-llama/actions/runs/51814004965) had two failing jobs outside its successful ARM and LLM checks. The Android 10 automation connection died during a chat transition and a live news provider applied a rate limit. The UI test now uses one accessibility session on API 29. Provider cooldowns are honored without dropping required responses. [The next run](https://github.com/RadmirAmir/pocket-llama/actions/runs/51815246139) passed both checks. Its optional Linux ARM and Android LLM jobs were skipped. Publishing requires all eight jobs on the same commit.

The API 36 build reported 17 lint warnings and no errors. Nine warnings suggest the allocatable-space API. The current checks use conservative available space. Others cover SDK and plugin updates, the ARM64 target, JavaScript on local pages, version annotations, the launcher resource qualifier and a programmatically created view. None of these warnings was removed from the report. Review them again on the next target SDK change.

## Distribution and recovery

The hardware preview is `dev.pocketllama.preview.mobile17`, version code 44. It uses a disposable CI certificate and a separate vault. The package can coexist with previous versions. A future build signed differently cannot update the same installation. Preserve the installation containing irreplaceable material. Export what you need to keep before removing a preview.

The production application ID, existing keys and 0.13.4 recovery assets were preserved. Five reconstruction checks covered 0.13.2 through 0.14.1-nemotron.1. The reconstructed 0.13.4 APK is 662,343,420 bytes and matches SHA-256 `06a5b7af6b851b4dc68dd788af4ca47ae85374ac1f53ab856d92074ec3664374`. Keep [the frozen branch](https://github.com/RadmirAmir/pocket-llama/tree/stable/0.13.4-2026-10-25) and [source commit](https://github.com/RadmirAmir/pocket-llama/commit/4147f62200698d31207919173a6558f95af4941e). A source rollback does not authorize or guarantee a working downgrade of encrypted user data.

The separate Play build targets API 36. [bundletool](https://developer.android.com/tools/bundletool) produced install-time selections for ARM64 on API 29 ru-RU and API 36 en-US using a temporary test signer. [The split check](../scripts/test-play-delivery.py) verifies that the base, CPU split, speech and OCR packs collectively carry the required files. Speech assets total 537,160,297 bytes and OCR assets 22,353,418 bytes. Native checks covered 13 libraries, 189 video objects and two search objects, including [16 KiB alignment](https://developer.android.com/guide/practices/page-sizes). These are file checks. They cannot establish behavior on a physical 16 KiB device or the Play Console's compressed download calculation.

The unsigned AAB is an intermediate. [Production checks](../scripts/release-check.py) require current publisher inputs and a new [physical-device record](../distribution/device-validation.json). The empty acceptance list is intentional. Before store submission, verify [target level](https://support.google.com/googleplay/android-developer/answer/11926878), [size limits](https://support.google.com/googleplay/android-developer/answer/9859372), [data disclosures](https://support.google.com/googleplay/android-developer/answer/10787469), [AI content safeguards and reporting](https://support.google.com/googleplay/android-developer/answer/13985936) and the model [license inventory](LICENSING.md). Test the real publisher endpoint and handling process. No Play release was submitted.

### Device acceptance still needed

1. Install on an 8 GB Galaxy A and a lower-memory ARM64 device. Record model, Android build, SoC, ABI, page size, kernel and available memory, storage and actual CPU path. Include Snapdragon, MediaTek, Exynos and Tensor across the test set.
2. Use the same nonprivate fixtures with cold and warm starts. Capture first visible token, sustained token rate, speech time per audio minute, first audible playback, OCR time per page and peak PSS/RSS for each process. Repeat under memory pressure, including model switches and a cancelled download.
3. Record for 30 minutes with the screen off. Exercise Bluetooth, audio interruption, a second speaker and a quiet ending. Check battery, temperature, throttling, recording integrity and playback on return. Check camera rotation, blurred receipts, mixed-language text, the keyboard and TalkBack on the real display.
4. Verify the intended signing lineage on a disposable production-like installation with synthetic data. Test an upgrade and interrupted migration before any store rollout. Keep the stable installation intact throughout.
