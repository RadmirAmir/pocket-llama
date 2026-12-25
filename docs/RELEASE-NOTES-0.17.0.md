# Pocket Llama 17 · Android 10+ · ARM64

**[Скачать APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.0-preview.1/PocketLlama-0.17.0-preview.1-arm64.apk)** · [Инструкция](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.0-preview.1/docs/GETTING-STARTED-RU.md) · [SHA-256](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.0-preview.1/SHA256SUMS.txt)

Предварительная версия устанавливается рядом с прежними выпусками. У неё собственный PIN и отдельное зашифрованное хранилище. **Оставьте прежнее приложение на телефоне.** Автоматического переноса данных между установками нет. Удаление приложения удаляет его локальные данные.

- В **Записях** откройте **Озвучить текст** или нажмите **Слушать итоги** в готовом конспекте записи или видео. Pokka читает числа, суммы, даты и коды на русском и английском. Для **Моего голоса** подойдут 3–5 секунд чистой речи. Используйте свой голос или голос человека, который дал разрешение.
- GigaAM v4 лучше сохраняет тихую речь и окончания фраз. Сканер распознаёт длинные строки и наклонённые бланки. Проверьте важные числа вручную, особенно суммы на чеках.
- После сворачивания есть **минута** на возврат без PIN. В настройках можно выбрать немедленную блокировку, 30 секунд, 1 или 5 минут. Выключение экрана, ручная блокировка и перезапуск процесса требуют PIN сразу.
- На Galaxy A с 8 ГБ начните с Qwen3.5 2B, если каталог его рекомендует. При нехватке памяти попробуйте 0.8B. Модель для чата и составления итогов загружается отдельно. Для распознавания и озвучки она не нужна.

## English

[Download the APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.0-preview.1/PocketLlama-0.17.0-preview.1-arm64.apk) · [Guide](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.0-preview.1/docs/GETTING-STARTED.md) · [Model comparisons](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.0-preview.1/docs/MOBILE-MODELS-0.17.md) · [Engineering review](https://github.com/RadmirAmir/pocket-llama/blob/v0.17.0-preview.1/docs/MOBILE-REVIEW-0.17.md)

This preview installs as **Pocket Llama 17** with its own PIN and encrypted vault. **Keep any earlier installation.** There is no automatic transfer between packages. Uninstalling removes local data. The test certificate is specific to this build. Keep independent copies of irreplaceable material.

- Listen to text or saved video and recorder summaries offline. With permission, preview a personal voice from 3–5 seconds of clear speech. The reader handles common dates, amounts and codes in English and Russian.
- GigaAM v4 retains more quiet turns and sentence endings. The scanner handles long lines and tilted forms. Double-check important amounts, particularly on receipts.
- Resume within one minute by default. Settings offer immediate locking, 30 seconds, one minute or five minutes. Screen off, manual lock and a fresh process require the PIN.
- Start with Qwen3.5 2B on an 8 GB Galaxy A if recommended, or 0.8B under memory pressure. Chat and summary generation need a separate model. Speech recognition and reading work offline with the included models.

**Build 44** · `dev.pocketllama.preview.mobile17` · temporary CI signature · [Preserved 0.13.4 release](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1)

Проверки выполнены на компьютерах и эмуляторах Android. Скорость, нагрев и расход батареи на реальном Galaxy A ещё не измерены. Physical-device performance and Play approval remain unverified.
