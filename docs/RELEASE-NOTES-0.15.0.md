# Pocket Preview 0.15.0 · Android ARM64

**Русский** · Скачайте файл `.apk` и откройте на телефоне с Android 10 или новее. **Pocket Preview** устанавливается рядом с основной версией. У неё отдельные PIN, модели и зашифрованное хранилище. Не удаляйте основное приложение. Сборка подписана временным тестовым сертификатом. Обновление других тестовых сборок поверх этой не гарантируется. Сохраняйте важные материалы в основной версии.

- **Речь.** Встроенная GigaAM v4 E2E CTC INT8 распознаёт русский и английский без переключения языка интерфейса. Скачивать отдельную модель для английского больше не нужно.
- **Документы.** PaddleOCR повторно использует память и сессии между страницами. На первых подходящих строках приложение замеряет время и продолжает обработку группами до четырёх строк только при выигрыше в скорости.
- **Чат.** После установки скачайте или импортируйте GGUF. Приложение автоматически выбирает ускоренные ядра на совместимых ARM64 и сохраняет базовый вариант ARMv8-A. При сворачивании текущий ответ останавливается, интернет-поиск нужно включить заново.
- **PIN.** Откройте «Настройки → Защита доступа → Запрашивать код после сворачивания». По умолчанию можно вернуться в течение минуты. Другие варианты — сразу, 30 секунд или 5 минут. В течение этого времени приложение доступно любому, у кого в руках разблокированный телефон. Выключение экрана, ручная блокировка и перезапуск процесса требуют PIN сразу.

**English** · Open the attached APK on Android 10+ ARM64. Pocket Preview installs alongside the main app with a new PIN and separate encrypted storage. Keep the original app installed. The temporary test certificate does not guarantee in-place upgrades between previews. Keep important data in the main app.

- The bundled GigaAM v4 E2E CTC INT8 model handles English and Russian independently of the interface language.
- PaddleOCR reuses sessions and memory across pages. It times the first compatible lines and keeps grouping up to four rows only when the measured cost per line improves.
- Import or download a GGUF for chat. Compatible devices use accelerated CPU kernels with a portable ARMv8-A fallback. Leaving the app stops an active reply and clears web search consent.
- In **Settings → Access protection**, choose immediately, 30 seconds, one minute (default) or five minutes. Anyone holding the unlocked phone can return during this window. Screen off, manual lock and process restart always require a PIN.

The checks cover host logic, browser UI, Android x86_64 emulation for bilingual speech and OCR, and the ARM64 package and signature. Physical phone performance and in-place upgrades from a production installation have not been tested with this preview.
