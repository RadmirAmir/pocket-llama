# Your first day with Pocket

> [Pocket Llama 17.1](RELEASE-NOTES-0.17.1.md) · Android 10+ · ARM64. The preview has a separate vault. Keep your existing installation.

[← Pocket](../README.md) · [Русский](GETTING-STARTED-RU.md) · [Requirements](COMPATIBILITY.md)

## Install and protect your space

Download **[PocketLlama-0.17.1-preview.1-arm64.apk](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/PocketLlama-0.17.1-preview.1-arm64.apk)**. You need Android 10 or newer with a 64-bit ARM system. The APK includes GigaAM v4, Pokka Mini and PaddleOCR.

Open it on your phone and allow installation from the browser or file manager when Android asks. You can turn that installation permission off again afterward. The `.aab` file is for Play publishers and cannot be installed directly like an APK. The release includes [SHA-256 checksums](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/SHA256SUMS.txt).

On first launch, create and repeat a **six-digit PIN**. There is no account-based recovery. Grant microphone and camera permissions when you want to record or scan.

By default you can return within **one minute** of leaving Pocket without typing your PIN again. In **Settings → Require PIN after leaving Pocket** choose **Immediately**, **30 seconds**, **1 minute** or **5 minutes**. Turning off the screen, choosing **Lock Pocket** or restarting the app process always requires your PIN again. Background recordings remain encrypted.

Choose English or Russian in **Settings → Interface language**. GigaAM v4 recognizes both independently of this choice. To switch a partial transcript from a legacy engine, restart transcription explicitly.

The main tabs are **Recordings**, **Scanner**, **Notes**, **Chat** and **Settings**.

## Write a note and find it later

Open **Notes → New note**. Enter a title and text; wait for **Saved** or use **Done**. Search works across titles and text. Use the pin button for important notes and Checklist for plain-text checkboxes. Deleted notes stay in Trash until you explicitly delete them permanently. Notes need no model or internet. [Full notes guide →](NOTES.md)

## Record → transcribe → remember

1. On **Recordings**, start a recording. Pause or finish it using the recording controls.
2. Open the saved recording and choose **Transcribe recording**. On first use Pocket prepares the bundled models. Transcription runs on the saved recording.
3. Open **Transcript** to read the timestamped text. You can correct words and speaker names. Speaker detection is approximate. The **Copy** button copies the complete transcript, with speaker names, timestamps and your corrections.
4. Open **Summary → Key excerpts**. This works without downloading a chat model. To organize meeting quotes into decisions, commitments and open questions, select a language model and choose **Create summary**. Tap a source and its timestamp to check the audio. Owner and date fields depend on cues in the transcript. Check important items for mistakes and omissions.
5. Use **Update takeaways** above an older video summary to reuse the saved transcript. The new result replaces the old one. If you want to keep a paused job, resume that job first or export the completed text.
6. Use the recording menu → **Save to file** for Markdown, SRT subtitles, JSON or WAV.

Keep the original recording until you have checked important details. A quiet room, clear speech and a phone placed close to the speakers help recognition.

## Read aloud and My voice

1. Open **Recordings → Read aloud**, enter some text and tap **Listen**. For a meeting or video, open its existing summary and tap **Listen to summary**. You can play it without generating it again.
2. Choose a language or let Pocket decide for each phrase. Short codes and names may need a manual selection. Playback runs at 0.8× to 1.5× and stops when you leave Pocket. To read a code digit by digit, give it a label such as “code 0824”.
3. Open **My voice** and read the displayed phrase into the microphone for five seconds. Alternatively, open a saved recording’s menu, choose **Create voice from recording**, and preview a 3–5 second excerpt. Adjust the start until you hear one clear speaker.
4. Confirm you own the voice or have permission to use it. Tap **Preview voice** before saving. Pocket stores one encrypted profile. Replacing or deleting the profile leaves the original recording in your library.

The reader works on a copy. It keeps leading zeroes in codes such as “0042”. Check ambiguous fractions, names, stress and abbreviations. For an exact reading of a price or date, spell it out. Pocket does not save the standalone reader text or the audio it synthesizes.

## Pick a chat model

Open the model catalog in **Settings**. On an 8 GB Galaxy A try 2B if the catalog recommends it. If other apps leave little free memory, try 0.8B. Choose 4B manually when there is enough headroom.

| Model | Download | Best starting use |
| --- | --- | --- |
| Qwen 3.5 · 0.8B | 646 MB | Short questions and simple summaries |
| Qwen 3.5 · 2B | 1.57 GB | A more capable option when memory permits |
| Qwen 3.5 · 4B | 3.01 GB | Higher memory budget; can be slower and warmer |

Choose **Download**, review the size and confirm **Download**. Wi-Fi is useful for the initial transfer. You can pause and resume; the app verifies the complete file before installing it. When finished, choose **Use model**. The catalog applies a conservative CPU profile with a 2,048-token context.

Open **Chat**. If the model is stopped, use the activation control. Wait for **Model ready**, then send a short question. Chat and summaries now work without an internet connection. Smaller models can lose track of long conversations; start a new chat when you change subjects.

Already have a compatible model? Use **Import your own GGUF** in Settings. Compatibility and memory still matter; an arbitrary GGUF or image model is not guaranteed to work. The supplied catalog is the easiest starting point.

## Background web search

Open **Chat → Tools → Web search** and review the search notice. The local model chooses queries, reads results and can refine its search. RSS feeds and public APIs run in the background; actions and source links appear in Chat. The stop button cancels the whole turn. A new conversation starts with web search off. [Search details →](SEARCH.md)

## Search your own materials in Chat

Open **Chat → Tools → Personal knowledge**, download the optional 329 MB search model after reviewing its terms, then enable the switch. Choose **Update index** or ask the first question. Sources link back to notes, OCR pages and transcript times. A new conversation starts with the tool disconnected. Keep Pocket open during indexing. [Full guide →](RAG.md)

## Scan → recognize → find again

Open **Scanner** → **Scan a document** to capture a page, or **Photo or PDF** to import existing pages. Capture several pages into the same document if needed. Adjust the crop, perspective and orientation before recognition.

Keep **Russian and English** for mixed pages. Try **English only** for English receipts with no Cyrillic text. Choose **Recognize document**. Both PaddleOCR options work without downloads. Check amounts against the photo, correct the text and export a searchable PDF if needed. Flat, evenly lit pages work best.

Select **Surya OCR 2** inside a document for page layout, reading order, tables and optional table-grid refinement. First setup shows the complete model terms; accepting starts a resumable 1.47 GB model download. Once prepared, recognition runs offline; photos and text are never uploaded. Surya is offered for personal, noncommercial use, subject to its use restrictions and output license terms. PaddleOCR remains available without this download. The Play profile omits Surya.

## Try offline mode

Enable airplane mode. Try recording and transcription, select **Key excerpts**, play the result and scan a page. If you installed a chat model, ask a short question in **Chat**. Video imports by URL, new downloads and external links need network access.

## Common questions

| What you see | What to try |
| --- | --- |
| Android says the app is incompatible | Check Android 10+ and a **64-bit ARM OS**, not just a 64-bit chip. x86 and 32-bit Android packages are not provided. |
| Installation fails | Check free storage and finish the APK download. If Android reports a signature conflict, keep the existing app and obtain an update signed for it; do not uninstall a vault you still need. |
| Model needs more memory | Close memory-heavy apps and pick a smaller model. Virtual/expanded RAM is not a substitute for the catalog's actual RAM checks. |
| Model download pauses | Keep enough free space and resume from the same catalog entry. Do not rename a partial file. |
| Chat is slow or the phone gets warm | Try 0.8B, shorter messages and the default context. Give a warm phone time to cool; larger models cost more time and power. |
| No summary yet | Finish transcription and choose Key excerpts. For a model-assisted result select a local chat model in Settings and choose Create summary. |
| OCR or transcript has mistakes | Improve light/audio, adjust crop or orientation, and correct important text manually. |
| Video import stops at `video/runtime-id.txt` | Update community to 0.9.3 or newer, then open the same record and choose **Retry import**. This fixes the missing video bundle marker in 0.9.2. |
| PIN forgotten | No cloud recovery exists. Clearing app data or uninstalling loses vault access; it does not recover your content. |

## Updates and existing installations

If Android only shows **“App not installed”**, try opening the downloaded APK through the phone's built-in file manager. For the previous 0.9.0 release, a [small local installer helper](../tools/community-installer/README.md) can verify the community APK and show Android's detailed error, including version or signature conflicts. It has no network permission and does not uninstall existing apps or access their vaults.

**Pocket Llama 17.1** uses the separate application ID `dev.pocketllama.preview.mobile171` and a test signature. Pocket Llama 17 uses `dev.pocketllama.preview.mobile17`. The preserved 0.13.4 package uses `dev.pocketllama`. The legacy personal build uses `dev.pocketllama.memoryfix`. Each package owns a separate encrypted vault. Preview 0.17.1 does not automatically migrate earlier content or downloaded models. Keep your older installation.

An in-place update needs the same package ID and signing identity. Self-built debug APKs, CI debug APKs and maintainer-signed releases may use different certificates. Export important content while you still have access before changing installation channels. A normal compatible update preserves app data; uninstalling does not.

Exported files and clipboard text are outside Pocket's encryption. Choose a destination you trust. Android app backup is disabled; there is no automatic cloud backup. See [Privacy & security](SECURITY.md).

Found a bug? [Open an issue](https://github.com/RadmirAmir/pocket-llama/issues/new/choose) with the phone, Android version, model and steps. Use a harmless example instead of attaching private content.
