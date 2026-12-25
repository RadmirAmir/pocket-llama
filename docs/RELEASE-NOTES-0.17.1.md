# Pocket Llama 17.1 · Android 10+ · ARM64

**[Скачать APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/PocketLlama-0.17.1-preview.1-arm64.apk)** · [Инструкция](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.1-preview.1/docs/GETTING-STARTED-RU.md) · [Замеры и ограничения](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.1-preview.1/docs/MOBILE-UPDATE-0.17.1.md) · [SHA-256](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/SHA256SUMS.txt)

Эта версия устанавливается отдельно, в том числе рядом с Pocket Llama 17. У неё собственный PIN и отдельное зашифрованное хранилище. **Оставьте прежнее приложение на телефоне.** Автоматического переноса данных между установками нет. Удаление приложения удаляет его локальные данные.

- В **Итогах** записи или видео нажмите **Ключевые реплики**. Без загрузки чат-модели приложение выберет цитаты и добавит ссылки на расшифровку. Конспект с моделью тоже привязан к источникам. Когда спикер обещает что-то сделать, в списке задач можно проверить его имя и срок. Приложение может пропустить важную деталь, особенно если решение на английском выражено косвенно.
- Сканер сразу готов к работе без интернета. Для чеков на английском появился режим **Только английский**. Если на странице есть кириллица, оставьте **Русский и английский**.
- В **Записях** откройте **Озвучить текст** или нажмите **Слушать итоги** в готовом конспекте записи или видео. Pokka читает числа, суммы, даты и коды на русском и английском. Для **Моего голоса** подойдут 3–5 секунд чистой речи. Используйте свой голос или голос человека, который дал разрешение.
- GigaAM v4 лучше сохраняет тихую речь и окончания фраз. Сканер распознаёт длинные строки и наклонённые бланки. Проверьте важные числа вручную, особенно суммы на чеках.
- После сворачивания есть **минута** на возврат без PIN. В настройках можно выбрать немедленную блокировку, 30 секунд, 1 или 5 минут. Выключение экрана, ручная блокировка и перезапуск процесса требуют PIN сразу.
- На Galaxy A с 8 ГБ начните с Qwen3.5 2B, если каталог его рекомендует. При нехватке памяти попробуйте 0.8B. Модель чата загружается отдельно. Распознавание, быстрые итоги и озвучка работают без неё.

## English

[Download the APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/PocketLlama-0.17.1-preview.1-arm64.apk) · [Guide](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.1-preview.1/docs/GETTING-STARTED.md) · [17.1 results](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.1-preview.1/docs/MOBILE-UPDATE-0.17.1.md) · [Model comparisons](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.1-preview.1/docs/MOBILE-MODELS-0.17.md) · [Engineering review](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.1-preview.1/docs/MOBILE-REVIEW-0.17.md)

This preview installs as **Pocket Llama 17.1** with its own PIN and encrypted vault. **Keep any earlier installation.** There is no automatic transfer between packages. Uninstalling removes local data. The test certificate is specific to this build. Keep independent copies of irreplaceable material.

- Select **Key excerpts** to read or hear linked quotes from a recording or video without a model download. Model-assisted meeting notes now use the transcript for each bullet, with speaker and deadline fields for direct commitments. Check the linked speech for context. The selector can miss decisions, especially those expressed indirectly in English.
- Scan immediately with the included bilingual reader. Choose **English only** for English receipts. Use **Russian and English** for mixed pages.
- Listen to text or saved video and recorder summaries offline. With permission, preview a personal voice from 3–5 seconds of clear speech. The reader handles common dates, amounts and codes in English and Russian.
- GigaAM v4 retains more quiet turns and sentence endings. The scanner handles long lines and tilted forms. Double-check important amounts, particularly on receipts.
- Resume within one minute by default. Settings offer immediate locking, 30 seconds, one minute or five minutes. Screen off, manual lock and a fresh process require the PIN.
- Start with Qwen3.5 2B on an 8 GB Galaxy A if recommended, or 0.8B under memory pressure. Chat needs a separate model. Transcription, key excerpts and narration work with the included models.

**Build 45** · `dev.pocketllama.preview.mobile171` · temporary CI signature · [Preserved 0.13.4 release](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1)

Проверки выполнены на компьютерах и эмуляторах Android. Скорость, нагрев и расход батареи на реальном Galaxy A ещё не измерены. Physical-device performance and Play approval remain unverified.
