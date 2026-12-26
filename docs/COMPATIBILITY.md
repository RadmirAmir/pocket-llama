# Devices and model choice for Pocket Llama 4.1

[← Pocket](../README.md) · [User guide](GETTING-STARTED.md) · [Русский ↓](#русский)

## Platform support

Pocket requires **Android 10 or newer (API 29+) with a 64-bit ARM installation**. A 64-bit chip running a 32-bit OS cannot load the app. The CPU worker has a portable ARMv8-A path. Compatible chips may use FP16 with DOTPROD or FP16 with DOTPROD and I8MM. Linux must report every required CPU feature. Turn off CPU acceleration in advanced settings to use the portable path.

Snapdragon, MediaTek, Exynos and Google Tensor are targets. No dedicated NPU is required. The [earlier review](MOBILE-REVIEW-0.17.md) covers API 29 and API 36 emulator checks and native Linux ARM64 tests. The [local inference benchmarks](LOCAL-INFERENCE-BENCHMARKS.json) ran on a Windows PC. Speed, battery use and heat still need measurement on physical Android phones. There are no public 32-bit, x86, desktop or iOS packages.

The [4.1.0 GitHub release](RELEASE-NOTES-4.1.0.md) updates the official GitHub version of 4.0 in place. Keep the existing installation to preserve your PIN and encrypted vault. [Other installations](GETTING-STARTED.md#updates-and-existing-installations) may use a different package or signature.

## Choose a chat model

On an **8 GB Galaxy A**, try **2B** if the app recommends it. Drop to **0.8B** during heavy multitasking or when a smaller download matters. The catalog also offers Qwen 4B, LFM3 1.7B and the text version of Gemma 4 E2B for manual selection. Review the [model terms](LICENSING.md) before commercial use, especially for LFM3.

| [Signed catalog](../distribution/model-catalog.json) | File size | Minimum device RAM | Working RAM estimate | Minimum available for a suggestion¹ |
| --- | ---: | ---: | ---: | ---: |
| Qwen 3.5 0.8B · Q5_K_M | 646,093,920 bytes | 4 GiB | 1,500 MiB | 2,012 MiB |
| Qwen 3.5 2B · Q5_K_M | 1,568,476,256 bytes | 6 GiB | 2,800 MiB | 3,312 MiB |
| Qwen 3.5 4B · Q4_K_M | 3,013,027,808 bytes | 10 GiB | 4,800 MiB | Manual only |
| LFM3 1.7B · QAD Q4_0 | 1,049,615,680 bytes | 6 GiB | 3,136 MiB | Manual only |
| Gemma 4 E2B · QAT Q4_0 | 3,349,516,256 bytes | 8 GiB | 5,376 MiB | Manual only |

¹ Context starts at 2,048 tokens. [Catalog policy](../app/src/main/java/dev/pocketllama/models/ModelCatalog.java) keeps the larger of 512 MiB and Android’s low-memory threshold free. The last column assumes 512 MiB. These estimates guide selection. Live startup and pressure checks can still decline or stop a workload.

* For device class, Android 14+ may report an advertised capacity above kernel RAM. The catalog accepts the difference only up to the smaller of 1 GiB and one quarter of kernel RAM. Older devices and inconsistent reports use kernel RAM. Virtual RAM and swap do not qualify.
* The kernel total must cover the working estimate. Available memory comes from a bounded MemAvailable reading or Android’s availMem. A current Android low-memory warning suppresses suggestions. On a device marked low-RAM, only the fast tier can be suggested.
* A suggestion also requires a compatible app version and enough space for the missing bytes plus a reserve. A suggestion never starts a download. An imported GGUF has its own architecture, context cost and license.
* Some 4 GB phones fall below the first threshold after hardware reservations. They can still use the bundled tools when the corresponding runtime checks pass. [Host measurements and limitations](MOBILE-MODELS-0.17.md).

## Storage and languages

The **2.04 GB APK** is the download size. Android needs space for the app itself and for setup. Pocket prepares private copies of the speech and scanner models on first use. [ZONOS3-Mini](ZONOS.md) alone can use about **1.16 GB** of additional space. Allow for the downloaded APK, any optional models, recordings and scans. The chat catalog checks for the remaining download size plus 256 MiB of free storage.

| Feature | Included or optional | Scope |
| --- | --- | --- |
| [Live transcription](STREAMING-ASR.md) | Bundled GigaAM v4 and FASTDIAR Medium | English and Russian with automatic speaker detection. Live processing needs at least 1.5 GiB of available RAM to start. Under pressure, encrypted audio keeps recording for later transcription. |
| Saved audio | Bundled GigaAM v4, Nemotron and CAM++ | Nemotron automatically detects speakers. Select CAM++ to set a limit. Speaker labels are approximate. |
| [Read aloud](ZONOS.md) | Bundled ZONOS3-Mini and Pokka Mini | English and Russian. Auto may use Pokka for standard voices on constrained devices. Each personal profile requires its original engine. |
| Page text | Bundled PaddleOCR | Select Russian and English or English only. Check amounts and noisy or handwritten text. |
| [More OCR modes](OCR-UPDATE.md) | Optional OpenOCRv2 (39 MB) and OvisOCR3 (735 MB) | Choose OpenOCRv2 for multilingual text or OvisOCR3 for page layout and tables. Both work offline after setup. |
| Table-grid refinement | Optional Surya OCR 2, about 1.47 GB | Personal use under [separate terms](LICENSING.md) where available. |
| Key excerpts | Bundled transcript selector | Recording and video quotes with source links, no GGUF required. |
| Chat and model-assisted summaries | Download or import one GGUF | Language support, accuracy and speed depend on the model. |
| Personal knowledge | Optional EmbeddingGemma 300M Q8_0, 328,577,056 bytes | Separate terms. Encrypted index. Embeddings alone need around 31 MB per 10,000 passages. The embedder and chat run sequentially. [Details](RAG.md). |

## Русский

Требуется **Android 10 или новее с 64-битной ARM-системой**. На Snapdragon, MediaTek, Exynos и Tensor используется переносимый CPU-движок. На совместимых процессорах Pocket может включить ускоренные инструкции. Специальный NPU не требуется. Чтобы проверить обычный режим, отключите ускорение CPU в расширенных настройках.

Для **Galaxy A с 8 ГБ** попробуйте **Qwen 3.5 2B**, если её рекомендует приложение. На менее мощном устройстве или при нехватке свободной памяти начните с **0.8B**. Qwen 4B, LFM3 и текстовая Gemma 4 доступны для ручного выбора. Перед коммерческим использованием проверьте [условия моделей](LICENSING.md), особенно для LFM3.

| Модель | Размер файла | Минимум ОЗУ на устройстве | Оценка рабочей памяти |
| --- | ---: | ---: | ---: |
| Qwen 3.5 0.8B · Q5_K_M | 646 МБ | 4 ГиБ | 1 500 МиБ |
| Qwen 3.5 2B · Q5_K_M | 1,57 ГБ | 6 ГиБ | 2 800 МиБ |
| Qwen 3.5 4B · Q4_K_M | 3,01 ГБ | 10 ГиБ | 4 800 МиБ |
| LFM3 1.7B · QAD Q4_0 | 1,05 ГБ | 6 ГиБ | 3 136 МиБ |
| Gemma 4 E2B · QAT Q4_0 | 3,35 ГБ | 8 ГиБ | 5 376 МиБ |

Начальный контекст у всех моделей составляет 2 048 токенов. Каталог проверяет объём ОЗУ устройства и отдельно оценивает доступную сейчас память. На Android 14 и новее он учитывает заявленный производителем объём в пределах небольшой аппаратной резервации. Подкачка и «расширение ОЗУ» к доступной памяти не прибавляются. Для рекомендации 0.8B нужно минимум 2 012 МиБ свободной ОЗУ, для 2B — 3 312 МиБ. Если порог Android выше 512 МиБ, запас увеличивается. В режиме нехватки памяти рекомендация не показывается. Фактический запуск зависит от текущей нагрузки.

**Место на телефоне.** APK занимает около **2,04 ГБ**. Для установки и распаковки встроенных моделей нужно дополнительное место. Только для [ZONOS3-Mini](ZONOS.md) потребуется до **1,16 ГБ** сверх размера APK. Учтите также скачанный файл, записи, документы и выбранные модели. Для загрузки модели чата каталог проверит, что после скачивания останется минимум 256 МиБ.

- **[Расшифровка во время записи](STREAMING-ASR.md)** использует встроенные GigaAM v4 и FASTDIAR Medium. Для старта нужно не менее 1,5 ГиБ свободной ОЗУ и автоматическое определение спикеров. При перегрузке запись продолжается. Сохранённое аудио можно обработать с Nemotron или CAM++.
- **Озвучка** работает через ZONOS3-Mini и Pokka Mini. При нехватке ресурсов для встроенных голосов Pocket может выбрать Pokka. Личный профиль воспроизводится той моделью, в которой создан.
- **Сканер** читает по-русски и по-английски через встроенную PaddleOCR. [OpenOCRv2 и OvisOCR3](OCR-UPDATE.md) скачиваются отдельно и занимают 39 и 735 МБ соответственно. Для Surya OCR 2, если она доступна, нужны ещё около 1,47 ГБ и согласие с условиями использования.
- **Заметки и ключевые реплики** доступны без дополнительных загрузок. Для чата и развёрнутых конспектов нужна языковая модель. [Личная база знаний](RAG.md#русский) дополнительно использует EmbeddingGemma (около 329 МБ) и зашифрованный индекс.

[Версию 4.1 с GitHub](RELEASE-NOTES-4.1.0.md) можно установить поверх официальной 4.0 с GitHub с сохранением PIN и данных. Сохраните приложения с другими пакетами, пока не экспортируете всё нужное. [Замеры для тестовой сборки](LOCAL-INFERENCE-RU.md) выполнены на ПК с Windows. Скорость, нагрев и расход батареи на телефонах ещё предстоит измерить. [Инструкция на русском](GETTING-STARTED-RU.md).
