# Choosing local Russian and English models for Pocket Llama 0.17

[Installation](RELEASE-NOTES-0.17.0.md) · [Hardware and memory policy](COMPATIBILITY.md) · [Tests and commands](../tests/bench/README.md) · [CPU and Android checks](MOBILE-REVIEW-0.17.md) · [Model licenses](LICENSING.md)

## What to use

| Task | Selection | Reason |
| --- | --- | --- |
| Chat and summaries on an 8 GB Galaxy A | Qwen3.5 2B Q5_K_M if recommended | Better short factual answers than the smallest catalog entry. The 4B file is nearly twice the size. |
| Less memory or storage | Qwen3.5 0.8B Q5_K_M when eligible | Fastest catalog entry in the CPU tests. Use citations and verify facts. Core recording, notes, speech synthesis, transcription and scanner work independently of this model. |
| Bilingual transcription | GigaAM v4 CTC E2E INT8 with Silero VAD | The revised windows reduce word errors without a second language model. |
| Scanning | PP-OCRv6 tiny detection, PP-OCRv5 mobile and PP-OCRv6 small bilingual recognition | Strong improvement on damaged Russian print. A small decline on English receipts remains. |
| Speech synthesis and voice profiles | Pokka Mini Q8 plus local text rules | Reads numbers, dates, measurements and codes without an additional language runtime or network request. |
| Optional private search | EmbeddingGemma 300M Q8_0 | Strongest cross-language retrieval in the local comparison. |
| Optional advanced document reading | Surya on demand | Keep the larger vision model and its separate terms out of the default preview. |

Measurements below describe the named inputs and hosts. No physical Galaxy A was attached. Host latency, emulator timing and model card results have different meanings. Sizes use decimal MB for downloads and binary MiB for memory. All benchmark audio, documents and embeddings stayed out of the source tree.

## Chat and summaries

Eight [pinned GGUF files](../tests/bench/chat-candidates.json) ran on one Windows x86-64 CPU host through the [same llama.cpp revision](https://github.com/ggml-org/llama.cpp/tree/1b70350c92563449576bcbbf552994b1d1ed847d). Four threads, 2,048 context tokens, batch 256, microbatch 64, 96 output tokens and seeds 42–44 produced 480 replies. Each seed repeats the same [20 short tasks](../tests/bench/chat-tasks.json). Correctness is a deterministic, strict fixture check. RU and EN each have 30 attempts per model. The counts after the languages split the 60 attempts into 48 information-extraction and 12 calculation attempts. Times and process RSS are medians of the three trial summaries.

| Host model | MB | RU / EN | Extract + calculate | First text ms | Tokens/s | Peak MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| [Qwen3.5 0.8B Q5_K_M](https://huggingface.co/bartowski/Qwen_Qwen3.5-0.8B-GGUF) | 646 | 12 / 17 | 29 + 0 = 29 | 578 | 40.8 | 766 |
| [Qwen3.5 2B Q5_K_M](https://huggingface.co/bartowski/Qwen_Qwen3.5-2B-GGUF) | 1568 | 19 / 21 | 40 + 0 = 40 | 1241 | 20.7 | 1604 |
| [Qwen3.5 4B Q4_K_M](https://huggingface.co/bartowski/Qwen_Qwen3.5-4B-GGUF) | 3013 | 23 / 23 | 42 + 4 = 46 | 2696 | 9.7 | 4298 |
| [Qwen3.5 0.8B Q4_K_M](https://huggingface.co/bartowski/Qwen_Qwen3.5-0.8B-GGUF) | 580 | 12 / 17 | 29 + 0 = 29 | 443 | 43.0 | 861 |
| [Qwen3.5 2B Q4_K_M](https://huggingface.co/bartowski/Qwen_Qwen3.5-2B-GGUF) | 1396 | 22 / 21 | 43 + 0 = 43 | 1015 | 21.6 | 1926 |
| [Qwen3 0.6B Q8_0](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF) | 639 | 15 / 18 | 33 + 0 = 33 | 656 | 47.2 | 904 |
| [Gemma 4 E2B QAT Q4_0](https://huggingface.co/google/gemma-4-E2B-it-qat-q4_0-gguf) | 3350 | 23 / 22 | 41 + 4 = 45 | 1354 | 21.8 | 2512 |
| [MiniCPM5 2B Q4_K_M](https://huggingface.co/openbmb/MiniCPM5-2B-GGUF) | 1561 | 19 / 17 | 36 + 0 = 36 | 1281 | 19.3 | 2415 |

The small sample favors tightly constrained answers. All 480 requests finished, but six candidates passed zero of the twelve calculation checks. Do not treat summary figures or financial arithmetic as authoritative. The 2B Q4 candidate is worth a controlled phone trial. It saved about 172 MB of storage and scored three more answers than 2B Q5, while the host process peaked about 322 MiB higher. Gemma 4 E2B was competitive but requires a 3.35 GB file. This experiment does not justify replacing the signed [model catalog](../distribution/model-catalog.json) or distributing other vendors' model files.

The 8 GB target uses a capacity check plus live headroom and storage. With the smallest 512 MiB reserve the recommendation needs at least 3,312 MiB currently available for 2B and 2,012 MiB for 0.8B. A larger Android low-memory threshold increases these figures. Low-RAM devices avoid the 2B recommendation. Manual 4B selection retains a 10 GiB capacity floor. The [Android memory fields](https://developer.android.com/reference/android/app/ActivityManager.MemoryInfo) distinguish advertised and kernel memory. The app caps the difference and does not count virtual RAM. See the [ARM64 dispatch and memory comparison](MOBILE-REVIEW-0.17.md#native-memory-and-cpu-dispatch) for a separate model-loading experiment.

### Summaries that can be checked against the transcript

The local pipeline budgets tokens over contiguous attributed speech, shares a repeated speaker label inside a video prompt group and keeps original positions. Meeting decisions, owners and deadlines must be supported by their cited turns. Cancellation leaves the last successful summary available.

The three catalog variants, Qwen3.5 2B Q4, Gemma 4 E2B and MiniCPM5 2B ran through real generation on a Russian and an English meeting and two 84-turn video fixtures. A forced short generation exercised recovery. These are synthetic tasks with known facts and citation checks. They do not measure general meeting quality.

For the [varied Russian video](../tests/fixtures/video-summary-varied-84.json) compare [before](https://github.com/RadmirAmir/pocket-llama/commit/b81fcf51a81d488db7f11c1c6bcff89328d03e28) and [after](https://github.com/RadmirAmir/pocket-llama/commit/0dfbac0e1da00d36b9e07015e0d1505887720db8). Three alternating Windows CPU trials per model used four threads, context 2,048 and batches 128/32. Median elapsed time covers summary processing. It excludes URL import and audio decoding.

| Model | Generations | Seconds | Cited topics out of 6 |
| --- | ---: | ---: | ---: |
| 0.8B Q5 | 3 → 1 | 17.04 → 10.99 | 6 → 6 |
| 2B Q5 | 3 → 1 | 32.36 → 22.60 | 5 → 6 |
| 4B Q4 | 3 → 1 | 74.47 → 51.60 | 5 → 6 |

This particular video now fits one prompt. Longer material still splits and may need several passes. Repeated seeds and common inputs are correlated. The app exposes the source text so the user can verify an omission or incorrect interpretation.

## Speech recognition

The application uses [GigaAM v4](https://huggingface.co/ai-sage/GigaAM-v4) through the [CTC E2E ONNX export](https://huggingface.co/ai-babai/gigaam-v4-onnx/tree/d39e2a200f596315acef7003d246b65a73e9a327/ctc-e2e), [Silero VAD](https://github.com/snakers4/silero-vad) and the [shared pins](../speech-models.lock.json). This comparison holds the INT8 graph, tokens and recordings fixed. It changes what reaches the recognizer. Short final intervals up to three seconds can share the preceding inference. Each original 12-second core still commits independently. The bounds preserve adjacent context and limit padding at the outside of a speech region. One reusable input is at most 255,360 floats. The gain adjustment for quiet turns touches only the 512-sample VAD scratch buffer. Neither the stored recording nor the PCM supplied to GigaAM or speaker identification is amplified.

[The original pipeline](https://github.com/RadmirAmir/pocket-llama/commit/1e0b434a32b0e78bb3521bdfed2fdbcc0112094e) and [the revised pipeline](https://github.com/RadmirAmir/pocket-llama/commit/e006fb1bb83dae523ebf34457d281cdf01cf03a6) ran on 4.27 hours of public Google FLEURS audio. The host code uses [the application classes](../tests/bench/mobile/FleursProbe.java) for speech detection, windowing, features and recognition. The [scorer](../tests/bench/fleurs.py) applies Unicode NFKC, case folding, ё to е and normalized internal apostrophes. Word error rate (WER) is the total word edit count divided by the reference word count. Numbers and abbreviations may have multiple correct spoken forms.

| All clips | Clips | Words | Errors | WER % | Better / worse clips | Paired change, 95% interval in percentage points |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Russian | 775 | 15,105 | 829 → 690 | 5.49 → 4.57 | 149 / 39 | -1.14 to -0.70 |
| English | 647 | 14,469 | 1,474 → 1,032 | 10.19 → 7.13 | 326 / 24 | -3.38 to -2.74 |

The all-clips view includes development examples. Decoder calls changed from 999 to 887 for Russian and 755 to 703 for English. This counts calls and does not measure total phone time. Use the following subsets to assess generalization.

| Subset | Clips | Words | Errors | WER % | Better / worse | Paired change, 95% interval |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| RU held | 516 | 10,001 | 548 → 459 | 5.48 → 4.59 | 99 / 27 | -1.15 to -0.62 |
| EN held | 431 | 9,654 | 977 → 690 | 10.12 → 7.15 | 209 / 16 | -3.37 to -2.58 |
| RU unseen text | 293 | 5,708 | 330 → 286 | 5.78 → 5.01 | 52 / 13 | -1.09 to -0.46 |
| EN unseen text | 298 | 6,696 | 670 → 482 | 10.01 → 7.20 | 145 / 11 | -3.26 to -2.35 |
| RU triples | 162 | 8,963 | 467 → 373 | 5.21 → 4.16 | 73 / 13 | -1.33 to -0.77 |
| EN triples | 139 | 9,139 | 1,373 → 713 | 15.02 → 7.80 | 121 / 3 | -8.90 to -5.60 |

Every third clip starting at index zero was for development. The other clips form the held subset. Unseen text also removes normalized sentences shared with development. Each triple joins three eligible complete held clips, each at most 19 seconds, with 80 ms of additional silence. A triple counts as one input. This synthetic test isolates changes in speaker level. Natural conversations need separate evaluation. The intervals resample paired inputs 10,000 times. They describe sampling spread on these fixtures. Repeated speakers or phrases can reduce independence.

The last VAD level change has a cost. With the new windowing already in place, Russian single-clip errors rose from 686 to 690, English held steady at 1,032. On triples the corresponding changes were 374 to 373 and 1,146 to 713. This motivated keeping the level change. In a separate clean/noisy comparison we mixed every sixth clip starting at index one with street or bus backgrounds at 10 dB full-clip RMS SNR. On 129 RU and 108 EN clips, noisy error counts changed from 119 to 118 and 219 to 218. Clean counts were 112 to 114 and 197 to 197. Across 46.5 minutes of standalone background, both settings produced one segment with three words. These recordings can contain real voices. This is insufficient evidence of improved noise suppression or a false-positive rate.

### Smaller ASR weights

I compared the [three ONNX variants](https://huggingface.co/ai-babai/gigaam-v4-onnx/tree/b383b237364db47ff2e0682cde51be5396c97b7b/ctc-e2e) with the current app's Java worker on 259 RU and 216 EN development clips. All three used the same VAD, vocabulary and boundaries. The published INT8 file has the same digest as the application pin. The [fixture](../tests/bench/fleurs.py) checks each candidate independently and supplies it in a disposable model folder. Reference lengths are 5,104 and 4,815 words respectively.

| CTC E2E | Bytes | Russian errors (WER) | English errors (WER) | Host median real-time factor RU / EN |
| --- | ---: | ---: | ---: | ---: |
| INT4 | 151,972,923 | 233 (4.57%) | 387 (8.04%) | 0.0919 / 0.0873 |
| INT8 | 242,080,937 | 231 (4.53%) | 342 (7.10%) | 0.0632 / 0.0552 |
| FP16 | 487,691,905 | 230 (4.51%) | 340 (7.06%) | 0.0894 / 0.0692 |

INT4 saved about 90 MB and added 45 English and two Russian errors. FP16 saved three word edits in total and added about 246 MB. INT8 remains the mobile default. The real-time factor divides elapsed VAD and decoding time by audio duration, excluding ASR loading. These are exploratory single passes on a shared Windows machine with a system pause and some concurrent OCR work. They are not controlled throughput or battery estimates for ARM.

The [exporter's CTC and transducer comparison](https://github.com/ai-babai/gigaam-onnx/blob/main/benchmarks/README.md) is useful context. Its hardware and clips differ. A streaming RNNT or another vendor's recognizer would also need compatible timestamps, checkpoint recovery and real Android latency checks.

**Data credits.** Google FLEURS, CC BY 4.0, [RU and EN test archives packaged by istupakov](https://huggingface.co/datasets/istupakov/onnx-asr-benchmarks/tree/a4b70608005214db589e104bb813c181dc42bc5a/datasets/fleurs). Jon Barker, Ricard Marxer, Emmanuel Vincent and Shinji Watanabe (2015), *The third CHiME Speech Separation and Recognition Challenge: Dataset, task and baselines*, IEEE ASRU, 504–511. The same authors (2026), [CHiME-3 Multichannel Background Noise Recordings](https://doi.org/10.5281/zenodo.23571515), CC BY 4.0. The [noise probe](../tests/bench/fleurs_noise.py) mixes mono excerpts locally.

## Reading text and cloning a voice

The [Pokka demo](https://huggingface.co/spaces/bgub/pokka-tts) suggested the experience. The app executes the pinned [Rust core](https://github.com/bgub/pokka/tree/13eb32dabc2c258e466e2f7f9c36a4fe9d13f4f0) and [Pokka Mini Q8](https://huggingface.co/bgub/pokka/tree/b446ce463298e0b45565b8885c6ab5d74b5e141e/pokka-mini-q8) locally. The standalone reader and saved recorder and video summaries share the same path. A personal profile needs explicit consent and a clean 3–5 second sample. The application supports one encrypted profile at a time. Deleting it and deleting an original recording are separate actions. No personal recordings were used for these checks.

### RUNorm and English alternatives

[RUNorm](https://github.com/Den4ikAI/runorm/tree/7a24870e9eb44ea4dc6086a5ba982a3f50d1f66d) helps with Russian inflection and context. I tested version 2.0.4 on the host with [RUNorm v2](https://huggingface.co/RUNorm/RUNorm_v2/tree/12f17da48fec30637e66dcee96ef1f40bb76d2a6) and [RuModernBERT-small](https://huggingface.co/deepvk/RuModernBERT-small/tree/06d09cc59b2c4f61cb84e398e96e17aeead5b8b8). One cold CPU initialization of the Python stack took 12.5 s and reached roughly 978 MiB for the process. That includes the host runtime and dependencies. An optimized Android implementation could differ. For English I tested [WeText](https://github.com/pengzhendong/wetext) 0.2.1 in text-normalization mode. [WeTextProcessing](https://github.com/wenet-e2e/WeTextProcessing) is another useful reference for finite-state text processing.

Pocket's own [Russian and English rules](../native/spoken/) work on a playback copy. They expand supported numbers, dates, years, quantities, codes with leading zeros and common abbreviations. English also uses Pokka's built-in frontend. The input splitter limits requests to 250 characters. These rules add no Python dependency or additional model download. Some ambiguous or unsupported forms stay unchanged.

The [text-only probe](../tests/bench/spoken_forms.py) used the first 100,007 Russian and 100,002 English lines per shard in the [Google text normalization archive](https://www.kaggle.com/datasets/richardwilliamsproat/text-normalization-for-english-russian-and-polish) v1, CC BY-SA 4.0. Credit Richard Sproat and Navdeep Jaitly, [RNN Approaches to Text Normalization](https://arxiv.org/abs/1611.00068). The labels are automatic Kestrel renderings of Wikipedia text. We selected digit-bearing instances of ten numeric classes, with an adjacent plain word on either side if available. Exact lexical equality ignores case and most punctuation. It can reject a valid alternative reading. Shard 91 was for development. Shard 99 was kept separate.

| Language and shard | Cases | Pokka alone | Pokka with Pocket rules | Standalone RUNorm RU or WeText EN |
| --- | ---: | ---: | ---: | ---: |
| RU 91 | 4,733 | 0 | 3,671 | 2,989 |
| RU 99 | 4,790 | 0 | 3,738 (78.0%) | 2,963 (61.9%) |
| EN 91 | 4,570 | 3,417 | 4,178 | 3,358 |
| EN 99 | 4,302 | 3,236 | 3,917 (91.1%) | 3,188 (74.1%) |

The zero in the Russian column describes matching **fully spelled-out numeric text at this stage**. It cannot tell us whether the speech model could pronounce a digit. External engines ran on their own, before any Pokka processing. On shard 99, Pocket still left digits in 121 RU and 33 EN cases. RUNorm and WeText left digits in four and two. In Russian, 80 of the 121 were telephone forms. The English rules improved 682 cases over Pokka and regressed one. Dates make up 2,832 of the 4,302 English examples. These are domain-specific results. The external tools cover cases that the current reader misses.

### What the speech model actually produced

The [speech probe](../tests/bench/spoken.py) synthesized each set of 20 short RU/EN phrases in two voices, then transcribed the audio with the bundled GigaAM model. It checks the entire normalized utterance and retains meaningful numeric separators. Exploratory references were corrected after inspecting the recognizer's text formatting. The separate [holdout list](../tests/bench/spoken-holdout.json) includes dates, times, amounts, codes and units.

| Windows CPU | Earlier exact matches | Current exact matches |
| --- | ---: | ---: |
| Exploratory, two built-in voices | 21/40 | 38/40 |
| Held phrases, two built-in voices | 25/40 | 38/40 |
| Held phrases, two synthetic personal profiles | 25/40 | 36/40 |

The two remaining stock misses on Windows both transcribed “1,5 литра” as “1,5 л”. A transcription check cannot attribute errors uniquely to speech synthesis. On [Linux ARM64](https://github.com/RadmirAmir/pocket-llama/actions/runs/51814004965/job/160185318693), stock voices changed from 24/40 to 37/40 and synthetic profiles from 22/40 to 36/40. With the current synthetic profiles on Windows, CAM++ favored the source over the other voice in all 40 cases. Median cosine scores were 0.599 versus 0.272. This two-voice preference measures neither human similarity ratings nor speaker authentication. Human listening tests in noise and with regional accents remain open.

## Document recognition

The [app route](../app/src/main/java/dev/pocketllama/photo/OcrEngine.java) uses [PP-OCRv6 tiny detection](https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_det_onnx) and two readers sharing one verified alphabet. The [PaddlePaddle Cyrillic PP-OCRv5 mobile reader](https://huggingface.co/PaddlePaddle/cyrillic_PP-OCRv5_mobile_rec_onnx) starts every page and handles sparse pages. On pages with six or more regions the engine checks after the first region and, if needed, after five. At least three Cyrillic characters and a Cyrillic count at least half the Latin count select [Metrika Labs' PP-OCRv6 small Cyrillic reader](https://huggingface.co/metrika-labs/PP-OCRv6_small_rec_cyrillic_onnx) for the remaining regions. Both support Latin and Cyrillic. Each region is recognized once. The switch points are independent of the device's batch calibration.

The detector, readers and alphabet total 22,352,805 bytes versus 12,715,808 previously, excluding manifests. The new long-line path fits the complete quadrilateral inside the 3,200-column limit. A previous width failure could reject a whole page. Short Cyrillic lines can use extra horizontal samples. The [candidate list](../tests/bench/ocr-candidates.json) includes smaller and larger recognizers, multiple detectors and English-specific variants. A dedicated English reader did better on a small receipt sample but cannot serve the same mixed-script role. The tested profile uses two lazy bilingual readers.

### Printed text

The [host pipeline](../tests/bench/ocr.py) preserves case and punctuation, normalizes Unicode to NFC and collapses whitespace. Character error rate (CER) is total edit distance divided by reference characters. Digit CER compares the ordered digit strings separately. These checks include detection and reading order. A rejected page counts as a full deletion. Android camera output, focus, exposure, cropping and JPEG decode can change the result.

| Synthetic print | Pages | Characters | Character edits | Pages with exact digits |
| --- | ---: | ---: | ---: | ---: |
| Short bilingual samples | 24 | 2,720 | 15 → 1 | 22 → 24 |
| Separate receipts and notes | 32 | 9,952 | 100 → 25 | 30 → 32 |
| Perspective and JPEG distortion | 32 | 7,552 | 61 → 27 | 28 → 28 |
| Total | 88 | 20,224 | 176 → 53 | 80 → 84 |

These generated pages helped select the configuration. The totals exclude cursive and separate Android fixtures. No handwriting accuracy claim follows from this test.

[Metrika Labs and vladlinv, ru-ocr-benchmark-hard](https://huggingface.co/datasets/metrika-labs/ru-ocr-benchmark-hard/tree/35c69fc442c92fd9d208e74ac679b8989cea2751), Apache 2.0, contains 29 Russian source documents with five variants each. Development used source IDs 1, 6, 11, 16, 21 and 51. The [probe](../tests/bench/ocr_hard.py) keeps variants of a source together. Compared with [the previous route](https://github.com/RadmirAmir/pocket-llama/tree/07842ca8dc7c343d75aa72b53477d067dda87e11), the [new route](https://github.com/RadmirAmir/pocket-llama/tree/a267279bd015202113acc31b26df1644cc9006f5) had the following results.

| Pages | Characters | Edits | CER | Digit edits | Digit CER |
| --- | ---: | ---: | ---: | ---: | ---: |
| All 145 | 381,670 | 64,202 → 17,112 | 16.82% → 4.48% | 2,195 → 1,042 of 19,580 | 11.21% → 5.32% |
| Held 115 | 300,105 | 30,585 → 14,427 | 10.19% → 4.81% | 1,649 → 917 of 15,410 | 10.70% → 5.95% |

All six previous page rejections occurred in development. On those 30 development pages the width fix alone changed 33,617 edits to 6,482. Adding the other changes produced 2,685 edits. On the held subset both paths returned every page. There were fewer edits on 106 variants, a tie on two and more on seven. Pooling all five variants per source, all 23 held sources improved. A paired bootstrap with 20,000 resamples of **source documents** gave a 95% CER change interval of −7.59 to −3.43 percentage points. The interval applies only to this corpus.

### English receipts

[Huang et al., ICDAR 2019 SROIE, converted by jsdnrs](https://huggingface.co/datasets/jsdnrs/ICDAR2019-SROIE/tree/bffe40c26759f3376ec2b3ae9031dbba54cd587c), CC BY 4.0. The [receipt scorer](../tests/bench/ocr_receipts.py) compares uppercase token multisets per receipt, counts duplicates and reports micro F1. Punctuation matters. It separately checks whether the annotated price appears anywhere as an exact signed decimal. That does not identify which field contains the total. Every tenth receipt starting at zero went into development.

On all 361 receipts, token F1 fell from 82.842% to 82.193%. Exact total presence fell from 354 to 349 receipts. On the 324 held receipts F1 went from 82.975% to 82.334% and total presence from 319 to 314. Both readers returned results on every receipt. The final application path reproduced the candidate's counts on the complete test set.

Several crop heights, expansion ratios, widths and second-pass confidence cutoffs were evaluated on the 37 development receipts. No inexpensive retry established a clear bilingual gain. Always verify important totals, amounts and IDs. This trade-off is a reason to keep a future English receipt path separate from ordinary multilingual scanning.

## Private search

We compared [EmbeddingGemma](https://huggingface.co/google/embeddinggemma-300m), [multilingual E5 small](https://huggingface.co/intfloat/multilingual-e5-small) and [Granite 97M multilingual r2](https://huggingface.co/blog/ibm-granite/granite-embedding-multilingual-r2) using the [application pin](../rag-model.lock.json) and [comparison pins](../tests/bench/embedding-candidates.json). All models use their own prefixes and pooling. The current [ranker](../app/src/main/java/dev/pocketllama/rag/RagRanker.java) bounds the influence of lexical matches on cosine scores and retains a stable top 40. The [old ranker](https://github.com/RadmirAmir/pocket-llama/blob/0df3da1236dc5fadd06b012361e15831198edeeb/app/src/main/java/dev/pocketllama/rag/RagRanker.java) and new ranker were replayed on identical embeddings and FTS5 matches within each candidate.

On 64 synthetic queries over 32 sources, EmbeddingGemma top-one retrieval went from 41 to 61. Cross-language hits went from 12 to 29 of 32. A separate set of 48 queries over 24 documents went from 37 to 47. Top-three hits across both sets rose from 95 to 112 of 112. Three repeated runs per set check stability. Repetitions do not create more independent questions.

The external [XQuAD probe](../tests/bench/xquad.py) uses aligned Russian and English questions from [Artetxe et al., Google DeepMind XQuAD](https://github.com/google-deepmind/xquad/tree/7d30520c717524000f0d9d2f9c10a069acd9d285), CC BY-SA 4.0. It measures whether a returned chunk belongs to the correct source paragraph. Each of 1,190 question IDs is used in four language directions, giving 4,760 related searches. English has 252 chunks and Russian 388. Query timing is the host measurement recorded by the embedding probe.

| Model | File MB | Query ms | Earlier first | Current first | Current top three |
| --- | ---: | ---: | ---: | ---: | ---: |
| EmbeddingGemma Q8_0 | 329 | 74.58 | 4,065 | 4,461 | 4,692 |
| E5 small Q8_0 | 132 | 34.95 | 3,802 | 4,137 | 4,551 |
| Granite 97M r2 Q8_0 | 115 | 34.60 | 3,668 | 3,934 | 4,436 |

EmbeddingGemma first hits by query → document language were EN → EN 1,140, RU → EN 1,097, EN → RU 1,105 and RU → RU 1,119. The lighter E5 variant could suit a future low-memory index. It needs a separate 384-dimensional index and a migration or rebuild policy. Existing encrypted 768-dimensional vectors retain their current model identity. Answer generation requires a separate evaluation.

## Optional document and search weights

Verified 1,799,964,608 bytes across EmbeddingGemma and the two Surya files. The Surya model and vision projector passed 28 host assertions including full-page and cropped table checks. This verifies the integration with synthetic content. It does not establish a phone latency budget, handwriting accuracy or release rights for a paid product. [Surya terms](../notices/Surya-weights.txt) and [Gemma terms](https://ai.google.dev/gemma/terms) remain separate. The comparison weights and external test corpora are absent from the APK and source export.
