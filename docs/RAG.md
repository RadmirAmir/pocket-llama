# Ask your own notes, recordings and scans

[← Pocket](../README.md) · [Русский ↓](#русский) · [Model](https://huggingface.co/unsloth/embeddinggemma-300m-GGUF)

In Chat, open **Tools → Personal knowledge**. Download the search model, review and accept its Gemma terms, then enable the switch for this conversation. You can build the index with **Update index**, or let the first connected question build it. For example: “When did we agree to deliver Atlas?” or “Find the amount and payment date for invoice 773311.”

The search covers every saved active note, the complete edited audio/video transcripts, their summaries, and saved OCR text from document pages and older individual photos. It does not transcribe unfinished audio or recognize an unprocessed photo. Notes in Trash are excluded. English and Russian content can be searched together; the original text is preserved.

Answers show source cards and clickable references such as **[S1]**. A source opens its note, document page, or the relevant time in a transcript. Check these originals when accuracy matters. An embedding model finds passages; your selected chat model writes the answer and can still make mistakes.

The tool is **off by default** and a new conversation disconnects it. Connecting it makes local search available to the model, which decides when it is useful and can refine its query. Disconnect it in Tools to stop adding knowledge to new requests. Existing answers and their quoted source cards remain part of the encrypted conversation history.

Notes that contain only a title are also searchable after indexing.

## Download, indexing and memory

Open the models section in **Settings** and choose the personal knowledge
embedding model. Review the [Gemma terms](https://ai.google.dev/gemma/terms)
and use one of these options.

* **Download** installs the [pinned Unsloth conversion on Hugging Face](https://huggingface.co/unsloth/embeddinggemma-300m-GGUF/tree/6661a6504c30d8304af13455cb4a5d4f5bc6011f).
  It can run alongside chat model downloads.
* **Import** opens the system file picker. Choose one trusted GGUF v2/v3 file
  you have the right to use. You can start with your own file immediately.
  Other quantizations of EmbeddingGemma 300M work if they declare
  `gemma-embedding`, 24 layers, 768 dimensions, mean pooling and a 2048-token
  context. The size limit is 1.5 GiB. Allow space for a private copy and
  256 MiB of working room. Keep Pocket open for the local compatibility test.
  It uses a short sample prompt and may temporarily unload the chat model.
  A failed test leaves the previous model active.
* **Remove** deletes the app's private copy, unfinished embedding download
  and search index. Original files, notes, recordings and scans stay in place.

The app records the selected file's SHA-256 in an encrypted receipt. For a
personal file this identifies the bytes and cannot establish their origin.
Check the file's source and license before import. A different hash invalidates
stored vectors and cached queries. Rebuild the index from Chat or let the
next search rebuild it. Importing the identical model preserves its index.

- **EmbeddingGemma 300M Q8_0:** a separate 328,577,056-byte download, approximately 329 MB. It is not bundled into the APK and does not replace your chat model. Downloads resume and must pass a pinned SHA-256 check.
- **Incremental indexing:** unchanged passages reuse their vectors. Completed vector checkpoints survive interruption; a source update becomes searchable only after its passages are complete. Changed and deleted originals are reconciled before each lookup, and selected sources are checked against their current originals.
- **On-device storage:** source copies, the full-text index, vectors and a bounded query-vector cache are inside SQLCipher. Clearing the search index keeps the original materials. Rebuild it when needed.
- **Memory:** Pocket releases the chat model before running the CPU embedder, then restores the same model and settings. This adds reload time, but avoids keeping two models in memory together. Repeated identical questions can reuse their query vector. Keep Pocket open during indexing; Stop, leaving the screen, or locking the app can interrupt work safely.
- **Context:** only a bounded set of relevant passages is passed to the chat model. Pocket counts tokens using that model's own template and tokenizer. If there is no space, use a shorter answer, a new conversation or a larger context. Shortened evidence is marked. Model-generated tool queries are limited to 1,000 characters.

The index stores 768-dimensional normalized vectors. The app scans them once, retaining up to 40 candidates with cosine similarity of at least 0.36. It also considers up to 40 FTS5 keyword matches, including IDs, dates and amounts. For each distinct passage the score is `max(0, cosine − 0.36) + 0.06 × w / (3 + w)`, where `w` is the negative of SQLite's BM25 score, or zero without a keyword match. This preserves strong cross-language matches and limits the effect of common words. Selection penalizes redundancy with already accepted passages and caps each source at three excerpts. See [retrieval results](MOBILE-MODELS-0.17.md) and the [SQLite BM25 convention](https://sqlite.org/fts5.html#the_bm25_function).

## Embedded MCP tool

`RagMcp` implements JSON-RPC `initialize`, `ping`, `tools/list` and `tools/call` for `search_personal_knowledge(query, limit?, type?)`. Types are `all`, `note`, `voice` and `ocr`; the maximum is eight passages. Results include both MCP text content and structured source data. Disconnected clients cannot list or call the search tool.

The app uses an **in-process MCP transport** and a host-managed lookup for each connected turn. This works with small GGUF chat models without requiring reliable function calling. Retrieved evidence is attached transiently as quoted data; it is not added to every stored user message. There is no MCP network listener, external-app access, shell tool or arbitrary URL input. This version does not add a general remote MCP-client configuration screen.

Pocket downloads the search model from the Hugging Face revision in [rag-model.lock.json](../rag-model.lock.json). See the [Gemma notice](../notices/Gemma.txt), [terms](../notices/Gemma-terms.txt) and [prohibited-use policy](../notices/Gemma-prohibited-uses.txt) for the model's separate license.

**For local-only answers, leave Web search off.** Indexing and retrieval run on your phone. If you also enable Web search, the assistant may include details from retrieved passages, attachments or previous messages in a search query. Search providers see the query and your IP address. [How the two tools work together](AGENT.md).

## Русский

Откройте раздел моделей в **Настройках**, выберите модель эмбеддингов для личной базы знаний и ознакомьтесь с [условиями Gemma](https://ai.google.dev/gemma/terms).

* **Скачать** — установить [зафиксированную сборку Unsloth с Hugging Face](https://huggingface.co/unsloth/embeddinggemma-300m-GGUF/tree/6661a6504c30d8304af13455cb4a5d4f5bc6011f). Загрузка может идти одновременно со скачиванием моделей чата.
* **Импортировать** — выбрать свой файл через системное меню. Предварительно скачивать штатную модель не нужно. Подходит один файл GGUF v2/v3 до 1,5 ГиБ с EmbeddingGemma 300M. Поддерживаются разные варианты квантования с архитектурой `gemma-embedding`, 24 слоями, размерностью 768, усреднением mean и контекстом 2048 токенов. Оставьте место на копию файла и ещё 256 МиБ. Держите приложение открытым, пока оно проверяет модель на коротком тестовом тексте. Модель чата может временно выгрузиться из памяти. Если проверка завершится ошибкой, сохранится предыдущая модель поиска.
* **Удалить** — убрать установленную копию, незавершённую загрузку эмбеддингов и поисковый индекс. Выбранный исходный файл, заметки, записи и документы сохранятся.

Импортируйте модели из проверенного источника, убедившись в праве на использование. Приложение сохраняет SHA-256 файла в зашифрованном виде. Для своего файла хеш позволяет обнаружить изменения после импорта. Происхождение файла по нему установить нельзя. При смене модели индексы и кеш запросов предыдущей версии исключаются из поиска. Обновите индекс из чата или дождитесь первого поиска. Повторная установка идентичного файла сохраняет совместимый индекс.

После индексации можно найти и заметки, у которых есть только заголовок.

В чате откройте **Инструменты → Личная база знаний**. Скачайте модель поиска, ознакомьтесь с условиями Gemma и включите переключатель для этого диалога. Нажмите **Обновить индекс** или задайте первый вопрос — индекс построится автоматически. Например: «Когда договорились сдать Атлас?» или «Найди сумму и срок оплаты счёта 773311».

Поиск охватывает все сохранённые заметки вне корзины, полные расшифровки аудио и видео с вашими исправлениями и именами спикеров, конспекты и сохранённый OCR страниц и прежних одиночных фото. Ещё не распознанные записи и изображения нужно сначала обработать. Можно искать по русским и английским материалам вместе.

Под ответом появятся фрагменты источников и ссылки **[S1]**. Они открывают заметку, нужную страницу документа или место в расшифровке. Проверяйте важные детали по оригиналу: ответ пишет выбранная модель чата, и она может ошибаться.

Инструмент изначально выключен. Его включение разрешает локальный поиск для следующих вопросов в этом диалоге; новый диалог отключает инструмент. Старые ответы и карточки с цитатами сохраняются в зашифрованной истории чата.

Модель Q8 занимает около **329 МБ**, скачивается отдельно с докачкой и проверкой SHA-256. Индекс зашифрован. При обновлении повторно считаются только изменившиеся фрагменты; удаления учитываются перед поиском. **Удалить индекс** очищает поисковые данные, сохраняя исходные материалы.

Поиск учитывает и смысл фрагмента, и точные совпадения слов. Например, можно спросить по-русски о встрече, которую записали на английском. Близкие по смыслу фрагменты получают преимущество, а повторы из одного источника ограничены. [Как проверяли поиск](MOBILE-MODELS-0.17.md).

Первая индексация может занять время. Во время смыслового поиска модель чата выгружается и затем запускается с прежними настройками — это экономит память, но добавляет время загрузки. Держите приложение открытым; работу можно остановить и продолжить позднее. Если источники не помещаются в контекст, уменьшите длину ответа, начните новый диалог или увеличьте контекст модели. Вопрос для поиска — до 1 000 символов.

MCP-инструмент встроен в приложение и подключается к чату явно. У него нет публичного сервера. Сторонние приложения не получают доступа к базе.

**Для работы только на телефоне оставьте интернет-поиск выключенным.** Индексация и поиск по базе выполняются на устройстве. Если включить и интернет-поиск, помощник может добавить в запрос сведения из найденных материалов, вложений или прошлых сообщений. Поисковые сервисы видят запрос и ваш IP-адрес. [Как работают оба инструмента](AGENT.md).
