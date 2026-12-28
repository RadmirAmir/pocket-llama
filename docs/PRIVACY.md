# Pocket Llama privacy policy

Effective December 28, 2026 for Pocket Llama Community 4.1.3 on Android. The [Play edition has its own privacy policy](https://pocket-llama-privacy.sacredjewel4.chatgpt.site/privacy). Maintained by [RadmirAmir](https://github.com/RadmirAmir). For support or questions about how to remove local data, use the [project support page](https://github.com/RadmirAmir/pocket-llama/issues). Questions posted there are public. Do not include a PIN, documents, recordings, voice profiles or private conversations. GitHub handles account and issue data under its [privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

## Processing on the phone

Pocket records or imports audio at your request. It recognizes Russian and English speech with GigaAM or 37 languages with optional TinyASR packs, groups speakers, reads photographs, generates summaries and chat replies, and reads text aloud locally. Key excerpts can select quotations on the device without downloading a chat model. For a detailed summary a local language model helps select source passages. Pocket can index saved notes, transcripts and OCR text for local search. No cloud inference account, ad SDK, automatic analytics or automatic crash reporting is included.

During a recording, the app can process speech continuously to prepare a draft transcript and estimate who spoke when. The audio and the draft stay on the device. Speaker numbers distinguish voices within the recording and are estimates. The app does not send a speaker directory to a server.

The microphone is used for recording and for making a personal voice. The camera is used to scan documents. Android's picker lets you select files or export destinations. A cloud-backed picker or sharing destination can transfer the files you select. Notifications and foreground services let you monitor recordings, downloads and other work you start. Some tasks can continue with the interface locked.

**My voice** asks you to confirm that you own the voice or have permission. A microphone sample or a short excerpt from a chosen recording is processed locally. The enrollment flow holds the sample and proposed profile in memory. Saving stores one encrypted voice profile that can reproduce aspects of a voice. Replacing or deleting the profile leaves the original recording intact. Deleting the source recording does not delete the separately saved profile. Use the voice controls to remove it.

## Stored data and access

Pocket protects its private audio and image files, chats, transcripts, notes and saved voice profile using local encryption, Android Keystore and encrypted databases. The six-digit PIN controls access. The UI is covered when you leave. By default, someone holding your unlocked phone can return without the PIN for one minute. The setting also offers immediate locking, 30 seconds and five minutes. Screen off, manual lock or process death ends the return window.

The optional knowledge index includes copies of passages, full-text search data, vectors and a bounded cache of query hashes and vectors. Edits and deletions are reconciled before retrieval. Clearing the index keeps original materials. Earlier chats and summaries can retain quotations after an original is removed. The embedded search tool has no external network listener.

Deleting app data or uninstalling can permanently remove access to the encrypted vault. Android app backup is disabled and there is no cloud PIN reset. Different package IDs have separate data. Exported files and clipboard copies leave Pocket's protection. You control those copies through their destinations.

## Network activity you initiate

| Action | Information that can leave the device |
| --- | --- |
| Download a model or refresh a configured catalog | The provider receives the requested address, ordinary connection metadata and IP address. Choosing a TinyASR language pack or an optional OCR or chat model sends file requests to Hugging Face and its delivery providers. This does not upload a scan or conversation. Downloading EmbeddingGemma does not transmit passages, queries or vectors. |
| Import a video URL | The video service and its media hosts receive the requests needed to fetch the selected item, including its URL, the device IP address and client headers. Audio processing takes place on the device. |
| Enable Web search in Chat and ask a question | Embedded SearXNG queries Bing and Wikipedia for general searches, and Google News or Bing News for news. Providers see the public IP address and model-written queries. These can contain personal details from chat, attachments, earlier tool results and retrieved private passages. Whole files and complete chat histories are not attached automatically. |
| Open a source, share or export | The browser, destination app or chosen provider receives the link or the content you select. Its own storage and network rules apply. |
| Enable the LAN API | Clients with the API token can query the active language model over HTTP. This optional interface has no TLS and gives no direct access to recording or document databases. Use only on a trusted network. |

Web search starts off, requires native confirmation and resets for a new chat or a locked session. Permission to use personal knowledge is separate. Enabling both tools can make information from private passages part of an Internet query. Search queries, results and tool activity can be retained in encrypted chat history. Providers can retain requests under their own policies. Opening linked pages is a separate action.

## Removal and reports

You can delete notes, recordings, scans, chat histories and personal voice profiles from the corresponding screens. Delete exported copies separately in their destination. Clearing Android app storage removes the local vault and settings for this package. There is no Pocket cloud account or cloud copy of that vault for the developer to delete.

The Community edition has no configured report receiver. Opening the feedback dialog in Community does not transmit content. For the Play edition, the [separate policy](https://pocket-llama-privacy.sacredjewel4.chatgpt.site/privacy) covers voluntary reports, reviewers, retention periods and deletion requests.
