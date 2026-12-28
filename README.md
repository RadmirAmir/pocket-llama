<p align="center"><b>English</b> · <a href="README-RU.md">Русский</a></p>

[![Pocket Llama 4.1.3. Transcribe audio and video in 37 languages on your phone.](docs/media/cover-en.svg)](https://github.com/RadmirAmir/pocket-llama/releases/tag/v4.1.3)

<h1 align="center">Download Pocket&nbsp;Llama&nbsp;4.1.3</h1>

<p align="center"><b><a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-community-arm64.apk">↓ Community APK</a>　·　<a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-play-arm64.apk">↓ Play APK</a></b><br>Android 10+ · ARM64 · About 2 GB per APK<br>Free · No ads or account · English and Russian interface</p>

<p align="center"><a href="docs/GETTING-STARTED.md">Get started</a> · <a href="https://github.com/RadmirAmir/pocket-llama/releases/tag/v4.1.3">Release notes</a> · <a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/SHA256SUMS.txt">SHA-256</a> · <a href="docs/SECURITY.md">Privacy</a></p>

**Already using 4.0 or 4.1 from GitHub?** Choose **Community** and tap **Update**. Both downloads are APK files hosted on GitHub. **Play** installs separately with its own PIN and vault. Your recordings stay in the original app. If you use 0.13.4, [check compatibility](docs/GETTING-STARTED.md#updates-and-existing-installations) before installing Play.

## Transcribe an interview in its original language

Use the built-in **GigaAM v4** for English and Russian. Choose **TinyASR** for fast transcription in 37 languages. A Turkish interview, for example, needs just one 31 MB language pack. Your phone does the transcription.

1. Open **Settings → Models → Speech recognition**. Pick from 18 language packs. You can download two at once.
2. Import audio, paste a supported video link or choose **Transcribe again** on a saved recording. Select the language you hear. Link imports require internet access and permission to download the media.
3. Enable speaker detection. Tap a line in the transcript to hear the original audio.

Recording, transcription, read-aloud, notes and basic scanning work in airplane mode once the models are ready. Download or import a separate language model for chat and detailed summaries.

## Who promised what, and when?

[While you record](docs/STREAMING-ASR.md), GigaAM v4 shows a draft in English or Russian. With automatic speaker detection, **Community** adds live speaker labels using FASTDIAR Medium. In **Play**, run [speaker detection](docs/DIARIZATION.md) on the saved recording. If your phone falls behind, recording continues. Labels can be wrong when people talk over one another.

Here’s how a discussion about a photo exhibition can turn into meeting notes.

| From a sample transcript | In the meeting notes |
| --- | --- |
| “We decided to open the exhibition on Friday at 6 in the evening.” | **Decision** · Friday at 6 pm |
| “I will prepare the poster by Wednesday and send it to the library.” | **Task** · Speaker 2 · by Wednesday |
| “I will check the lighting in the room by Thursday.” | **Task** · Speaker 1 · by Thursday |

Open **Summary → Key excerpts** on a recording or video for quotes without a chat model. Tap a quote number to check its context. For decisions and tasks like those above, choose a chat model and tap **Create summary**. Check dates and names against the recording. The model can miss indirect commitments.

### Listen to the highlights

Tap **Listen to summary** or paste text into **Recordings → Read aloud**. **ZONOS3 · Auto** can start playing while the rest of a phrase is still being generated. It uses Pokka for standard voices when resources are limited. If playback stutters, stop it and choose **Pokka**.

Create [your own voice](docs/ZONOS.md) on the phone from 3–5 seconds of clear speech. Use your voice or get the speaker’s permission. Listen before saving. Your 4.0 profile still plays through Pokka.

## From a paper receipt to a chat answer

<table>
  <tr><th>Record</th><th>Chat</th><th>Scan</th></tr>
  <tr>
    <td width="33%"><a href="docs/media/recorder-en.png"><img src="docs/media/recorder-en.png" alt="Pocket recording with a local summary and links to the transcript"></a></td>
    <td width="33%"><a href="docs/media/chat-en.png"><img src="docs/media/chat-en.png" alt="Local chat drafting an invitation to the photo exhibition"></a></td>
    <td width="33%"><a href="docs/media/scanner-en.png"><img src="docs/media/scanner-en.png" alt="Pocket encrypted document library with scan and PDF import controls"></a></td>
  </tr>
</table>

<sub>Version 4.0 screens with sample data. The cover and table illustrate a fictional meeting.</sub>

- **Scanner.** Photograph a page or import a PDF, adjust the crop and export a searchable PDF. PaddleOCR reads English and Russian out of the box. [Optional scanner models](docs/OCR-UPDATE.md) add multilingual text recognition with OpenOCRv2 (39 MB) or page layout and tables with OvisOCR3 (735 MB). Export recognized tables to XLSX.
- **[Notes](docs/NOTES.md).** Write offline, pin important notes, search the full text and recover accidental deletions from the trash.
- **[Personal knowledge base](docs/RAG.md).** Enable it in a chat to find answers in notes, transcripts and scans with links to sources. EmbeddingGemma downloads separately. Search and the encrypted index stay on your phone.

## On your phone

<a href="https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-community-arm64.apk"><img align="right" width="196" src="docs/media/download-4.svg" alt="QR code to download Community 4.1.3"></a>

1. [Download the Community APK](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-community-arm64.apk) or scan the QR code. Install it and set a six-digit PIN on first use.
2. Record a short conversation. After you stop, open **Transcript** and tap a line to play it back.
3. For chat, open **Settings → Models → Chat & text**. Try **Qwen 3.5 · 2B** (1.57 GB) if recommended, or **0.8B** (646 MB) when memory is tight. You can also choose **Gemma 4 · E2B** or import a compatible GGUF. The Community catalog also includes **LFM3 · 1.7B**.

[Device and model guide](docs/COMPATIBILITY.md) · [Installation and tips](docs/GETTING-STARTED.md)

<br clear="right">

### Switch apps without entering your PIN every time

Return within **one minute** by default. Pick immediate locking, 30 seconds, a minute or five minutes in Settings. Screen off, manual lock and process restart always require your PIN.

Recordings, documents and notes are encrypted on your phone. There is no cloud PIN recovery. Exported files leave the vault. Model downloads, URL imports and optional [web search](docs/SEARCH.md) use the network. Web search starts off in new chats. When enabled, a query can include details from your conversation or documents.

## Under the hood

The ARM64 CPU engine can use DOTPROD and I8MM on compatible chips. See the [local preview report in Russian](docs/LOCAL-INFERENCE-RU.md) and [benchmark data](docs/LOCAL-INFERENCE-BENCHMARKS.json) for the chat models, transcription, speech playback and OCR. These tests ran on a Windows PC. We haven’t measured speed, battery use or heat on physical phones.

The main Pocket Llama app uses Apache-2.0. Components and model weights have [separate terms](docs/LICENSING.md). [App source](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-source.zip) · [TinyASR program source, GPL-3.0-or-later](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/TinyASR-source.zip) · [Play search source](https://github.com/RadmirAmir/pocket-llama/releases/download/v4.1.3/PocketLlama-4.1.3-search-source.zip)

[Build](docs/BUILDING.md) · [Contribute](CONTRIBUTING.md) · [Releases](docs/RELEASE.md) · [Preserved 0.13.4](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1) · [Report a bug](https://github.com/RadmirAmir/pocket-llama/issues/new/choose)
