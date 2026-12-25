# Pocket Llama 17.1 for Android

[Прямая загрузка ARM64](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/PocketLlama-0.17.1-preview.1-arm64.apk) · [Установка](GETTING-STARTED-RU.md) · [Агрегированные результаты](MOBILE-MEASUREMENTS-0.17.1.json) · [Как повторить тесты](../tests/bench/README.md#0171-reader-english-receipts-and-meetings)

**На Galaxy A с 8 ГБ** можно начать без загрузки языковой модели. После расшифровки откройте «Итоги» → «Ключевые реплики». Нажмите на номер цитаты, чтобы проверить её, или на «Слушать итоги», чтобы включить озвучку. Для чата и подробных конспектов подойдёт Qwen3.5 2B, если каталог рекомендует её при текущем объёме доступной памяти. При дефиците памяти выбирайте 0.8B. Наибольшая модель оставлена для ручного выбора. Для англоязычных чеков попробуйте «Только английский». Страницы с кириллицей лучше распознавать в режиме «Русский и английский».

**Сохраните старую установку с данными.** У 17.1 свой PIN, отдельное хранилище и тестовая подпись. После сворачивания экран открывается без повторного ввода PIN в течение минуты. Время можно поменять в настройках. Выключение экрана, ручная блокировка и новый процесс требуют PIN сразу.

В тестах цитаты сохранили исходный текст, но отбор пропускал важные реплики, особенно косвенно выраженные решения на английском. Проверяйте задачи, имена, сроки и суммы по оригиналу. Замеры на ПК и в эмуляторах нельзя использовать как прогноз скорости или нагрева телефона. Сборка предназначена для проверки на устройствах.

## What changed after 0.17.0

The [architecture review](MOBILE-REVIEW-0.17.md), [model comparison](MOBILE-MODELS-0.17.md) and [paired workloads](MOBILE-BENCHMARKS-0.17.json) document the changes from 0.16.1. They cover GigaAM v4 windowing, speaker tracking, OCR, the eight-model chat comparison, retrieval, streaming audio, the native CPU variants, UI and encrypted-file compatibility. The follow-up below uses [0.17.0](https://github.com/RadmirAmir/pocket-llama/tree/96d3fed1b7ae83c9ece45af2fe65bf8e5d9cd876) as its immediate reference.

### A promise is still a promise

A synthetic meeting exposed a problem. On the same nine Russian turns, Qwen3.5 2B wrote that someone had checked the lighting. The speaker had promised to check it by Thursday. In English the old overview described the poster and invitations as finished. Both outputs dropped the unresolved budget. All the links were valid. Checking only the link numbers had missed the error.

- [LocalSummary](../app/src/main/java/dev/pocketllama/voice/LocalSummary.java) now asks the model to rank turn numbers under a bounded JSON schema. [MeetingEvidence](../app/src/main/java/dev/pocketllama/voice/MeetingEvidence.java) and [MeetingNotes](../app/src/main/java/dev/pocketllama/voice/MeetingNotes.java) copy the source words and select a section. The model returns turn numbers. The app extracts text, names and deadlines from those turns. It filters common conditionals and truncated statements. This heuristic can still assign a speaker or date incorrectly. A later retraction in another turn can still be missed.
- [Key excerpts](../app/src/main/java/dev/pocketllama/voice/TranscriptHighlights.java) works without a GGUF. Two passes over the transcript bound the candidate set, spread selections across the conversation and penalize redundant lines. This draws on the relevance and diversity idea in [maximal marginal relevance](https://aclanthology.org/X98-1025/). Only a completed result replaces previous notes. The [host test](../tests/TranscriptHighlightsTests.java) includes 12,000 turns in a 32 MiB Java heap. Android has additional memory costs outside this test.
- A word just across a speaker boundary can use the adjacent confident speaker when the gap is at most 80 ms. In the two-speaker synthetic example this removed two artificial English turn breaks, reducing the transcript from 11 turns to the expected nine. The Russian transcript stayed at nine. This example cannot establish speaker accuracy in noisy or overlapping conversations.
- A task shows owner and due date separately. Playback reads the owner first, skips redundant metadata and preserves the quoted commitment. The three catalog sizes, each tested on identical RU and EN inputs, all kept the opening decision, three commitments and the unresolved budget at the right source numbers. The two recordings are a functional example. A very short recording may take almost as long to hear in summarized form.

### Citation fidelity and coverage

Windows x86-64 ran the real Java pipeline and llama.cpp with four CPU threads, 2,048 tokens and the same 2B Q5_K_M weights. Sources were [Veche-Bench](https://huggingface.co/datasets/artem-tish/veche-bench/tree/a0ab08d6887b64995d076b475a87310953a51138) in Russian and the [AMI and generated English subsets](https://huggingface.co/datasets/Jvachier/meeting-notes-extractive-v1/tree/74d1a4c0e6594e6f53db4b5c878d15ffdfdbed44) of Meeting Notes Extractive v1. The [protocol and attribution](../tests/bench/README.md#meeting-data) explain sampling, evidence alignment and exclusions. These are diagnostic samples. The first results informed the design. This makes the results useful for diagnosis and limits generalization to new meetings.

The short comparison covers 66 groups of 20 turns, 1,320 turns in total. Each cell below counts distinct annotated turns in the relevant section, then anywhere in the result. The visible sections cap tasks at five and decisions at three. Some reference labels mark context or acknowledgements. Russian annotations cover assignments only.

| Evidence in the short groups | 0.17.0 with 2B | 17.1 with 2B | 17.1 key excerpts |
|---|---:|---:|---:|
| RU tasks, 49 labels | 8 / 18 | 9 / 13 | 9 / 23 |
| EN synthetic tasks, 98 labels | 29 / 43 | 13 / 29 | 11 / 33 |
| EN synthetic decisions, 72 labels | 16 / 30 | 0 / 16 | 0 / 21 |
| AMI tasks, 20 labels | 2 / 7 | 0 / 4 | 0 / 8 |
| AMI decisions, 31 labels | 3 / 16 | 0 / 8 | 0 / 9 |

**The largest regression is omitted English decisions.** Neither 17.1 mode filed a decision on these English windows. The rule that requires direct support excludes implicit agreements. Empty sections mean that the app did not establish a decision. Check the source before concluding that nobody made one.

The earlier generator quoted 26 of 304 bullets verbatim under the normalized substring check. It was allowed to paraphrase. A good paraphrase can fail this check. With 17.1, 247/247 model-selected and 252/252 quick bullets matched. The number of labeled distractors cited under tasks or decisions fell from six to zero. These tests say nothing about transcription errors, missed context, correct assignment or whether the selected quotation was useful.

After a short affirmative reply from a different speaker, key excerpts can now include one more source quote in the overview. The extra quote cannot replace an existing selection or promote a proposal to a decision. In the 30 short synthetic English windows this brought the number of annotated decision turns linked anywhere from 14 to 21. In the AMI windows it stayed at nine.

The [larger diagnostic comparison](../tests/bench/README.md#following-a-reply-in-key-excerpts) used 2,921 complete groups of 20 English turns. It influenced the choice of cues. On the synthetic test partition, decision evidence linked anywhere increased from 218 to 394 of 1,356, with 231 additional bullets. The number of marked distractors cited anywhere rose from 24 to 28. On the AMI test partition the same change added nine bullets and left decision evidence unchanged at 90 of 210. Real conversations remain harder to interpret.

In 19 complete meetings with 2,975 turns, overlapping the short set, all 131 quick quotes matched the source. The capped output retained 17 of 106 aligned Russian task turns, 14 of 97 synthetic English task turns and none of the seven AMI task turns across all sections. It included eight of 84 synthetic English decision turns and one of six AMI decision turns. Use the original transcript to check omissions.

### A smaller Russian meeting model

I also tested [vdovich/Qwen3.5-0.8B-russian-summary](https://huggingface.co/vdovich/Qwen3.5-0.8B-russian-summary/tree/1b76b50c8e894a4ebe28d60fe75b1c26a9fe2e94). The author supplies MLX weights. [The conversion](../tests/bench/prepare_ru_meeting.py) verifies six pinned files, restores the tensor names, convolution shapes and normalization offsets and prepares the model for llama.cpp. The Q5_K_M file was 577,998,368 bytes versus 646,093,920 for the regular 0.8B. Both passed the app's Java GGUF metadata and model-kind checks on the host. Neither reading metadata nor generating text on a PC certifies Android performance.

In the 16 Russian windows, each 0.8B candidate put nine of the 49 labeled turns under tasks. Across all sections, the specialist retained 28, the catalog model 13 and the model-free mode 23. On the nine complete meetings, with 106 aligned turns, the respective counts were 18, 11 and 17 across all sections, and 12, 10 and 12 under tasks. Short-window gains did not carry over at the same scale.

The specialist met only 3 of 60 strict checks on the separate [RU and EN general chat prompts](../tests/bench/chat-tasks.json), versus 29 for the regular 0.8B. There were 20 tasks with three seeds. Those checks include exact formatting. Both benchmarks use Pocket's own instructions and templates. The author's evaluation uses different prompts for summaries and tasks. The specialist remains a host experiment. It adds no download to the catalog or APK.

Two other candidates received a model-card review only. [Meeting Notes EN 21M](https://huggingface.co/Jvachier/meeting-notes-en-21m/tree/8c0461f49f49d13efbd23d7f656fdc9d75579948) targets English and carries CC BY-NC-SA terms. [Unfold Insights XLM-R](https://huggingface.co/unfold-labs/unfold-insights-xlmr-fren/tree/4b94e9e5c6ac024fb83c77fe7f6d4cb7c1f9c1b0) targets French and English. Neither fills the need for both Russian and English in one mobile download.

### Scans and receipts

The included bilingual reader is ready offline. A previous explicit scanner choice is respected. The new [English PP-OCRv5 mobile reader](https://huggingface.co/PaddlePaddle/en_PP-OCRv5_mobile_rec_onnx/tree/3fafbc3b5dcf93dd72add9f48368be8a3a2cd33b) shares the detector and uses its own alphabet. It adds 7,848,423 bytes of model data and a 1,416-byte alphabet before packaging. Its recognition path loads the requested reader only. The separate Surya option is limited to the community channel and requires the upstream terms.

| [SROIE](https://huggingface.co/datasets/jsdnrs/ICDAR2019-SROIE/tree/bffe40c26759f3376ec2b3ae9031dbba54cd587c) | 0.16.1 | Bilingual reader | English only |
|---|---:|---:|---:|
| Token F1, 37 development receipts | 81.664% | 80.951% | 83.980% |
| Token F1, 324 held receipts | 82.975% | 82.334% | 84.550% |
| Exact total somewhere in the held text | 319 | 314 | 316 |
| Token F1, all 361 | 82.842% | 82.193% | 84.493% |

English-only recognition improved F1 by 2.216 percentage points on the held receipts relative to the bilingual mode. The older 0.16.1 reader still found three more totals. This tests presence in the OCR text. A number elsewhere on the receipt can match. The app does not validate a payment amount. Cyrillic pages still need bilingual recognition. The [previous held Russian evaluation](MOBILE-MODELS-0.17.md) reduced character errors from 10.19% to 4.81% on 115 pages.

### Local speech synthesis

[RUNorm](https://github.com/Den4ikAI/runorm) and the English [WeText](https://github.com/pengzhendong/wetext) were tested on the host. The [earlier measurements](MOBILE-MODELS-0.17.md#runorm-and-english-alternatives) cover 18,395 numeric examples. Pocket keeps its [bounded RU and EN reading rules](../native/spoken/) in the Pokka worker, with no separate Python runtime or normalization-model download. The app changes only the text prepared for playback.

On the same text-only comparison, this revision changed no Russian matches and lost one English exact match on each shard. A code read digit by digit can differ from a reference reading as a single number. On the separate held set of dates and amounts, both stock voices and synthetic profiles produced byte-identical PCM in all 80 pairs.

Pokka can collapse repeated syllables. The new code path preserves leading zeros, recognizes explicit labels and phone grouping, and separates long identical runs using pairs. The test uses Pokka Mini Q8 for synthesis and GigaAM v4 to read back the digits.

| Complete digit sequences recovered | 0.17.0 | 17.1 |
|---|---:|---:|
| Development, stock voices | 23/32 | 31/32 |
| Holdout, stock voices | 27/32 | 32/32 |
| Holdout, two synthetic profiles | 28/32 | 32/32 |
| Repeats, stock voices | 32/32 | 31/32 |
| Repeats, two synthetic profiles | 32/32 | 32/32 |
| Combined, including development | 142/160 | 158/160 |

The repeats influenced tuning. One English reading of 46666 came back as “for 6666” and counted as wrong. A round trip measures two systems together. It cannot replace a listener, certify voice similarity or guarantee the digits. The [example runner](../tests/bench/spoken.py) uses only synthetic speech.

### RUNorm and an English counterpart with the actual reader

The [paired frontend test](../tests/bench/README.md#0171-reader-english-receipts-and-meetings) held both Pokka Mini Q8 voices, the worker, text and GigaAM v4 decoder fixed. In the second pass RUNorm 2.0.4 prepared the Russian text and WeText 0.2.1 prepared the English text before the same worker. Both ran on the host. The results below count complete normalized matches or, for codes, the full digit sequence. There were 176 pairs of audio clips.

| Material | Pocket RU | With RUNorm | Pocket EN | With WeText |
|---|---:|---:|---:|---:|
| Dates and amounts, development | 24/24 | 24/24 | 14/16 | 10/16 |
| Dates and amounts, held | 22/24 | 22/24 | 16/16 | 12/16 |
| Codes, development | 16/16 | 16/16 | 15/16 | 15/16 |
| Codes, held | 16/16 | 16/16 | 16/16 | 16/16 |
| Repeated digits | 16/16 | 14/16 | 15/16 | 16/16 |

WeText recovered one extra repeated code. Equivalent ways of saying a date or currency amount can fail the exact test, for example “March eighteenth” and “the eighteenth of March”. The English drop on dates and amounts does not establish that the amount or date changed. With RUNorm the decoder returned an extra seven in one repeated sequence in each voice. This check cannot isolate a pronunciation error from a recognition error.

The extra frontends do not justify their installation and memory costs for this workload. These results apply to this combination of versions, speech engine, voices and prompts. They leave names, accents and general prose open for further evaluation.

## Delivery boundaries

The preview is `dev.pocketllama.preview.mobile171`, version code 45, Android 10+ on ARM64. Keep any earlier app with private data installed. The preview has a separate certificate and encrypted vault. [0.13.4](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1) and its [frozen source](https://github.com/RadmirAmir/pocket-llama/tree/stable/0.13.4-2026-10-25) remain available.

The host measurements predate a portability fix to word boundaries. The same Cyrillic decision was detected on Java 17 and missed on Java 21. The final build checks for Unicode letters, marks and digits following a cue explicitly. Both runtimes now pass the decision and task checks. The ARM64 job also runs the summary suite on Java 21.

The [first full app pass](https://github.com/RadmirAmir/pocket-llama/actions/runs/51847348233) tested an earlier 17.1 candidate before the extra overview quote. It included API 29 cold reopen, the signed preview on API 36, bilingual inference, the camera, PIN grace and restart behavior. The [Play check](../scripts/test-play-delivery.py) exercises bundletool device selection. Android emulators, split selection and ELF alignment checks cannot substitute for an installation on a physical 16 KiB device.

The [hardware checklist](RELEASE.md#acceptance-before-production) and [read-only memory sampler](RELEASE.md#measuring-an-android-session) cover the next physical test. No real Galaxy A latency, battery, sustained thermal or low-memory result is claimed. Windows timings varied with concurrent runs. Host process RSS, Java heap limits and Android PSS describe different quantities. The Play channel still needs publisher data, signing, on-device acceptance and store validation.
