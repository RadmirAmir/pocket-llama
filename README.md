<p align="center"><b>English</b> · <a href="README-RU.md">Русский</a></p>

> **[Get Pocket Llama 17.1 for Android](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/PocketLlama-0.17.1-preview.1-arm64.apk)** · [Release notes](docs/RELEASE-NOTES-0.17.1.md) · [Measurements](docs/MOBILE-UPDATE-0.17.1.md) · [Preserved 0.13.4](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1)

> The 0.17.1 preview installs alongside earlier versions with its own vault. Keep any earlier installation that holds data you need.

![Pocket. Your AI. Your phone. Your business. Record conversations, scan documents and think things through offline.](docs/media/hero-en.png)

<h1 align="center">Pocket — Offline AI for Android</h1>

<p align="center">Speech-to-text, meeting summaries, private notes, document OCR and local LLM chat.<br><b>All AI processing happens on your Android phone.</b></p>

<p align="center"><a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/PocketLlama-0.17.1-preview.1-arm64.apk"><b>↓ Download for Android</b></a> · <a href="docs/GETTING-STARTED.md">Get started</a> · <a href="docs/SECURITY.md">Privacy & security</a></p>

<p align="center">Android 10+ · ARM64 · Open source · No account · No ads</p>

<p align="center">Find Pocket useful? <b>Support the project with a star on GitHub.</b></p>

Pocket turns a meeting into a searchable transcript, helps you find a detail in your notes and scans, and reads the summary aloud. It’s a free, open-source Android app. Recordings, notes and documents stay in an encrypted vault on your phone.

From the first launch you can record, transcribe, listen, scan and save notes offline. Try **Key excerpts** on a recording or video to get a short selection of linked quotes. For chat and model-assisted summaries, download or import one compatible GGUF language model.

**On a Galaxy A with 8 GB**, start with Qwen 3.5 2B when Pocket recommends it. If memory is tight, use 0.8B. [How the catalog checks RAM and storage](docs/COMPATIBILITY.md).

## Offline speech-to-text and meeting summaries

Record a meeting, a lecture or a thought. Pocket transcribes English and Russian, groups speakers and lets you search the text. Open **Summary → Key excerpts** for a quick read. With a chat model, **Create summary** can also organize meeting quotes into decisions, tasks and open questions. Tap a source to hear it in context. Check names, dates and missed commitments against the recording.

**GigaAM v4** recognizes English and Russian independently of the interface language. Video takeaways point back to selected passages across the recording. **Update takeaways** reuses the transcript you already have.

## Read aloud and My voice

Open **Recordings → Read aloud**, enter some text and tap **Listen**. On a completed meeting or video summary, tap **Listen to summary**. Bundled Pokka Mini speaks English and Russian. Try a date, a price or a fictional code such as “PIN 0824”. Adjust playback speed from 0.8× to 1.5×.

In **My voice**, record a five-second sample or pick a clip from a saved recording. Use your own voice or one you have permission to use. Preview the result before saving a single encrypted profile. [Voice guide](docs/GETTING-STARTED.md#read-aloud-and-my-voice).

## Private notes you can find again

Capture an idea, a plan or a checklist. Notes save automatically, stay encrypted on your phone and work without a model or internet connection. Search titles and full text, pin what matters, and restore accidentally deleted notes from Trash. The interface supports English and Russian; your own writing stays exactly as you typed it. [Using Notes →](docs/NOTES.md)

## Local LLM chat with GGUF models

Draft a message, work through an idea, or ask for a clearer explanation. Choose a small model from the built-in catalog instead of guessing which file to download. Pocket shows the size and memory requirements, supports pause and resume, and verifies the downloaded file. You can also import your own compatible GGUF.

**No cloud inference service. No account to create.** Your conversation is stored in the app's encrypted vault.

## Ask across your notes, recordings and scans

The local model can refine a search using its results. Agent mode allows up to three tool calls and five planning decisions per answer. Stop the whole exchange from Chat. [How agent mode works →](docs/AGENT.md)

Connect **Tools → Personal knowledge** in Chat. Find an agreement in a transcript, a detail in a scanned document or an idea you wrote weeks ago, then open the cited source. The optional 329 MB EmbeddingGemma model runs on your phone. The search index is encrypted. The tool is off until you connect it. [Set up personal knowledge →](docs/RAG.md)

## Document scanner and offline OCR

Scan a receipt, a page of notes or a document. Adjust the edges, correct the perspective, recognize the text, and find it again later. Add multiple pages, import photos or PDFs, edit the result, and export a searchable PDF.

**Bundled PaddleOCR** uses **Russian and English** by default. Choose **English only** for a receipt with no Cyrillic text. For complex layouts and tables the free community preview also offers Surya OCR 2 as a separate 1.47 GB download after you accept its terms. The Play build omits it.

<table>
  <tr><th>Record</th><th>Chat</th><th>Scan</th></tr>
  <tr>
    <td width="33%"><a href="docs/media/recorder-en.png"><img src="docs/media/recorder-en.png" alt="Pocket recording with a local summary and links to the transcript"></a></td>
    <td width="33%"><a href="docs/media/chat-en.png"><img src="docs/media/chat-en.png" alt="Pocket local chat with a sample project planning conversation"></a></td>
    <td width="33%"><a href="docs/media/scanner-en.png"><img src="docs/media/scanner-en.png" alt="Pocket encrypted document library with scan and PDF import controls"></a></td>
  </tr>
</table>

<sub>Actual English app interfaces rendered with illustrative demo content. The chat and summary examples are not model benchmarks. Native Android system screens are omitted.</sub>

## Privacy and encrypted local storage

| Your data | How Pocket handles it |
| --- | --- |
| Audio, scans and chat | Processed on your device; no automatic upload of personal content |
| Saved content | Encrypted app-managed storage: AES-256-GCM files and SQLCipher databases for transcripts, notes and the search index |
| Encryption keys | Managed through Android Keystore; hardware protection depends on the device |
| Access | Six-digit PIN. The delay after leaving Pocket defaults to one minute and can be set from immediate to five minutes. Screen-off and manual lock require the PIN immediately. |
| Tracking | No advertising SDK, automatic analytics or automatic crash-reporting integration |
| Backups | Android app backup is disabled; there is no cloud account or PIN recovery |

**Optional web search** runs through SearXNG on your phone. With your consent, Bing and Wikipedia receive general queries. News queries use Google News and, if needed, Bing News. Services see your IP address. The local model can include details from chats, attachments or connected knowledge in its queries. Each new chat starts with web search off. [Details →](docs/SEARCH.md)

**Local AI does not mean the app never uses a network.** Model downloads, video imports by URL, opening external pages and anything you explicitly export can contact other services. An optional LAN model API is off by default. The source also supports voluntary, reviewed content reports; no report server is configured in this public preview. Your full vault is never automatically attached to a report. See the [security and network details](docs/SECURITY.md).

## Download and get started

1. **[Download the APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v0.17.1-preview.1/PocketLlama-0.17.1-preview.1-arm64.apk)** on an Android 10+ ARM64 phone. Allow installation from your browser when Android asks.
2. **Create a six-digit PIN.** Choose the interface language and the delay under **Require PIN after leaving Pocket** in Settings.
3. **Open Settings → model catalog.** Start with Pocket's recommendation, download the model and choose **Use**. You can now chat and build model-assisted summaries.
4. **Make it yours.** Write a note, record a thought, scan a page or open Chat. Try the core tools with airplane mode enabled after setup.

[Full user guide and troubleshooting →](docs/GETTING-STARTED.md)

## Android compatibility and memory requirements

Pocket requires **Android 10 or newer with a 64-bit ARM system**. The portable CPU worker targets Snapdragon, MediaTek, Exynos and Tensor without requiring a dedicated NPU. Physical testing on these chipsets is pending.

| Practical starting point¹ | Local chat model | Download | Suggested free storage² |
| --- | --- | --- | --- |
| 6 GB RAM phone | Qwen 3.5 · 0.8B · Q5_K_M | 646 MB | 6 GB |
| 8 GB RAM phone | Qwen 3.5 · 2B · Q5_K_M | 1.57 GB | 6 GB |
| 12 GB RAM phone | Qwen 3.5 · 4B · Q4_K_M | 3.01 GB | 8 GB |

¹ These starting points depend on Android’s memory report, available RAM and free storage. The 4B model is a manual choice. Speed and heat vary across devices.

² A planning allowance for installation and one model, before your recordings and documents. Keep extra space for your content. [Exact catalog gates and platform support →](docs/COMPATIBILITY.md)

**Available:** Android ARM64 preview. **Not currently released:** iOS, desktop, Android x86 or 32-bit Android builds.

## Frequently asked questions

**What works offline?** GigaAM v4, Pokka, PaddleOCR and key excerpts are ready after installation. Chat, model-assisted summaries and personal search work offline after you install their models.

**Is this already on Google Play?** The APK preview is available now. The Play bundle and release workflow are prepared; store publication and phone validation remain.

**Can it make mistakes?** Yes. Check important names, numbers and summaries against the original. Speaker labels are approximate. The previews above illustrate the interface, not guaranteed output quality.

**Can I recover a forgotten PIN?** There is no cloud recovery. Export important content while you have access. Uninstalling or clearing app data removes access to the vault. Exported files are outside Pocket's encryption.

**Already have Pocket?** Preview 0.17.1 installs separately. Vaults stay with each app. Keep your earlier installation if you need its recordings. [Updates and existing installations](docs/GETTING-STARTED.md#updates-and-existing-installations).

## Build from source and contribute

Pocket’s own code is **Apache-2.0**. Pocket uses GigaAM v4, Silero VAD, CAM++, Pokka Mini, PaddleOCR and llama.cpp. Dependencies and weights have their own terms, including the optional Surya and EmbeddingGemma models. [Licensing](docs/LICENSING.md).

[Build from source](docs/BUILDING.md) · [Contribute](CONTRIBUTING.md) · [Release guide](docs/RELEASE.md) · [What has been tested](docs/MOBILE-REVIEW-0.17.md) · [Report a bug](https://github.com/RadmirAmir/pocket-llama/issues/new/choose)

If you want a useful AI that stays on your phone, **star Pocket** and help shape the next release. A helpful bug report includes your phone model, Android version, chosen LLM and steps to reproduce. Please keep private recordings, documents and conversations out of public issues.
