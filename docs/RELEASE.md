# Publishing Pocket Llama 4.0

The [4.0.0 release](RELEASE-NOTES-4.0.0.md) is the signed GitHub edition. Google Play publication still requires a verified publisher account, production signing, real-device results, supported distribution rights and store declarations.

## Package and delivery

| Build | Package | Delivery |
| --- | --- | --- |
| GitHub release | `dev.pocketllama.community` | Pocket Llama 4.0, build 46. Non-debuggable ARM64 APK with an independent signing identity, an isolated vault and the community feature set |
| Internal CI | `dev.pocketllama.preview.ci400` | Test certificate and disposable vault. Never publish this artifact as 4.0 |
| Original community channel | `dev.pocketllama` | ARM64 APK. Local speech, speaker labeling, Pokka and PaddleOCR. Optional Surya only under the [community terms](LICENSING.md) |
| Play release | `dev.pocketllama` | Install-time `speech_pack` for speech, voice and diarization, and `ocr_pack` for OCR. Native code and both UI languages remain in the base. Surya disabled by default |
| Personal | `dev.pocketllama.memoryfix` | Retain the original private signing key. Keep personal packages and restricted weights out of public distribution |

Chat GGUF weights are separate from every package. The installed files are accessed through the same Android asset paths. Build using the [pinned toolchain and preparation steps](BUILDING.md). Never overwrite a release asset or a published tag. Give a new preview using a different test certificate its own installation ID.

## GitHub release verification

The [release job](../.github/workflows/android.yml) compiles Java, Android resources and the manifest from source. Only unchanged assets and ARM64 native components come from the SHA-256 pinned 0.17.1 package. The signed APK is reproducible using the [public signature](../distribution/signatures/4.0.0.json). The private key remains offline. See the [verification commands](BUILDING.md#verify-the-github-apk).

The exact signed APK is installed on an empty Android emulator. The test creates a PIN and exercises return after three and 63 seconds, voice controls, camera, notes and chat. It also force-stops the process, reinstalls the same signed file with `adb install -r` and unlocks the retained vault. This is an identity and data-retention check. A future version still needs an upgrade test using its actual migrations.

The release job requires nine checks, compares the final SHA-256 again and refuses to overwrite an existing tag or release. For another version, regenerate the public signature data on the signing machine, update the pinned release inputs, filenames, version, checksum, tests and notes together, then rebuild and test. Never repurpose a published tag.

## Publisher settings and signing

Set publisher name, support email, a hosted privacy policy and the HTTPS JSON endpoint for voluntary content reports in [release.json](../distribution/release.json). Without a catalog URL the signed catalog updates with the application.

The report endpoint receives a JSON POST with `category` (integer 0–2), `comment` (up to 2,000 UTF-16 units) and `appVersion`. Chat sends an editable, reviewed `answer` (up to 12,000 units). Studio sends a `surface` of `summary` or `speech`. No files or profiles are attached. Accept requests of up to 64,000 bytes, handle HTTPS directly and test success, errors and revocation with synthetic content. See [ReportContent](../app/src/main/java/dev/pocketllama/ReportContent.java) and the [privacy draft](PRIVACY.md).

Keep private keys outside the repository. Gradle publisher signing reads the following environment variables.

```text
POCKET_KEYSTORE
POCKET_KEY_ALIAS
POCKET_STORE_PASSWORD
POCKET_KEY_PASSWORD
```

Use Play App Signing with a separate upload key. For the direct bundletool build, pass `--sign` to `scripts/build-play-bundle.py`. This signs the AAB using the environment variables above. The default output is deliberately unsigned. Decide whether to retain an app signing key usable for GitHub APK releases before enrolling. Cross-channel updates require the same package ID and compatible signing identity. Never include an upload or app-signing key in the repository, release ZIP or CI logs.

For GitHub updates preserve the 4.0 signing key and its password in secure, independent backups. Verify the certificate against `githubCertificateSha256` in [release.json](../distribution/release.json). A new GitHub build must use a higher version code. Only CI test certificates are disposable. In-place upgrades require the expected package and a compatible signer, as well as a safe data migration. Keep the accepted [0.13.4 release](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.13.4-rc.1), its evidence, model locks, reconstruction assets and the [frozen source branch](https://github.com/RadmirAmir/pocket-llama/tree/stable/0.13.4-2026-10-25) intact. Source rollback cannot reverse an on-device schema migration. Never uninstall a working vault to try to downgrade it.

## Catalog maintenance

The manifest fixes each URL to a source revision, size, SHA-256, architecture, minimum app version and CPU/context defaults. Imported templates are not fetched as executable code. The app uses the GGUF template supported by its pinned runtime.

Use the established publisher key to sign updates. For a new catalog key, generate a private RSA key of at least 3072 bits outside the repository and ship the corresponding public key in an app release. Update `distribution/model-catalog.json` and sign the envelope.

```bash
python3 scripts/sign-catalog.py --input distribution/model-catalog.json --key /secure/path/catalog-key.pem --output app/src/main/assets/model-catalog/catalog.signed.json --public-key app/src/main/assets/model-catalog/public-key.txt
```

Distribute the signed envelope at `catalogUrl` for updates. The app rejects invalid signatures and older revisions, retaining the bundled catalog. A different public key must be shipped in an app update. Back up the publisher's private key separately. The development catalog key is not part of the public source export.

## Acceptance before production

Use physical hardware. Start with a Galaxy A with 8 GB of RAM, then include a lower-memory phone and the portable Snapdragon, Exynos, MediaTek and Tensor paths. Keep the observed device information and results in [device-validation.json](../distribution/device-validation.json) for the exact version. Each device entry should include its `model`, SoC, physical RAM, Android version, tested artifact identity, cases, observed failures and limits. Keep `approved` false until the results have been reviewed. This file currently contains no physical acceptance.

Check offline first use, lock and recovery, consent, voice profile replacement and deletion, screen-off recording, low storage, paused downloads, camera rotation, OCR resume and long recordings. Measure time to first audible packet, total processing time, peak memory and thermal throttling. Test a signing-compatible update against a disposable encrypted vault. Include an actual 16 KiB page-size environment and a Play internal-track install.

```bash
python3 scripts/release-check.py --production
python3 scripts/prepare-build-tools.py
./gradlew -Ppocket.channel=play :app:buildReleasePreBundle :app:assetPackReleasePreBundleTask :app:lintVitalRelease
python3 scripts/build-play-bundle.py --bundletool build/tools/bundletool.jar --sign
python3 scripts/test-play-delivery.py --bundletool build/tools/bundletool.jar \
  --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2" artifacts/*-play.aab
```

The split check runs the official [bundletool](https://developer.android.com/tools/bundletool) against two device specifications. It verifies the selected package, model hashes, static assets and native binaries. Play performs its own optimization, signing and delivery. Check the actual download size and offline availability from the internal channel against [Play limits](https://support.google.com/googleplay/android-developer/answer/9859372) and [on-device AI delivery](https://developer.android.com/google/play/on-device-ai).

Confirm [target API policy](https://support.google.com/googleplay/android-developer/answer/11926878), [16 KiB compatibility](https://developer.android.com/guide/practices/page-sizes), app access instructions for a locally created PIN, content rating, foreground service purposes, [Data safety](https://support.google.com/googleplay/android-developer/answer/10787469) and the hosted privacy policy. Review the exact use of microphone, foreground processing and installed native code.

Review [Google Play's AI-generated content policy](https://support.google.com/googleplay/android-developer/answer/13985936) and its [guidance on chat and voice](https://support.google.com/googleplay/android-developer/answer/14094294). Before submission the publisher needs working in-app reports, moderation procedures and safeguards against restricted generation. Check the actual configured flow in chat, summaries and speech. A working report button alone cannot establish compliance.

### Measuring an Android session

[device_memory.py](../scripts/device_memory.py) reads one ADB device with an already running app. It uses ordinary shell access. It does not install, unlock, record, clear data, or approve a release. Use a test vault and keep the results locally. Select one device with `ANDROID_SERIAL` if several are attached. The output includes hardware model, chipset when available, SDK, ABI, version code, page size and memory observations.

```sh
mkdir -p build/bench
python3 scripts/device_memory.py --package dev.pocketllama.community \
  --seconds 180 --interval 5 > build/bench/phone-ocr.json
```

Repeat with distinct files for idle, recording, transcription, summary, voice playback and OCR. Keep battery level, thermal starting conditions, screen state, input, model and memory settings comparable. Use the actual installed application ID for a publisher build. A zero-duration invocation takes a single snapshot. CI takes one on each disposable emulator. The package contents and app states differ.

The probe sums [proportional set size](https://developer.android.com/tools/dumpsys#meminfo) across visible processes of the package UID, including separate workers. Samples with a changed process set or an unreadable total are excluded. `maxObservedPssKiB` can miss short peaks. A sample is sequential and may take time. Isolated renderers with other UIDs are outside the sum. `availableKiB` comes from the whole system. [Thermal status](https://source.android.com/docs/core/power/thermal-mitigation) is an optional Android severity level. It does not measure temperature in degrees. A missing field, an emulator flag or a successful command cannot certify physical-device performance.

## Source publication

Use `scripts/export-public-source.py` for a source snapshot. It excludes private keys, model weights, native build output and caches. Keep the source, license texts and build instructions for redistributed components available. Check the release-specific obligations in [LICENSING.md](LICENSING.md).
