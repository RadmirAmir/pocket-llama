# Pocket Llama 4.1.0 · Google Play listing draft

## App name

Pocket Llama — On-device AI

## Short description

Follow a live transcript, listen to meeting highlights and scan pages offline

## Full description

Who said they’d send the estimate, and when? Record the meeting with Pocket Llama. Tap a line in the transcript to hear the original words. On the way home, listen to the highlights.

Record and transcribe

Pocket recognizes English and Russian speech on your phone. With automatic speaker detection, words and speaker numbers appear below the waveform as you record. If your phone falls behind, recording continues. You can transcribe the saved audio later.

Correct the text, add names and open Key excerpts to see quotes without a chat model. For detailed notes with decisions and tasks, choose a chat model separately. Check names and deadlines against the recording, especially if people talked over one another.

Listen to the highlights

Tap Listen to summary or paste your own text into Read aloud. Choose a voice and adjust the speed. If playback stutters, stop it and try Pokka.

To create a personal voice profile, use 3–5 seconds of clear speech. Use your own voice or get the speaker’s permission. Listen to the preview before saving. Pronunciation and voice similarity can vary. You can delete the profile at any time.

Scan documents

Photograph a page or open a PDF. The built-in scanner reads English and Russian. Correct the text and save a searchable PDF. Optional downloads include OpenOCRv2 (39 MB) for multilingual text and OvisOCR3 (735 MB) for page layout and tables. Check amounts against the original before exporting tables to XLSX.

Take notes and chat

Jot down ideas, pin important notes and search their full text. For chat and detailed summaries, download a model from the catalog or import a compatible GGUF file. After setup, chat works offline. Enable Personal knowledge for answers with links to notes, transcripts and scans. This tool needs a separate search model.

Privacy and connectivity

Pocket encrypts recordings, notes, documents, conversations and your voice profile on your phone. You unlock the app with a six-digit PIN. There is no cloud PIN recovery.

Model downloads and video imports by URL need an internet connection. Web search is off by default in each new chat. If you enable it, external search services receive queries written by the model. Queries may include details from the conversation, attachments and your personal knowledge base.

You need Android 10 or later with a 64-bit ARM operating system. The Google Play app bundle is about 1.82 GB. The download size varies by device. Allow extra space for installation, model setup and personal files.

## What’s new in 4.1.0

With automatic speaker detection, the transcript and speaker numbers now appear as you record. ZONOS3-Mini can start playback while it generates a phrase. The scanner adds optional OpenOCRv2 for text and OvisOCR3 for tables. LFM3 1.7B and Gemma 4 E2B are available for manual selection in the chat catalog.

---

## Before publication · internal checklist

- Check the name, controls and screenshots against the installed `dev.pocketllama` 4.1.0 (47) build. Prepare the icon, feature graphic and localized screenshots using sample data. The Play profile excludes Surya.
- Verify signing and redistribution rights. Measure the download and installed sizes on the internal track. The 1.82 GB figure is the AAB file size. Complete [physical phone checks](RELEASE.md#acceptance-before-production), including upgrades, offline first use, heat and low memory.
- Supply the publisher identity, support email and public privacy policy URL. Review Data safety, permissions, content rating and app access instructions for a locally created PIN.
- Configure and test voluntary reporting from chat, summaries and read-aloud. Disclose the recipient, data sent and retention period. Verify complaint handling, safeguards against restricted generation and voice consent.
- Copy only the contents of the first four sections into Play Console. [Google Play’s listing limits](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en) are 30 characters for the name, 80 for the short description and 4,000 for the full description. [Release notes](https://support.google.com/googleplay/android-developer/answer/9859348?hl=en) allow 500 Unicode characters per language.
