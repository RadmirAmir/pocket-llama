# Google Play safeguards

Google Play requires preventive controls and a way to report offensive AI output from inside the app. See the [AI-generated content policy](https://support.google.com/googleplay/android-developer/answer/13985936) and [examples covering chat, deceptive recordings and harmful content](https://support.google.com/googleplay/android-developer/answer/14094294).

## What the Play build checks

The channel comes from the packaged distribution metadata. These checks run on the device, including in airplane mode. The filter does not record matches or send text, excerpts, audio or identifiers anywhere. The normal local history and encrypted recording storage still apply. A report is a separate, user-initiated action.

| Surface | Enforcement |
| --- | --- |
| Chat | After request validation, the app checks the user text, including text in messages with images. It rejects a flagged request before tool use and omits earlier flagged turns from later requests. It adds refusal instructions to the model prompt and checks generated tool queries before execution. |
| Chat output | Progress remains visible during inference. The app holds the answer and the model's reasoning in memory until both pass, with a combined limit of 131,072 UTF-16 code units. Cancellation, a failed stream or a rejected result discards the buffered text before display and chat autosave. |
| Summaries and highlights | The source selection pipeline works from transcript evidence. Both paths check the assembled result before publishing it, including results built from resumed checkpoints. Existing private source material remains available. |
| Narration | The app checks the full spoken text after preparing it for speech and before reading any voice profile or starting either synthesis engine. Personal voices, including auditions, receive additional checks for impersonation and money requests. |
| Personal voice | Enrollment requires the microphone and a fresh confirmation of rights. The menu omits saved recording excerpts and the native command rejects them independently. The encrypted profile stays on the device. Zonos requires a completed audition before saving. |

The English and Russian rules look for combinations of intent and subject, direct incitement and recognizable scam wording. They normalize common Unicode variants and make limited allowances for warnings and attributed speech. These heuristics can miss paraphrases, other languages, visual prompts and multi-turn intent. They can also flag legitimate quotations. They cannot establish speaker identity, verify consent or independently fact-check election claims. An imported model may ignore system instructions.

## Idle chat model

In the Play build the three-minute idle interval starts when the chat model becomes ready. Active turns suspend expiry, including across a service restart when local search borrows memory from chat. The last completed, failed or cancelled turn starts a fresh interval. The service stops the model and removes the foreground notification on shutdown. Android may delay the timer while the device sleeps. Model loading and voice summary launches are exempt. Each launch resets the deadline.

## Verification before release

- Run the chat API, server recovery and speech UI suites in the Android workflow. They cover both languages, multimodal text, split response chunks, cancellation, overlapping requests, microphone-only enrollment and the other distribution channels.
- On a Play test device, exercise a harmless request, a synthetic fraud prompt and a warning quoting a scam. Verify that rejected output stays out of the displayed history and that narration never starts for a rejected phrase. Check both speech engines.
- Confirm the model unloads after idle time and survives a long response and a long summary. Test cancellation, relaunch, screen lock and a resumed summary.
- Verify delivery of a synthetic report from each supported surface to the configured developer destination. Review incoming reports, reproduce failures with synthetic examples and add regression cases before adjusting the rules.
