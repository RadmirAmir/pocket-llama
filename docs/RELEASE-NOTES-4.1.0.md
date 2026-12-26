# Pocket Llama 4.1.0 · Android 10+ · ARM64

## Стенограмма во время записи

Начните запись в разделе «Записи». При автоматическом определении спикеров по мере разговора появляются текст и номера участников. Последние слова и метки могут измениться. При перегрузке сохраняется зашифрованная запись. Повторное распознавание с Nemotron доступно для проверки спорных фрагментов.

- **Сканер.** OpenOCRv2 для быстрого чтения и OvisOCR3 для структурированных страниц и таблиц. Однократная загрузка около 39 и 735 МБ. Встроенный PaddleOCR работает сразу.
- **Озвучка.** ZONOS3-Mini выдаёт звук порциями и поддерживает создание личного голоса с согласия владельца. Для прежних профилей и при нехватке ресурсов сохранён Pokka. На некоторых телефонах возможны паузы.
- **Чат.** В каталог добавлены LFM3 1.7B QAD Q4_0 и текстовая Gemma 4 E2B QAT Q4_0. Модели выбираются вручную. Для LFM действуют [отдельные условия коммерческого использования](https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/blob/main/LICENSE).
- **Производительность.** Обновлены llama.cpp и ONNX Runtime. Три варианта CPU для ARM64, опциональный Vulkan и сокращение числа потоков при нагреве или энергосбережении.

**Установка.** Скачайте `PocketLlama-4.1.0-arm64.apk` и откройте его на телефоне. Установите поверх GitHub-версии 4.0. В [тесте на Android 16](https://github.com/RadmirAmir/pocket-llama/actions/runs/51928763464/job/160552728635) сохранились прежний PIN и зашифрованная заметка. Удаление приложения может привести к потере доступа к зашифрованным данным. У версий до 4.0 и тестовых сборок свои хранилища. Сохраните эти установки, пока не экспортировали нужные данные. Размер APK около 2,04 ГБ. Оставьте несколько гигабайт свободного места для установки и распаковки моделей. При нехватке места освободите его без удаления Pocket Llama и повторите обновление.

После подготовки выбранных моделей распознавание и генерация выполняются на устройстве. Необязательный веб-поиск, импорт по ссылке и скачивание моделей используют сеть. Скорость, точность и стабильность подписей говорящих зависят от устройства и записи. Проверяйте важные цифры и авторство реплик.

[Как начать](https://github.com/RadmirAmir/pocket-llama/blob/v4.1.0/docs/GETTING-STARTED-RU.md) · [Замеры на ПК](https://github.com/RadmirAmir/pocket-llama/blob/v4.1.0/docs/LOCAL-INFERENCE-RU.md) · [Условия использования моделей](https://github.com/RadmirAmir/pocket-llama/blob/v4.1.0/docs/LICENSING.md)

## Live transcription and local voices

Start recording with automatic speaker detection to see the transcript as people speak. GigaAM v4 and FASTDIAR Medium run locally. Speaker labels can change and may be wrong. You can run full recognition with Nemotron again. Encrypted audio remains available if the live worker falls behind.

Try OpenOCRv2 or OvisOCR3 in the scanner, stream speech with ZONOS3-Mini, or download LFM3 1.7B and Gemma 4 E2B from the model catalog. Pokka retains support for existing voice profiles and resource-constrained devices. Use only voices you are authorized to reproduce.

**Upgrade the GitHub 4.0 app in place.** Keep previous installations until you have exported anything you need. Uninstalling can permanently remove encrypted data. Allow several extra gigabytes for installation and model files. The [Android 16 emulator upgrade test](https://github.com/RadmirAmir/pocket-llama/actions/runs/51928763464/job/160552728635) retained the PIN and an encrypted note. The APK is for ARM64 phones running Android 10 or later. See [Getting started](https://github.com/RadmirAmir/pocket-llama/blob/v4.1.0/docs/GETTING-STARTED.md).

[Build and regression checks](https://github.com/RadmirAmir/pocket-llama/actions/runs/51928413012) · [Signed APK installation, upgrade and reinstall](https://github.com/RadmirAmir/pocket-llama/actions/runs/51928763464)

APK SHA-256 `2c770fd27f3028f77511c09cae63e32c3577646d5e1b67344e7683d7cb9fd952`

Package `dev.pocketllama.community` · Build 47 · SHA-256 in `SHA256SUMS.txt`.
