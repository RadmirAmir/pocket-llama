## Pocket Voice+ 2 · Android 10+ · ARM64

**[Скачать APK с клонированием голоса](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.16.1-preview.2/PocketLlama-0.16.1-preview.2-arm64.apk)**

Установите только этот APK. Он включает озвучку текста, итогов видео и записей диктофона, четыре готовых голоса, GigaAM v4, пакетное OCR и настройку повторного запроса PIN. Pocket Voice+ 2 устанавливается отдельно от Pocket, Pocket Preview и Pocket Voice. Тестовая подпись, отдельные PIN и зашифрованное хранилище. Не удаляйте исходное приложение с вашими данными. Перенос записей из другой установки не выполняется.

### Как создать голос

1. Откройте **Записи → Озвучить текст → + Мой**. Подтвердите, что используете свой голос или получили разрешение.
2. Нажмите **Записать 5 секунд**, разрешите микрофон и после отсчёта прочитайте фразу в тихом месте. Либо откройте запись в этой версии, нажмите **⋯ → Создать голос из записи** и выберите фрагмент на 3–5 секунд с одним говорящим. Кнопка «Слушать» проиграет только этот отрывок. Уточните начало кнопками −1 с и +1 с.
3. Нажмите **Послушать голос**. Приложение прочитает новую фразу. Если результат устраивает, выберите **Сохранить голос**. Приложение хранит один профиль. При замене старый остаётся до подтверждения.
4. Для своего текста нажмите **Слушать**. Для готового конспекта откройте **Итоги → Слушать итоги**. Кнопка с ползунками открывает выбор голоса и языка. Доступны русский и английский, автоопределение по фрагментам, пауза и скорость 0,8–1,5×.

**Конфиденциальность.** [Pokka Mini Q8 с Mimi](https://huggingface.co/bgub/pokka/tree/b446ce463298e0b45565b8885c6ab5d74b5e141e/pokka-mini-q8) работает на устройстве. При первом использовании оставьте около 158 МБ для распаковки. Приложение не сохраняет отдельную запись образца или синтезированный звук. Исходная запись диктофона остаётся без изменений. Подтверждённый профиль зашифрован. Чтобы его удалить, выберите **Мой → Управление голосом → Удалить голос**. Сворачивание и блокировка прерывают чтение и создание профиля. При отключении наушников чтение останавливается.

Для озвучки готового текста до 12 000 символов не нужны интернет и GGUF. Для создания самих конспектов по-прежнему нужна совместимая языковая модель. Сходство с оригиналом зависит от образца, при смене языка могут измениться акцент и тембр.

### English

**[Download Pocket Voice+ 2 for ARM64](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.16.1-preview.2/PocketLlama-0.16.1-preview.2-arm64.apk)**. This is a standalone test installation with a separate PIN and encrypted storage. Keep earlier installations to retain their data. You only need this APK for all the new features.

- Open **Recordings → Read aloud → + Mine**. Use your own voice or obtain the speaker’s permission. Record five seconds in a quiet place, or open a local recording and select **⋯ → Create voice from recording** to choose a 3–5 second clip. Listen to the selected range and adjust its start in one-second steps.
- Preview a new sentence, then save the voice. One encrypted profile is stored locally. Select **Mine → Manage my voice** to replace or delete it. The sample and synthesized audio are not saved as new audio files.
- Read standalone text or choose **Summary → Listen to summary** for a video or recording. Use the controls to select a voice, switch languages or set the speed. Backgrounding or locking the phone stops playback and recording.
- Offline voices and models are bundled. Allow about 158 MB for first use. Creating a new summary still requires a GGUF model.

The playback and cross-language tests use synthetic reference audio on Android x86_64 emulators. They check intelligibility and controls. Voice similarity, live microphone quality and speed on a physical ARM64 phone remain unmeasured. [Credits](https://github.com/RadmirAmir/pocket-llama/blob/v0.16.1-preview.2/notices/Pokka.txt).
