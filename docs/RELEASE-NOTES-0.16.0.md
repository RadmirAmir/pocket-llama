## Pocket Voice · Android 10+ · ARM64

**[Скачать APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.16.0-preview.1/PocketLlama-0.16.0-preview.1-arm64.apk)** · Откройте файл на телефоне. Тестовая сборка Pocket Voice устанавливается рядом с Pocket и Pocket Preview. У неё отдельное зашифрованное хранилище и свой PIN. Оставьте прежнее приложение установленным, чтобы сохранить доступ к записям. У тестовой подписи нет гарантии обновления поверх этой версии.

### Как послушать

- **Записи → Озвучить текст.** Введите или вставьте до 12 000 символов и нажмите «Слушать». Для чтения не нужна языковая модель.
- **Видео или диктофон → Итоги → Слушать итоги.** Озвучка читает готовый конспект, пропуская номера источников и пустые разделы. Текст, ссылки и оригинал записи остаются на месте. Для создания нового конспекта по-прежнему нужен совместимый GGUF.
- В режиме «Авто» язык определяется для каждого фрагмента. Можно выбрать русский или английский вручную, переключиться между женским и мужским голосом, поставить чтение на паузу и менять скорость от 0,8× до 1,5×.
- [Pokka Mini Q8](https://huggingface.co/bgub/pokka/tree/b446ce463298e0b45565b8885c6ab5d74b5e141e/pokka-mini-web) и четыре голоса уже встроены. При первом запуске озвучки понадобится ещё около 138 МБ свободного места для локальной копии. Текст отдельного редактора и сгенерированный звук не записываются на диск.
- При сворачивании, отключении наушников и блокировке воспроизведение прекращается. Во время чтения экран остаётся включённым. Предыдущие улучшения GigaAM v4, OCR, ускорения ARM64 и задержки повторного PIN сохранены.

### English

**[Download the APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.16.0-preview.1/PocketLlama-0.16.0-preview.1-arm64.apk)** and open it on an ARM64 Android 10+ phone. Pocket Voice is an isolated test install with a separate PIN and encrypted storage. Keep Pocket and Pocket Preview installed to retain their data. The temporary test certificate does not guarantee in-place upgrades.

- **Recordings → Read aloud** reads up to 12,000 characters with no GGUF required.
- **Recording or video → Summary → Listen to summary** reads existing highlights without speaking Markdown, citation numbers or empty sections. Creating new summaries still requires a compatible GGUF.
- Select automatic language detection, Russian or US English, a female or male voice, and playback speed from 0.8× to 1.5×. Pause and resume within the app.
- Pokka Mini Q8 runs offline. First use copies and verifies about 138 MB of bundled files. The standalone editor text and generated audio are not saved to disk. The screen stays awake during playback. Leaving the app, locking the phone or disconnecting headphones stops narration.

Android speech and playback tests use an x86_64 emulator. The ARM64 package and signature are checked separately. Physical phone performance has not been measured. [Runtime and voice credits](https://github.com/RadmirAmir/pocket-llama/blob/v0.16.0-preview.1/notices/Pokka.txt).
