# Devices and model choice for Pocket Llama 4.0

[← Pocket](../README.md) · [User guide](GETTING-STARTED.md) · [Русский ↓](#русский)

## Platform support

Pocket requires **Android 10 or newer (API 29+) with a 64-bit ARM installation**. A 64-bit chip running a 32-bit OS cannot load the app. The CPU worker has a portable ARMv8-A path. Compatible chips may use FP16 with DOTPROD or FP16 with DOTPROD and I8MM. Linux must report every required CPU feature. Turn off CPU acceleration in advanced settings to use the portable path.

Snapdragon, MediaTek, Exynos and Google Tensor are targets. No dedicated NPU is required. API 29 and API 36 emulator checks and native Linux ARM64 results are documented in the [review](MOBILE-REVIEW-0.17.md). We still need physical handsets for latency, battery and heat measurements. There are no public 32-bit, x86, desktop or iOS packages.

The [4.0.0 GitHub release](RELEASE-NOTES-4.0.0.md) installs alongside earlier apps, has its own persistent signing certificate and opens a new encrypted vault. The Play bundle is a separate build profile. The app has not been published on Google Play.

## Choose a chat model

On an **8 GB Galaxy A**, try **2B** if the app recommends it. Drop to **0.8B** during heavy multitasking or when a smaller download matters. The 4B option is manual. Recording, notes, GigaAM, Pokka and the included scanner do not require a chat model.

| [Signed catalog](../distribution/model-catalog.json) | File size | Minimum device capacity | Working estimate | Minimum available for a suggestion¹ |
| --- | ---: | ---: | ---: | ---: |
| Qwen 3.5 0.8B · Q5_K_M | 646,093,920 bytes | 4 GiB | 1,500 MiB | 2,012 MiB |
| Qwen 3.5 2B · Q5_K_M | 1,568,476,256 bytes | 6 GiB | 2,800 MiB | 3,312 MiB |
| Qwen 3.5 4B · Q4_K_M | 3,013,027,808 bytes | 10 GiB | 4,800 MiB | Manual only |

¹ Context starts at 2,048 tokens. [Catalog policy](../app/src/main/java/dev/pocketllama/models/ModelCatalog.java) keeps the larger of 512 MiB and Android’s low-memory threshold free. The last column assumes 512 MiB. These estimates guide selection. Live startup and pressure checks can still decline or stop a workload.

* For device class, Android 14+ may report an advertised capacity above kernel RAM. The catalog accepts the difference only up to the smaller of 1 GiB and one quarter of kernel RAM. Older devices and inconsistent reports use kernel RAM. Virtual RAM and swap do not qualify.
* The kernel total must cover the working estimate. Available memory comes from a bounded MemAvailable reading or Android’s availMem. A current Android low-memory warning suppresses suggestions. On a device marked low-RAM, only the fast tier can be suggested.
* A suggestion also requires a compatible app version and enough space for the missing bytes plus a reserve. A suggestion never starts a download. An imported GGUF has its own architecture, context cost and license.
* Some 4 GB phones fall below the first threshold after hardware reservations. They can still use the bundled tools when the corresponding runtime checks pass. [Host measurements and limitations](MOBILE-MODELS-0.17.md).

## Storage and languages

Plan for around **6 GB free** for installation and a 0.8B or 2B model, or **8 GB** for 4B. The APK, installed native libraries, first-use preparation, model files and your own content all consume space. The catalog checks for remaining download bytes and 256 MiB of extra room. Leave space for future recordings and scans.

| Feature | Included or optional | Scope |
| --- | --- | --- |
| Recording and transcription | GigaAM v4 INT8, Silero VAD, CAM++ | English and Russian, independent of interface language. Approximate speaker grouping. Restart explicitly to switch an older partial transcript. |
| Read aloud | Pokka Mini Q8 and Mimi encoder | English and Russian, two stock voices per language and one optional encrypted profile. Short mixed-language phrases can need manual language selection. |
| Page OCR | Bundled PaddleOCR | Bilingual by default, plus an English-only reader for receipts. Check amounts and noisy or handwritten text. |
| Page layout and table structure | Optional Surya OCR 2, about 1.47 GB | Personal use under separate terms in the GitHub edition. Excluded from the Play build. |
| Key excerpts | Bundled transcript selector | Recording and video quotes with source links, no GGUF required. |
| Chat and model-assisted summaries | Download or import one GGUF | Language support, accuracy and speed depend on the model. |
| Personal knowledge | Optional EmbeddingGemma 300M Q8_0, 328,577,056 bytes | Separate terms. Encrypted index. Embeddings alone need around 31 MB per 10,000 passages. The embedder and chat run sequentially. [Details](RAG.md). |

## Русский

Требуется **Android 10 или новее с 64-битной ARM-системой**. На Snapdragon, MediaTek, Exynos и Tensor используется переносимый CPU-движок. На совместимых процессорах Pocket может включить ускоренные инструкции. Специальный NPU не требуется. Чтобы проверить обычный режим, отключите ускорение CPU в расширенных настройках.

Для **Galaxy A с 8 ГБ** начните с **Qwen 3.5 2B**, если её рекомендует приложение. На менее мощном устройстве или при нехватке свободной памяти попробуйте **0.8B**. **4B** выбирается вручную. Размеры загрузок составляют 646 МБ, 1,57 ГБ и 3,01 ГБ соответственно. Начальный контекст — 2 048 токенов.

Каталог проверяет минимальную ёмкость устройства в 4, 6 или 10 ГиБ и отдельно оценивает доступную сейчас память. На Android 14 и новее он учитывает заявленную производителем ёмкость в пределах небольшой аппаратной резервации. Подкачка и «расширение ОЗУ» к доступной памяти не прибавляются. Для рекомендации 0.8B нужно минимум 2 012 МиБ свободной ОЗУ, для 2B — 3 312 МиБ. Если порог Android выше 512 МиБ, запас увеличивается. В режиме нехватки памяти рекомендация не показывается. Фактический запуск зависит от текущей нагрузки.

Для установки и одной модели удобно иметь от **6 ГБ свободного места**, для 4B — от **8 ГБ**. Заложите дополнительное место под личные файлы. Модель поиска по материалам EmbeddingGemma занимает ещё около 329 МБ плюс зашифрованный индекс. Дополнительная Surya OCR 2 для разметки таблиц занимает около 1,47 ГБ и в сборку Google Play не включена.

Распознавание речи GigaAM v4, озвучка Pokka Mini, сканер и ключевые реплики доступны на русском и английском без отдельной загрузки. Для чата и подробных конспектов нужна языковая модель. Прослушать уже готовый конспект можно без неё.

Версия **Pocket Llama 4.0** устанавливается отдельно и создаёт своё зашифрованное хранилище. Сохраните приложение с прежними записями. Скорость, нагрев и расход батареи на телефонах ещё предстоит измерить. [Инструкция на русском](GETTING-STARTED-RU.md).
