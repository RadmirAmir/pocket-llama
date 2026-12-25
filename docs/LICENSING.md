# Distribution licenses

Pocket's own code is Apache-2.0. Preserve all third-party notices. This document records packaging decisions; it does not grant rights to model weights.

| Component | Declared license / treatment |
| --- | --- |
| [Pokka Mini](https://github.com/bgub/pokka/tree/13eb32dabc2c258e466e2f7f9c36a4fe9d13f4f0) and [Q8 bundle](https://huggingface.co/bgub/pokka/tree/b446ce463298e0b45565b8885c6ab5d74b5e141e/pokka-mini-q8) | Apache-2.0. Includes Kyutai Mimi and preset attributions under CC BY 4.0 and CC0. Keep dictionary credits and [the voice notices](../notices/Pokka.txt). Four stock RU/US English voices and the Mimi reference encoder are included. Voice samples and custom profiles are never bundled. |
| llama.cpp and ONNX Runtime | MIT; sources and pinned versions are in the lock files and build scripts |
| [GigaAM v4](https://huggingface.co/ai-sage/GigaAM-v4) and [ONNX export](https://huggingface.co/ai-babai/gigaam-v4-onnx/tree/d39e2a200f596315acef7003d246b65a73e9a327) | MIT. Preserve attribution and the model and conversion notices. See `speech-models.lock.json`. |
| Moonshine Voice 0.1.5 and English Streaming Medium | MIT. Historical packages only. The locks and notices remain available for reconstruction. |
| Silero VAD | MIT; preserve the bundled notice |
| CAM++ / 3D-Speaker | Retains its upstream notice; the exact conversion is pinned in `speech-models.lock.json` |
| Nemotron 3 Diarization Q8 | OpenMDW-1.1, with the complete agreement and NVIDIA origin notice in `notices/Nemotron-3-Diarization.txt`; model bytes/revision pinned in `diarization.lock.json` |
| NeMo-Speech.cpp diarization runtime | Apache-2.0 with derived MIT portions; the upstream license/notice inventory and ggml license are bundled in `notices/NeMo-Speech.txt` and `notices/NeMo-ggml.txt` |
| [PP-OCRv6 tiny detection](https://huggingface.co/PaddlePaddle/PP-OCRv6_tiny_det_onnx), [PP-OCRv5 mobile English recognition](https://huggingface.co/PaddlePaddle/en_PP-OCRv5_mobile_rec_onnx/tree/3fafbc3b5dcf93dd72add9f48368be8a3a2cd33b), [PP-OCRv5 mobile Cyrillic recognition](https://huggingface.co/PaddlePaddle/cyrillic_PP-OCRv5_mobile_rec_onnx), [PP-OCRv6 small Cyrillic recognition](https://huggingface.co/metrika-labs/PP-OCRv6_small_rec_cyrillic_onnx), OpenCV | Apache-2.0. Retain the [PaddleOCR](../notices/PaddleOCR.txt), OpenCV and [Metrika Labs and vladlinv](../notices/Metrika-Labs-OCR.txt) notices. The [OCR lock](../ocr-models.lock.json) pins all three recognizers and their shared detector. The English-only mode uses the matching English alphabet. |
| [SearXNG](../notices/SearXNG.txt) and the adapted search worker | AGPL-3.0-or-later. Retain the license and corresponding source for the shipped version. See [search](SEARCH.md). |
| SQLCipher, AndroidX, Kotlin, jsoup | Retain the notices and source links in `notices/` |
| Video runtime | Mixed upstream licenses, including the GPL-3.0 notice supplied by the runtime project. Preserve source links, build recipes and modifications; distribution review must cover corresponding-source obligations. Pocket does not relicense this runtime. |
| Surya OCR 2 weights | Modified AI Pubs OpenRAIL-M; optional direct upstream download in free community, after displaying and accepting the full terms |

The 0.17.1 community preview is a free personal assistant with no ads, payments or hosted OCR service. The separate Surya `line_detector0` model, its ONNX conversion, runtime, export dependencies and line-overlay UI have been removed. New APKs neither bundle nor download that model. On upgrade, only its known private cache files are removed; existing documents, OCR results and Surya VLM/projector files are preserved. Earlier releases retain their original notices and conditions.

Surya's complete pinned license is in `notices/Surya-weights.txt`. It includes restrictions on competing products, organization revenue/funding thresholds with personal/research exceptions, and wording applying ShareAlike to output. Personal use does not waive every clause. Moving its download to a separate button does not remove any terms. Before setup, the app displays the full model license and requires an explicit acceptance action. Refusing does not download models. See `notices/Surya-community.txt` for the exact scope and sources. This records our packaging decision; it is not a claim of special permission or a blanket clearance for third-party commercial use.

`distribution/release.json` enables the compact, free-personal-use community profile. The Surya VLM/projector stay out of the APK and are downloaded unchanged from the pinned author revision, with size/SHA-256 verification and resume support. Table-grid refinement uses this same VLM; PaddleOCR keeps its own Apache-2.0 detection stage.

The `suryaRedistribution` approval flag remains false. It is only for separately documented additional rights, such as a broader licensed public/Play build; no permission document has been fabricated. Play keeps Surya disabled by default. The personal package must not be uploaded as the public app. Removing the separate line detector does not remove the main Surya model's license conditions.

The speech sources and conversion notices are listed in [GigaAM](../notices/GigaAM.txt) and [Pokka](../notices/Pokka.txt). Preserve the [Moonshine license](../notices/MOONSHINE.txt) and historical pins for earlier packages. Also retain the [Surya license](https://huggingface.co/datalab-to/surya-ocr-2-gguf/blob/main/LICENSE), [video runtime](https://github.com/yausername/youtubedl-android/tree/0.18.1) and [yt-dlp sources](https://github.com/yt-dlp/yt-dlp/tree/2026.08.19).

The [benchmark datasets and candidates](MOBILE-MODELS-0.17.md) and [additional meeting datasets and weights](../tests/bench/README.md#meeting-data) have their own terms. Neither the optional comparison weights nor the external test corpora belong in a release archive. The reader uses Pocket's own numeric expansion code and the pinned Pokka normalizer. It has no dependency on ruNorm, WeText or their runtime assets.

The release profile and the in-app license list must agree about what is actually bundled. Catalog LLM files are not included in the APK/AAB and retain their Apache-2.0 notices and pinned source links.

## Optional EmbeddingGemma search model

The personal-knowledge tool downloads the pinned Unsloth EmbeddingGemma 300M Q8_0 GGUF directly after model-term acceptance. It is not bundled or Apache-licensed. The applicable Gemma Terms of Use, prohibited-use policy and required notice are included under `notices/Gemma*.txt` and staged into every distribution. Pocket code remains Apache-2.0. See [RAG setup and architecture](RAG.md).
