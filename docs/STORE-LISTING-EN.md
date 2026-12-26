# Pocket Llama 4.1.1 · Google Play listing draft

## App name

Pocket Llama — On-device AI

## Short description

Follow a live transcript, listen to meeting highlights and scan pages offline

## Full description

Who said they’d send the estimate, and when? With everyone’s permission, record the meeting in Pocket Llama. Tap a line in the transcript to hear the original words. On the way home, listen to the highlights.

Record and transcribe

Pocket recognizes English and Russian speech on your phone. Follow the draft transcript as you record or import an audio file from your device. If your phone falls behind, recording continues. To tell speakers apart, run speaker detection on the saved recording. The labels are estimates.

Correct the text, add names and open Key excerpts to see quotes without a chat model. For detailed notes with decisions and tasks, choose a chat model separately. Check names and deadlines against the recording, especially if people talked over one another.

Listen to the highlights

Tap Listen to summary or paste your own text into Read aloud. Choose a voice and adjust the speed. If playback stutters, stop it and try Pokka.

To set up My voice, confirm your consent and read a short phrase into the microphone in your own voice. Listen to the preview before saving. The voice is synthetic and pronunciation can vary. You can delete the profile at any time.

Scan documents

Photograph a page or open a PDF. The built-in scanner reads English and Russian. Correct the text and save a searchable PDF. Optional downloads include OpenOCRv2 (39 MB) for multilingual text and OvisOCR3 (735 MB) for page layout and tables. Check amounts against the original before exporting tables to XLSX.

Take notes and chat

Jot down ideas, pin important notes and search their full text. For chat and detailed summaries, download a model from the catalog or import a compatible GGUF file. After setup, chat works offline. Enable Personal knowledge for answers with links to notes, transcripts and scans. This tool needs a separate search model.

Privacy and connectivity

Pocket encrypts recordings, notes, documents, conversations and your voice profile on your phone. You unlock the app with a six-digit PIN. There is no cloud PIN recovery.

You need an internet connection to download optional models or send a report about AI-generated content. Reports are voluntary. They include the type of problem, the feature you used, the app version and a random receipt number. The server records when the report arrives. Reports exclude your text and audio.

You need Android 10 or later with a 64-bit ARM operating system. Speech and scanning models are included in the initial download. Allow extra space for installation, optional models and personal files.

## What’s new in 4.1.1

Follow a draft transcript during recording, then run speaker detection on the saved audio. Set up My voice by reading a phrase into the microphone. You can report a problem with a chat reply, summary or synthetic voice without sending the text or recording.

---

## Before publication · internal checklist

- The publisher is Radmir Amirov. Use [neftesputnik@gmail.com](mailto:neftesputnik@gmail.com) for support. On a test phone, verify the [privacy policy](https://pocket-llama-privacy.sacredjewel4.chatgpt.site/privacy) and test the [report receiver](https://pocket-llama-privacy.sacredjewel4.chatgpt.site/v1/flags) through the app. Enter only the policy page in the Play Console privacy policy field.
- Match the listing and sample screenshots to installed `dev.pocketllama` 4.1.1 (48). Follow the [Play Console checklist in Russian](PLAY-CONSOLE-RU.md) and [physical phone checks](RELEASE.md#acceptance-before-production).
- Use the reporting copy only with a verified working receiver and a matching public privacy policy. Test the payload, review procedure, retention, voice consent and generation safeguards before release.
- Copy only the contents of the first four sections into Play Console. [Google Play’s listing limits](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en) are 30 characters for the name, 80 for the short description and 4,000 for the full description. [Release notes](https://support.google.com/googleplay/android-developer/answer/9859348?hl=en) allow 500 Unicode characters per language.
