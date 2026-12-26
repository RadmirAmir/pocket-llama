# Pocket Llama · Android foreground service declarations

Release 4.1.1 (48), dev.pocketllama. Use the applicable entries in the Play Console foreground services form. Each use case requires reviewer-accessible footage of the installed app. No footage or URL is included in this document.

## Microphone · RecorderService

The user starts recording in Recordings and grants microphone permission. The notification stays visible during the session and the user can stop recording. The app writes audio to encrypted local storage. Delaying capture would lose the beginning of the meeting. Interrupting capture would irreversibly lose speech while the screen is off. Voice enrollment runs with the screen open.

Film the Record action, permission prompt, microphone indicator, time counter, notification, pause and stop. Open the saved recording and show that the microphone indicator disappears.

## Data sync · ModelDownloadService

The user selects a specific language model in Settings and starts downloading it. The transfer checks the selected model against its expected hash before it becomes available. A delayed transfer blocks the requested chat. Interrupted transfers must finish before loading the model. This task is never a scheduled synchronization.

Film the selected model, size, download confirmation, notification, progress and cancellation. Restart and show completion.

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

Film starting the model, entering chat, an ordinary reply, switching screens, notification and explicit stop. Show a separate uncut idle period ending in automatic shutdown. The reviewer decides whether this use of specialUse is accepted.

## Recording safeguards

Use a clean test device, dummy content and a consenting adult speaker. Keep PIN entry, private documents and unrelated notifications out of the footage. Use an external camera if secure display protection hides the app in a screen recording. Keep production protections enabled. Include the relevant video timestamps with each declaration. Check permissions, timeout handling and the exact notification actions on the installed build before submitting this wording.

[Google Play foreground service guidance](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en)
