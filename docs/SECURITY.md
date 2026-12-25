# Privacy & security in Pocket

[← Pocket](../README.md) · [Русский](SECURITY-RU.md)

This page describes the current source tree. Older APKs can have different defaults. It explains the implementation. Independent security certification and the publisher's hosted policy are separate matters.

## What stays on your phone

Recording, GigaAM v4 (RU/EN) speech recognition, speaker grouping, PaddleOCR, Pokka text-to-speech, local chat and summaries run on the Android device. There is no cloud inference account, advertising SDK, automatic analytics or automatic crash-reporting integration. Recordings, scans, transcripts and conversations are not automatically uploaded.

GigaAM, Pokka and the OCR models ship with the public APK. Key excerpts run on the saved transcript. Chat and model-assisted summaries need a compatible language model downloaded or imported once. After preparation, the core tools can run in airplane mode.

### My voice

Only use your own voice or a voice you have permission to use. After confirmation, Pocket records five seconds in the foreground or reads a short excerpt of an existing encrypted recording. The microphone sample and audition are processed in memory. Enrollment sends neither raw samples nor profiles to a website. After you choose **Save voice**, one encrypted profile can be used to read new text. Treat it as sensitive. Replacing or deleting a profile leaves the source recording in the library. Delete that recording separately if needed. Removing a recording also leaves a previously saved profile in place.

## Saved content and access

| Protection | Implementation |
| --- | --- |
| Audio files | Authenticated chunked AES-256-GCM encryption with per-file keys wrapped by the vault key |
| Photos, document records, chat and saved voice profile | Encrypted local files using AES-GCM |
| Transcripts and recording metadata | SQLCipher database with a protected database secret |
| Personal notes, titles and search fields | Separate SQLCipher database, using the same protected vault secret |
| Keys | Android Keystore. Hardware backing depends on the device |
| App access | Six-digit PIN with retry delays. Keystore protects the separate encryption key |
| Backgrounding | Pocket hides content and revokes interface access immediately. An active recording or processing service can continue |
| Screen capture | Android `FLAG_SECURE` on protected app activities and private native dialogs |
| Android backup | Disabled in the manifest and backup/extraction rules |

In **Settings → Access protection**, choose when to require the PIN after leaving Pocket. The default is one minute. You can also choose immediately, 30 seconds or five minutes. During that time anyone holding your unlocked phone can reopen Pocket. Turning the screen off, locking Pocket manually or losing the app process always requires the PIN. Only the duration is saved. The return window uses Android's elapsed time and is consumed on return.

The app decrypts data as needed while you use it. Private audio stops on leaving its playback screen. Encryption at rest does not protect content already exported, copied to another app, or exposed by a compromised operating system or an unlocked device. There is no claim of an independently audited security guarantee.

## When a network is used

| Explicit action | Network boundary |
| --- | --- |
| Download/refresh a model catalog or download a model | The hosting provider receives the request needed to serve the catalog/file. Personal recordings, scans and chats are not part of that download |
| Import video from a URL | The video provider is contacted to retrieve the requested media. The imported audio is processed locally |
| Enable Web search in Chat tools and send a question | After native confirmation, bundled SearXNG sends model-generated queries and the connection's public IP to Bing and Wikipedia for general questions, or Google News and fallback Bing News for news. Queries may include information from conversation history, attachments and personal knowledge. Native consent explains this. The tool starts off in a new chat. [Details](SEARCH.md) |
| Open a model source or external video link | The browser or chosen app contacts that site |
| Export/share/copy | The selected destination receives the content you choose. Its own networking and storage rules then apply |
| Enable the optional LAN API | Other network clients with the API token can access the selected model's HTTP API. There is no TLS on this API. It is off by default and does not expose the recording/document database |
| Send a voluntary content report | After review, Chat sends the selected answer excerpt. Studio sends the feature name (speech or summary). Both include category, optional comment and app version. No recording, document, profile or history is attached automatically |

**No report endpoint is configured in the GitHub edition.** The source supports configuring one for a publisher. Reports require HTTPS, do not follow redirects, and are not silently queued after a failed send. A publisher enabling reports must disclose the receiving service and retention policy.

Model downloads verify SHA-256 and use a signed catalog. This checks downloaded bytes against the expected artifact. It does not guarantee that a model's answers are correct or safe.

## Your vault belongs to this installation

There is no cloud sync, cloud vault copy or PIN reset service. Uninstalling the app or clearing its data removes access to the encrypted vault. Android backup is disabled. Export important content while you have access and protect exported copies yourself.

The personal and public packages use separate storage and keys. The GitHub edition of Pocket Llama 4.0 uses `dev.pocketllama.community`, a dedicated signing identity and a separate encrypted vault. [Check the certificate and file SHA-256](RELEASE-NOTES-4.0.0.md). Earlier installations, including 0.13.4, 17 and 17.1, retain their own data. There is no automatic migration. Compatible updates must preserve the package and signing identity.

## Inspect the implementation

[Vault and encryption](../app/src/main/java/dev/pocketllama/security/) · [Chat storage](../app/src/main/java/dev/pocketllama/ChatStore.java) · [Photo storage](../app/src/main/java/dev/pocketllama/photo/PhotoStore.java) · [Voice storage](../app/src/main/java/dev/pocketllama/tts/VoiceProfiles.java) · [Voice database](../app/src/main/java/dev/pocketllama/voice/VoiceStore.java) · [Manifest](../app/src/main/AndroidManifest.xml) · [Feedback reporting](../app/src/main/java/dev/pocketllama/FeedbackReporter.java)

The separate [publisher privacy-policy draft](PRIVACY.md) still needs publisher identity, contacts and the final deployment details before use as the store policy. Please use synthetic examples in public bug reports.

## Optional personal-knowledge tool

The tool is disconnected by default and is reset for new conversations. Its index, passage copies, FTS postings and vectors use the existing SQLCipher vault key. Searches read canonical edited sources and exclude Trash. Stale results are revalidated. The embedded MCP handler has no network listener or arbitrary URL/file-path input. Retrieval does not call a cloud embedding or reranking service. Enabling both tools may let private passages influence a Web query. Source snippets are treated as untrusted quoted data and template-token delimiters are escaped. Existing answers can retain earlier quotes after an original is deleted. [Details →](RAG.md).
