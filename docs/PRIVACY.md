# Pocket Llama privacy policy draft

This draft covers Pocket Llama 4.0.0 for Android. Before publication on Google Play the publisher must name the organization responsible for the app, its support and deletion contacts, the effective date, and the actual reporting operator, safeguards, purpose and retention period. The GitHub edition has no reporting endpoint.

## Processing on the phone

Pocket records or imports audio at your request. It recognizes Russian and English speech, groups speakers, reads photographs, generates summaries and chat replies, and reads text aloud locally. Key excerpts can select quotations on the device without downloading a chat model. For a detailed summary a local language model helps select source passages. Pocket can index saved notes, transcripts and OCR text for local search. No cloud inference account, ad SDK, automatic analytics or automatic crash reporting is included.

The microphone is used for recording and for making a personal voice. The camera is used to scan documents. Android's picker lets you select files or export destinations. A cloud-backed picker or sharing destination can transfer the files you select. Notifications and foreground services let you monitor recordings, downloads and other work you start. Some tasks can continue with the interface locked.

**My voice** asks you to confirm that you own the voice or have permission. A microphone sample or a short excerpt from a chosen recording is processed locally. The enrollment flow holds the sample and proposed profile in memory. Saving stores one encrypted voice profile that can reproduce aspects of a voice. Replacing or deleting the profile leaves the original recording intact. Deleting the source recording does not delete the separately saved profile. Use the voice controls to remove it.

## Stored data and access

Pocket protects its private audio and image files, chats, transcripts, notes and saved voice profile using local encryption, Android Keystore and encrypted databases. The six-digit PIN controls access. The UI is covered when you leave. By default, someone holding your unlocked phone can return without the PIN for one minute. The setting also offers immediate locking, 30 seconds and five minutes. Screen off, manual lock or process death ends the return window.

The optional knowledge index includes copies of passages, full-text search data, vectors and a bounded cache of query hashes and vectors. Edits and deletions are reconciled before retrieval. Clearing the index keeps original materials. Earlier chats and summaries can retain quotations after an original is removed. The embedded search tool has no external network listener.

Deleting app data or uninstalling can permanently remove access to the encrypted vault. Android app backup is disabled and there is no cloud PIN reset. Different package IDs have separate data. Exported files and clipboard copies leave Pocket's protection. You control those copies through their destinations.

## Network activity you initiate

| Action | Information that can leave the device |
| --- | --- |
| Download a model or refresh a configured catalog | The provider receives the requested address, ordinary connection metadata and IP address. Downloading EmbeddingGemma does not transmit passages, queries or vectors. |
| Import a video URL | The video service and its media hosts receive the requests needed to fetch the selected item. Audio processing takes place on the device. |
| Enable Web search in Chat and ask a question | Embedded SearXNG queries Bing and Wikipedia for general searches, and Google News or Bing News for news. Providers see the public IP address and model-written queries. These can contain personal details from chat, attachments, earlier tool results and retrieved private passages. Whole files and complete chat histories are not attached automatically. |
| Open a source, share or export | The browser, destination app or chosen provider receives the link or the content you select. Its own storage and network rules apply. |
| Enable the LAN API | Clients with the API token can query the active language model over HTTP. This optional interface has no TLS and gives no direct access to recording or document databases. Use only on a trusted network. |
| Send a voluntary content report in a configured edition | After review, the publisher receives a category, optional comment and app version. Chat includes the editable answer excerpt. Studio includes the area, summary or speech. There is no automatic audio, image, original text, profile, recording ID or chat-history attachment. A server can also see the connection IP address. |

Web search starts off, requires native confirmation and resets for a new chat or a locked session. Permission to use personal knowledge is separate. Enabling both tools can make information from private passages part of an Internet query. Search queries, results and tool activity can be retained in encrypted chat history. Providers can retain requests under their own policies. Opening linked pages is a separate action.

Reports require a configured HTTPS endpoint. Pocket follows no redirects and has no offline report queue. A failure leaves the form open for review while the app is unlocked. Do not include sensitive material in a comment or excerpt.

## Publisher checklist

Review the actual production build, permissions, libraries and report endpoint against the [Play Data safety definitions](https://support.google.com/googleplay/android-developer/answer/10787469). Describe recipients, retention, safeguards and deletion requests in the hosted policy. Local inference alone is insufficient to answer the disclosure questions. Test the real reporting, moderation and deletion paths before distribution.
