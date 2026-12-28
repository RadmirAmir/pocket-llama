# Your first day with Pocket

> [Pocket Llama 4.1.3](RELEASE-NOTES-4.1.3.md) · Android 10+ · ARM64. [Choose the right APK](#updates-and-existing-installations) to keep your PIN and data.

[← Pocket](../README.md) · [Русский](GETTING-STARTED-RU.md) · [Requirements](COMPATIBILITY.md)

## Install and protect your space

Both APKs are available for manual installation from GitHub.

- **[Community APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-community-arm64.apk)** updates the GitHub 4.0 and 4.1 editions. You can see speaker labels while recording.
- **[Play APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-play-arm64.apk)** installs separately from Community. Run speaker detection on the saved audio. If you still use 0.13.4, choose Community.

You need Android 10 or newer with a 64-bit ARM system. Each APK is about **2 GB**. Use Wi-Fi and leave several extra gigabytes for installation and private copies of the bundled models. Android can keep both versions temporarily during an upgrade. If it reports insufficient storage, free space elsewhere and retry the update. Keep the installed app and its data. You can record, transcribe English and Russian, listen to text and scan pages before downloading any additional models.

Open the APK on your phone and allow installation from the browser or file manager when Android asks. You can turn that installation permission off again afterward. The release includes [SHA-256 checksums](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/SHA256SUMS.txt).

On a fresh install, create and repeat a **six-digit PIN**. There is no account-based recovery. Grant microphone and camera permissions when you want to record or scan.

By default you can return within **one minute** of leaving Pocket without typing your PIN again. In **Settings → Require PIN after leaving Pocket** choose **Immediately**, **30 seconds**, **1 minute** or **5 minutes**. Turning off the screen, choosing **Lock Pocket** or restarting the app process always requires your PIN again. Background recordings remain encrypted.

Choose English or Russian in **Settings → Interface language**. GigaAM v4 recognizes both languages independently of this choice.

The main tabs are **Recordings**, **Scanner**, **Notes**, **Chat** and **Settings**.

## Write a note and find it later

Open **Notes → New note**. Enter a title and text. Wait for **Saved** or use **Done**. Search works across titles and text. Use the pin button for important notes and Checklist for plain-text checkboxes. Deleted notes stay in Trash until you explicitly delete them permanently. Notes need no model or internet. [Full notes guide →](NOTES.md)

## Record → transcribe → remember

1. Start a recording in **Recordings**. With automatic speaker detection, words appear below the waveform after the bundled models load. In Community, a label like **#2** identifies a voice in this recording. The most recent words may still be waiting for a label.
2. Stop the recording. Pocket saves the encrypted audio, then finishes the last words. If the phone is short on memory, gets too hot or falls behind, [live transcription](STREAMING-ASR.md) may stop while recording continues. If there is no transcript, open the saved recording and tap **Transcribe recording**.
3. Open **Transcript** and tap a line to hear the original audio. Correct words and speaker names as needed. Overlapping voices can get the same label. **Copy** includes speaker names, timestamps and your edits.
4. Open **Summary → Key excerpts**. This works without downloading a chat model. To organize meeting quotes into decisions, commitments and open questions, select a language model and choose **Create summary**. Tap a source and its timestamp to check the audio. Owner and date fields depend on cues in the transcript. Check important items for mistakes and omissions.
5. Use **Update takeaways** above an older video summary to reuse the saved transcript. The new result replaces the old one. If you want to keep a paused job, resume that job first or export the completed text.
6. Use the recording menu → **Save to file** for Markdown, SRT subtitles, JSON or WAV.

**Transcribe again** lets you choose the built-in GigaAM v4 or a TinyASR language. Use Nemotron for automatic speaker detection or CAM++ to set a speaker limit. Export any edits you need first. A new pass replaces the transcript, speaker names, corrections and summary. The original audio is preserved. A quiet room, clear speech and a phone placed close to the speakers help recognition.

## Transcribe audio or video in another language

1. Open **Settings → Models → Speech recognition**. Built-in **GigaAM v4** is the default for English and Russian. For **TinyASR** fast mode, pick the language you hear. Turkish and Azerbaijani share a pack. English, Russian and Ukrainian share another.
2. Check the size and source, then tap **Download**. There are 37 languages in 18 packs. Each download is about 31–40 MB. You can download two packs or chat models at once and pause or resume either. Allow space for both the archive and the installed model while it unpacks.
3. Open an audio file or paste a link to a supported video you have permission to download. Select the spoken language. If the pack is missing, tap **Download language pack** in the import form. Pocket keeps your link. Downloading video needs internet access. Transcription runs on your device.
4. Resume interrupted work with the original settings. To change languages, choose **Transcribe again**. The microphone continues to use GigaAM for live transcription.

Removing a pack removes support for every language in it. Saved recordings and transcripts stay on your phone. **License and source code (ZIP)** saves the TinyASR program source offline.

## Read aloud and My voice

1. Open **Recordings → Read aloud**, enter some text and tap **Listen**. For a meeting or video, open its existing summary and tap **Listen to summary**. You can play it without generating it again.
2. Choose a standard voice before playback. For a summary, tap **Voice settings** first. **ZONOS3 · Auto** prefers ZONOS3-Mini, which streams the audio as it generates each phrase. It can use Pokka when resources are limited. If speech stutters or the phone gets warm, stop playback and choose **Pokka**. Leaving Pocket stops playback.
3. Choose a language or let Pocket decide for each phrase. Adjust speed from 0.8× to 1.5×. ZONOS3’s standard voices have a US English accent. Check names, dates and numbers, especially in mixed-language text. For an exact reading, spell out the number.
4. To create a voice, select **Mine** or open a saved recording’s menu and choose **Create voice from recording**. Use 3–5 seconds of clear speech from one person. Confirm it’s your voice or that you have permission before recording or using the clip.
5. Tap **Preview voice**. Listen through to the end before saving a ZONOS3 profile. Saving replaces the one encrypted profile. Cancelling leaves the old one intact.

[Voice profiles](ZONOS.md) use the engine that created them. A 4.0 profile keeps using Pokka. Older app versions cannot play a new ZONOS3 profile. If a personal voice needs more memory, switch to a standard voice and select Pokka. Pocket does not save the standalone reader text or audio it generates.

## Pick a chat model

Open **Settings → Models → Chat & text**. On an 8 GB Galaxy A try 2B if the catalog recommends it. If other apps leave little free memory, try 0.8B. Choose 4B manually when there is enough headroom.

| Model | Download | Best starting use |
| --- | --- | --- |
| Qwen 3.5 · 0.8B | 646 MB | Short questions and simple summaries |
| Qwen 3.5 · 2B | 1.57 GB | A more capable option when memory permits |
| Qwen 3.5 · 4B | 3.01 GB | Choose manually when you have memory to spare |
| LFM3 · 1.7B | 1.05 GB | Community catalog. Manual choice for short text tasks. Check the [model terms](LICENSING.md) before commercial use |
| Gemma 4 · E2B | 3.35 GB | Manual choice for text chat and summaries on devices with more free memory |

Choose **Download**, review the size and confirm **Download**. Wi-Fi is useful for the initial transfer. You can pause and resume a download. Pocket checks the complete file before installation. When finished, choose **Use model**. The catalog applies a conservative CPU profile with a 2,048-token context.

Open **Chat**. If the model is stopped, use the activation control. Wait for **Model ready**, then send a short question. Chat and summaries now work without an internet connection. Try a new chat when changing subjects if a small model loses track of a long conversation.

Already have a compatible model? Open **Settings → Models → My models** and choose **Import your own GGUF**. Check [compatibility and memory requirements](COMPATIBILITY.md) before importing. The supplied catalog is the easiest starting point.

## Background web search

Open **Chat → Tools → Web search** and review the search notice. The local model chooses queries, reads results and can refine its search. Community uses RSS feeds and public APIs. Play uses Exa and may send the query to ReaderFunded if Exa is unavailable, rate-limited or returns no suitable results. Chat shows the steps and source links. The stop button cancels the whole turn. A new conversation starts with web search off. [Search details →](SEARCH.md)

## Search your own materials in Chat

Open **Chat → Tools → Personal knowledge**, download the optional 329 MB search model after reviewing its terms, then enable the switch. Choose **Update index** or ask the first question. Sources link back to notes, OCR pages and transcript times. A new conversation starts with the tool disconnected. Keep Pocket open during indexing. [Full guide →](RAG.md)

## Scan → recognize → find again

Open **Scanner** → **Scan a document** to capture a page, or **Photo or PDF** to import existing pages. Capture several pages into the same document if needed. Adjust the crop, perspective and orientation before recognition.

For offline scanning without extra downloads, select **Recognition → Russian and English** or **English only** for receipts without Cyrillic text. Both use the included PaddleOCR. Tap **Recognize document**, check the amounts against the photo, correct the text and export a searchable PDF.

For [additional modes](OCR-UPDATE.md), select a model in **Recognition**, tap **Download and recognize** and confirm the download. Pocket remembers the choice for that document. The model files come from Hugging Face. The photos and recognized text stay on your phone.

| Mode | One-time download | When to use it |
| --- | ---: | --- |
| OpenOCRv2 · lightweight | 39 MB | Multilingual text with line positions and confidence scores |
| OvisOCR3 · high quality | 735 MB | Reading order, page layout and tables. Check the result under **Tables** before choosing **Export tables to XLSX** |

If the download stops, select the same model and confirm again to resume. Once downloaded, both modes work offline. Save important edits before recognizing the same page again.

Where offered, **Surya OCR 2** adds layout and table-grid refinement. Review its [separate terms](LICENSING.md) before accepting the 1.47 GB download. It is offered for personal, noncommercial use with restrictions on use and output. Existing Surya results remain available.

## Try offline mode

Enable airplane mode. Try recording and transcription, select **Key excerpts**, play the result and scan a page with PaddleOCR. If you installed a chat model, ask a short question in **Chat**. Video imports by URL, new downloads and external links need network access.

## Common questions

| What you see | What to try |
| --- | --- |
| Android says the app is incompatible | Check that the phone runs Android 10+ with a **64-bit ARM OS**. x86 and 32-bit Android packages are not provided. |
| Installation fails | Check free storage and finish the APK download. If Android reports a signature conflict, keep the existing app and obtain an update with a matching signature. |
| Model needs more memory | Close memory-heavy apps and pick a smaller model. Virtual/expanded RAM is not a substitute for the catalog's actual RAM checks. |
| Model download pauses | Keep enough free space and resume from the same catalog entry. Do not rename a partial file. |
| Chat is slow or the phone gets warm | Try 0.8B, shorter messages and the default context. Let the phone cool down. Larger models can take more time and power. |
| No summary yet | Finish transcription and choose Key excerpts. For a model-assisted result select a local chat model in Settings and choose Create summary. |
| OCR or transcript has mistakes | Improve light/audio, adjust crop or orientation, and correct important text manually. |
| PIN forgotten | There is no cloud recovery. Clearing app data or uninstalling removes access to the encrypted vault. |

## Updates and existing installations

To update **Community 4.0 or 4.1 from GitHub**, use the Community APK with the same package, `dev.pocketllama.community`, and signing certificate. Open the new APK and choose **Update**. Keep the existing installation and PIN. Uninstalling or clearing app data removes the vault.

The **Play APK** uses a separate package, `dev.pocketllama`, PIN and encrypted vault. It may conflict with legacy version **0.13.4**, which has the same package ID. If you still need 0.13.4, keep it installed and choose Community.

The legacy personal build (`dev.pocketllama.memoryfix`), builds 17 and 17.1, and Local Preview (`dev.pocketllama.preview.local`) have their own vaults. Recordings, notes and models do not transfer automatically. Keep the earlier app until you have exported what you need.

If Android reports a conflict, check the package and signing identity. Debug builds may use another certificate. Try opening the complete APK with the phone’s file manager. Keep the existing installation if it contains data you need.

Exported files and clipboard text are outside Pocket's encryption. Choose a destination you trust. Android app backup is disabled. There is no automatic cloud backup. See [Privacy & security](SECURITY.md).

Found a bug? [Open an issue](https://github.com/RadmirAmir/pocket-llama/issues/new/choose) with the phone, Android version, model and steps. Use a harmless example instead of attaching private content.
