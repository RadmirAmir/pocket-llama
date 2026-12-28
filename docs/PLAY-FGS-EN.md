# Pocket Llama · Android foreground service declarations

Release 4.1.3 (50), dev.pocketllama. Use the applicable entries in the Play Console foreground services form. Each use case requires reviewer-accessible footage of the installed app. No footage or URL is included in this document.

## Microphone · RecorderService

The user starts recording in Recordings and grants microphone permission. The notification stays visible during the session and the user can stop recording. The app writes audio to encrypted local storage. Delaying capture would lose the beginning of the meeting. Interrupting capture would irreversibly lose speech while the screen is off. Voice enrollment runs with the screen open.

Film the Record action, permission prompt, microphone indicator, time counter, notification, pause and stop. Open the saved recording and show that the microphone indicator disappears.

## Data sync · ModelDownloadService

The user confirms a download in Settings → Models → Chat & text or confirms a chat and scanner kit. One foreground service and notification cover up to two concurrent chat model transfers. Further confirmed chat downloads wait in order. The service checks file size, SHA-256 and GGUF architecture before making a model available. Deferring or interrupting this work delays the requested chat or summary. The app never schedules unattended updates.

The user can pause one chat download on its card or pause the entire chat queue from the screen or notification. After an interruption, the user resumes each model separately. The app reuses saved bytes when the server supports the requested range. Each active transfer has a two-hour limit, including verification. Time in the queue does not count. The Android dataSync timeout can stop the service earlier. Scanner and Personal knowledge downloads have separate controls and run outside this service.

Film the selected files, sizes, confirmation, individual progress and shared notification. Show a third chat download waiting, pause one and show the next starting. Pause all from the notification, resume one from its card and show it becoming available after verification.

## Data sync · VideoImportService

The user pastes or shares a supported HTTPS link and confirms authorization to retrieve and transcribe the material. Pocket checks the source, requests media and prepares the audio locally for transcription. For supported YouTube links, the bundled yt-dlp extractor requests metadata and media directly. Optional MP4 export adds a video track request and saves a copy to Downloads. Deferral delays the requested transcript. Cancellation can require a fresh transfer. A completed encrypted download may be reused after a decoding interruption. SpeechService handles the subsequent transcription separately.

Film a short authorized sample on a host that permits this use. Show the confirmation before the first network request, the download notification and progress, cancellation, retry and handoff to speech recognition. Document the direct YouTube route and optional MP4 export explicitly. Demonstrate them only with the required permissions. Show the local file picker separately. Linking an existing file should make no network request to that service. Do not show private links, tokens or unrelated recordings.

## Data sync · OcrService

A scan or selected file starts local page and text processing. The user is waiting for recognized text to review or export. Delaying the work prevents immediate review. Interrupted work can leave pages unfinished. Completed areas are kept locally.

Film a multipage scan with synthetic material, start recognition, show progress, leave the app, show cancellation and return to the saved pages.

## Data sync · SpeechService

The user starts transcription of a saved recording or a selected file. Speech recognition and optional speaker separation run locally. A delayed job blocks navigation by spoken words. An interruption leaves part of the recording unprocessed. Checkpoints allow recovery.

Film a test recording, the speaker option, explicit recognition action, notification and stop. Resume the task and show the transcript.

## Data sync · SummaryService

The user selects a summary for a transcript. A local model processes the transcript. Delaying work prevents immediate review after the meeting. Interruption can require repeating unfinished processing. Intermediate results are retained when available.

Film an explicit summary request, notification, leaving and returning to the app, cancellation and the resulting summary after resumption.

## Special use · InferenceService

The user loads an on-device language model and interacts across multiple chat turns. The service maintains an in-memory session while the user navigates between the app's screens. This is an interactive compute session without external network serving. A persistent notification includes Stop. Model loading and active answers are protected. An idle chat session ends after three minutes, subject to Android scheduling. Summary-owned sessions end with their task. Deferring the model launch prevents a time-sensitive interactive reply. Stopping during a turn discards the unfinished answer and forces the model to reload.

Film starting the model, entering chat, an ordinary reply, switching screens, notification and explicit stop. Demonstrate the optional web search disclosure and off switch separately. The SearXNG worker is local. With search enabled it contacts external providers for query results. Show a separate uncut idle period ending in automatic shutdown. The reviewer decides whether this use of specialUse is accepted.

## Recording safeguards

Use a clean test device, dummy content and a consenting adult speaker. Keep PIN entry, private documents and unrelated notifications out of the footage. Use an external camera if secure display protection hides the app in a screen recording. Keep production protections enabled. Include the relevant video timestamps with each declaration. Check permissions, timeout handling and the exact notification actions on the installed build before submitting this wording.

For all dataSync jobs, check the [shared Android 15+ background timeout](https://developer.android.com/develop/background-work/services/fgs/timeout) and prompt shutdown on the installed release. Check [service types](https://developer.android.com/develop/background-work/services/fgs/service-types) against the merged manifest. If conversion becomes a separate long-running media task, reassess its type.

[Google Play foreground service guidance](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en)
