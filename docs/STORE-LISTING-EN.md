# Pocket Llama 4.1.3 · Google Play listing draft

## App name

Pocket Llama — On-device AI

## Short description

Follow a live transcript, listen to meeting highlights and scan pages offline

## Full description

Who said they’d send the estimate, and when? With everyone’s permission, record the meeting in Pocket Llama. Tap a line in the transcript to hear the original words. On the way home, listen to the highlights.

Record and transcribe

Pocket recognizes English and Russian speech on your phone. Follow the draft transcript as you record or import an audio file from your device. If your phone falls behind, recording continues. To tell speakers apart, run speaker detection on the saved recording. The labels are estimates.

Correct the text, add names and open Key excerpts to see quotes without a chat model. For detailed notes with decisions and tasks, choose a chat model separately. Check names and deadlines against the recording, especially if people talked over one another.

Transcribe video from a link

Paste or share an HTTPS link. For supported YouTube videos, Pocket uses the bundled yt-dlp to download audio, then transcribes speech on your phone. You need rights to the material and the service’s permission for automated downloads. The site and its delivery network see your request and IP address. You can also choose a local file. Optional MP4 export leaves a copy in Downloads outside the encrypted vault.

Listen to the highlights

Tap Listen to summary or paste your own text into Read aloud. Choose a voice and adjust the speed. If playback stutters, stop it and try Pokka.

To set up My voice, confirm your consent and read a short phrase into the microphone in your own voice. Listen to the preview before saving. The voice is synthetic and pronunciation can vary. You can delete the profile at any time.

Scan documents

Photograph a page or open a PDF. The built-in scanner reads English and Russian. Correct the text and save a searchable PDF. Optional downloads include OpenOCRv2 (39 MB) for multilingual text and OvisOCR3 (735 MB) for page layout and tables. Check amounts against the original before exporting tables to XLSX.

Take notes and chat

Jot down ideas, pin important notes and search their full text. Once you install a language model, chat and detailed summaries work offline. Enable Personal knowledge for answers with links to notes, transcripts and scans.

For a question that needs online sources, enable web search in chat. While it’s on, the model can send search queries to external providers. They see your IP address. Queries can include details from your chat, files and personal knowledge. Turn search off for private conversations. Check the linked sources before relying on an answer.

Choose your models

In Settings → Models, check free space, sources and licenses. Download a chat and scanner kit or choose models individually. Up to two chat models can download at once. Others wait in a queue. You can pause and resume downloads or import your own compatible GGUF for chat. Personal knowledge uses EmbeddingGemma 300M. Separate Gemma terms apply when you download or import this model.

Privacy and connectivity

Pocket encrypts recordings, notes, documents, conversations and your voice profile on your phone. You unlock the app with a six-digit PIN. There is no cloud PIN recovery.

Internet access is needed for web search, link downloads, optional model downloads and reports. Reports are voluntary. They include the type of problem, the feature you used, the app version and a random receipt number. The server records when the report arrives. Reports exclude your text and audio.

Settings includes component licenses and a free offline ZIP export of the source code for the SearXNG search worker. You can save it even with web search turned off.

You need Android 10 or later with a 64-bit ARM operating system. Speech and scanning models are included in the initial download. Allow extra space for installation, optional models and personal files.

## What’s new in 4.1.3

The new Models section in Settings brings together chat and scanner kits, Personal knowledge setup and imports of your own files. Two chat models can download at the same time. You can pause one download or the entire chat queue and resume each model separately. Transcribe supported YouTube videos from one link with optional MP4 export. Import requires permission from the creator and the service.

---

## Before publication · internal checklist

- **Hold publication.** Permission for automated YouTube downloads and export in a commercial app remains unverified. Document the [required permissions and access review](PLAY-VIDEO.md#release-checks) before submission.
- The publisher is Radmir Amirov. Use [neftesputnik@gmail.com](mailto:neftesputnik@gmail.com) for support. On a test phone, verify the [privacy policy](https://pocket-llama-privacy.sacredjewel4.chatgpt.site/privacy) and test the [report receiver](https://pocket-llama-privacy.sacredjewel4.chatgpt.site/v1/flags) through the app. Enter only the policy page in the Play Console privacy policy field.
- Match the listing and sample screenshots to installed `dev.pocketllama` 4.1.3 (50). Follow the [Play Console checklist in Russian](PLAY-CONSOLE-RU.md) and [physical phone checks](RELEASE.md#acceptance-before-production).
- The revised 4.1.3 policy is local only. Before distribution, update the existing public page with both languages and confirm the disclosures match the installed app. Verify the report receiver. Test the payload, review procedure, retention, voice consent and generation safeguards before release.
- Copy only the contents of the first four sections into Play Console. [Google Play’s listing limits](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en) are 30 characters for the name, 80 for the short description and 4,000 for the full description. [Release notes](https://support.google.com/googleplay/android-developer/answer/9859348?hl=en) allow 500 Unicode characters per language.
