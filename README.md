<p align="center"><b>English</b> · <a href="README-RU.md">Русский</a></p>

[![Pocket Llama 4.0 for Android. Record a meeting and hear the recap.](docs/media/cover-en.svg)](https://github.com/RadmirAmir/pocket-llama/releases/tag/v4.0.0)

<h1 align="center"><a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v4.0.0/PocketLlama-4.0.0-arm64.apk">↓ Download Pocket Llama 4.0</a></h1>

<p align="center"><b>Android 10+ · ARM64 · APK · 607 MB</b><br>Free · No ads or account · English and Russian</p>

<p align="center"><a href="docs/GETTING-STARTED.md">Get started</a> · <a href="https://github.com/RadmirAmir/pocket-llama/releases/tag/v4.0.0">Release notes</a> · <a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v4.0.0/SHA256SUMS.txt">SHA-256</a> · <a href="docs/SECURITY.md">Privacy</a></p>

**Record a meeting. Hear what everyone agreed to on your way home.** Pocket Llama transcribes speech, picks key quotes and reads them aloud. The recorder, voice reader, notes and scanner work in airplane mode. Choose a separate model for chat and detailed summaries.

> **Already using Pocket Llama?** Keep your earlier app. Version 4.0 installs alongside it with its own PIN and encrypted storage. Your data stays with the original installation. [How to switch safely](docs/GETTING-STARTED.md#updates-and-existing-installations)

## Who promised what, and when?

Take a conversation about a photo exhibition. The summary keeps the opening date, assigns deadlines to the right speakers and leaves the budget question open.

| From a sample transcript | In the meeting notes |
| --- | --- |
| “We decided to open the exhibition on Friday at 6 in the evening.” | **Decision** · Friday at 6 pm |
| “I will prepare the poster by Wednesday and send it to the library.” | **Task** · Speaker 2 · by Wednesday |
| “I will check the lighting in the room by Thursday.” | **Task** · Speaker 1 · by Thursday |

Open **Key excerpts** in a recording or video. GigaAM v4 transcribes the audio and Pocket picks quotes without a chat model. Tap a quote number to check its context. For detailed notes with tasks, choose a model in the catalog. Indirect commitments can be missed, especially in English.

### Listen in your own voice

Tap **Listen to summary** or open **Recordings → Read aloud** to paste any text. Pokka Mini handles English and Russian, including dates, prices and codes. Choose one of four voices and a speed between 0.8× and 1.5×.

**My voice** can clone a voice locally from 3–5 seconds of clear speech. Listen before saving the profile. Use your own voice or get the speaker’s permission.

## From a paper receipt to a chat answer

<table>
  <tr><th>Record</th><th>Chat</th><th>Scan</th></tr>
  <tr>
    <td width="33%"><a href="docs/media/recorder-en.png"><img src="docs/media/recorder-en.png" alt="Pocket recording with a local summary and links to the transcript"></a></td>
    <td width="33%"><a href="docs/media/chat-en.png"><img src="docs/media/chat-en.png" alt="Pocket local chat with a sample project planning conversation"></a></td>
    <td width="33%"><a href="docs/media/scanner-en.png"><img src="docs/media/scanner-en.png" alt="Pocket encrypted document library with scan and PDF import controls"></a></td>
  </tr>
</table>

<sub>App screens with sample data. The table above uses quotes from a synthetic meeting with condensed results.</sub>

- **Scanner.** Photograph a page or import a PDF. Adjust the perspective, extract text and save a searchable PDF. Built-in PaddleOCR reads mixed English and Russian pages. Select English only for English receipts. For complex tables, optional Surya OCR 2 has a separate download and [terms](docs/LICENSING.md).
- **[Notes](docs/NOTES.md).** Write offline, pin important notes, search the full text and recover accidental deletions from the trash.
- **[Personal knowledge base](docs/RAG.md).** Enable it in a chat to find answers in notes, transcripts and scans with links to sources. EmbeddingGemma downloads separately. Search and the encrypted index stay on your phone.

## On your phone

<a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v4.0.0/PocketLlama-4.0.0-arm64.apk"><img align="right" width="162" src="docs/media/download-4.svg" alt="QR code to download the 4.0.0 APK"></a>

1. [Download the APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.0.0/PocketLlama-4.0.0-arm64.apk) or scan the QR code. Install the file and set a six-digit PIN.
2. Record a short phrase. Transcribe it and listen offline.
3. For chat, open the model catalog in Settings. On an **8 GB Galaxy A**, try Qwen3.5 **2B** (1.57 GB) if recommended. Choose **0.8B** (646 MB) when free memory is limited. You can also import a compatible GGUF.

[Device and model guide](docs/COMPATIBILITY.md) · [Installation and tips](docs/GETTING-STARTED.md)

<br clear="right">

### Switch apps without entering your PIN every time

Return within **one minute** by default. Pick immediate locking, 30 seconds, a minute or five minutes in Settings. Screen off, manual lock and process restart always require your PIN.

Recordings, documents and notes are encrypted on your phone. There is no cloud PIN recovery. Exported files leave the vault. Model downloads, URL imports and optional [web search](docs/SEARCH.md) use the network. Web search starts off in new chats. When enabled, a query can include details from your conversation or documents.

## Under the hood

Portable ARM64 CPU inference can use DOTPROD and I8MM on compatible chips. Read the [model comparison](docs/MOBILE-MODELS-0.17.md), [quality measurements](docs/MOBILE-UPDATE-0.17.1.md) and [architecture review](docs/MOBILE-REVIEW-0.17.md). These are host and emulator tests. Galaxy A speed and thermals remain unmeasured. This release is available on GitHub. Google Play publication is pending.

Pocket Llama code is Apache-2.0. Components and model weights have [separate terms](docs/LICENSING.md).

[Build](docs/BUILDING.md) · [Contribute](CONTRIBUTING.md) · [Releases](docs/RELEASE.md) · [Preserved 0.13.4](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1) · [Report a bug](https://github.com/RadmirAmir/pocket-llama/issues/new/choose)
