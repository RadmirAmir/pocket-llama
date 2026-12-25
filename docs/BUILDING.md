# Build Pocket from source

[Product overview](../README.md) · [Release and signing guide](RELEASE.md) · [Licenses](LICENSING.md)

[Architecture and extension boundaries](ARCHITECTURE.md) documents resource
ownership, speech checkpoint compatibility, UI transport and future platform work.

Use JDK 17, Python 3.11+, Android SDK platform 36, build-tools 36.0.0 and NDK r28.2.13676358. Native builds require CMake, Ninja and rustup on Linux. The Gradle wrapper pins its distribution SHA-256.

```bash
python3 -m pip install -r requirements-build.txt
python3 scripts/prepare-runtime.py
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
bash scripts/build-pokka.sh aarch64-linux-android
bash scripts/build-native.sh cpu
bash scripts/build-native.sh cpu-dot
bash scripts/build-native.sh cpu-fast
python3 scripts/build-diarization.py
./gradlew -Ppocket.channel=community :app:assemblePreview
```

The bootstrap verifies pinned runtime, speech and OCR assets. The ARMv8-A dispatcher chooses between the baseline build, FP16 with DOTPROD and FP16 with DOTPROD and I8MM. It requires every feature of a variant in the kernel capability masks. Disabling CPU acceleration selects the baseline build. The non-debuggable `app/build/outputs/apk/preview/app-preview.apk` uses a test certificate and the isolated CI ID `dev.pocketllama.preview.ci400`. Debug builds use a `.preview` suffix. Release IDs follow the table below. Keep all weights, native outputs, caches and signing credentials out of git.

Pokka Mini Q8 includes the Mimi reference encoder and uses the runtime commit and 12 file hashes in `pokka.lock.json`. The build script installs the pinned Rust toolchain and builds the CPU worker with Cargo's locked dependencies. The community APK contains the models. Play installs them in the speech pack. The initial reader session verifies and copies about 158 MB to the app's private no-backup directory. Compressed dictionaries have a temporary extra suffix in the Android package to preserve their exact bytes.

For playback checks on a fresh Android x86_64 emulator, run `bash scripts/build-pokka.sh x86_64-linux-android` and `python3 scripts/test-tts-android.py`. This creates an isolated test app without network permission and exercises Android audio focus, playback, cancellation and a locked session. The test also exercises the audition, encryption, loading and deletion of one private PKV1 voice profile. Run `python3 scripts/test-inference-android.py` for the separate synthesis and GigaAM round trip. Run `node scripts/test-tts-ui.cjs` with Playwright for the reader, recorded conversation and video views.

The app bundles an additional pinned Q8 speaker model and a
separate portable CPU JNI library. See [DIARIZATION.md](DIARIZATION.md).

## Verify the GitHub APK

Use the source at [v4.0.0](https://github.com/RadmirAmir/pocket-llama/tree/v4.0.0) and the downloaded [APK](../README.md). Install Android build-tools 36.0.0 and put Java 17 on your path. Run the following from the project root, adjusting the APK path if necessary.

```bash
python3 scripts/verify-community.py --tools "$ANDROID_HOME/build-tools/36.0.0" \
  --apk PocketLlama-4.0.0-arm64.apk
```

This checks the signature with Android's apksigner, pins the certificate, verifies the package, version and recovery settings, checks native page sizes and compares model hashes, screen files and the entire APK.

For a byte comparison follow the [community job](../.github/workflows/android.yml) in a clean checkout. It uses Python 3.12.4, JDK 17.0.10 and SDK 36. The [builder](../scripts/build-community.py) recompiles the manifest, resources and classes from source and checks all six dependency JARs. It copies the unchanged ARM64 libraries and assets from the [pinned 0.17.1 release](https://github.com/RadmirAmir/pocket-llama/releases/tag/v0.17.1-preview.1). Use the Gradle recipe above to rebuild native components independently.

Only a matching unsigned APK is eligible for the [public signature](../distribution/signatures/4.0.0.json). The verifier checks the pinned [apksigcopier 1.1.1](https://pypi.org/project/apksigcopier/1.1.1/) wheel before use. It restores the Android resource alignment field and signature metadata, then verifies the complete signed output. No private key is needed. Editing the program requires a new signature.

## Play bundle and install-time delivery

Generate an unsigned bundle and check the APK sets selected by the pinned bundletool for Android 10 (Russian) and Android 16 (English). The test signs only temporary split APKs with a throwaway certificate. It uses no publishing credentials.

```bash
python3 scripts/prepare-build-tools.py
./gradlew -Ppocket.channel=play :app:buildReleasePreBundle :app:assetPackReleasePreBundleTask :app:lintVitalRelease
python3 scripts/build-play-bundle.py --bundletool build/tools/bundletool.jar
python3 scripts/test-play-delivery.py --bundletool build/tools/bundletool.jar \
  --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2" artifacts/*-play-unsigned.aab
```

An unsigned bundle is for structural validation. Upload requires the publisher's signing setup and the remaining checks in [RELEASE.md](RELEASE.md).

| Profile | Application ID | Model delivery |
| --- | --- | --- |
| `community` + `-Ppocket.githubRelease=true` | `dev.pocketllama.community` | GitHub edition with its own signing identity. Same community features and model delivery as below. |
| `community` | `dev.pocketllama` | GigaAM v4 E2E CTC INT8 for RU/EN, Silero VAD, CAM++, Nemotron Q8, Pokka Mini with Mimi and PaddleOCR with bilingual and English-only readers in the APK. Optional Surya weights download on demand. |
| `play` | `dev.pocketllama` | Built-in speech, voice, diarization and OCR models in install-time AI packs. Surya is disabled. |
| `preview` | `dev.pocketllama.preview.ci400` | ARM64 community features with a separate vault and per-build test signature |
| Personal | `dev.pocketllama.memoryfix` | Separate existing installation. Restricted components require their own redistribution rights |

The free community profile enables Surya for personal, noncommercial use. The VLM is downloaded from the author after the user accepts the full model terms. Play keeps Surya disabled by default. See [the license inventory](LICENSING.md). A personal package's vault does not automatically migrate to the public package.

## Verification

For speech orchestration and the shared UI request client (JDK 17 and Node;
no Android SDK, model weights or browser required):

```bash
bash scripts/test-voice-core.sh
node scripts/test-native-rpc.cjs
```

For the affected screens, with Playwright and Chromium installed:

```bash
node scripts/test-studio-ui.cjs
node scripts/test-notes-ui.cjs
node scripts/test-scanner-ui.cjs
node scripts/test-i18n-ui.cjs
```

Set `CHAT_QA_BROWSER` if Chromium is installed outside Playwright's cache.
UI tests use synthetic data and native responses. They do not run phone models.

```bash
CHAT_JSON_JAR=/path/to/json.jar bash scripts/test-distribution.sh
bash scripts/test-core.sh
bash scripts/test-server-recovery.sh
python3 scripts/release-check.py
```

The [GitHub workflow](../.github/workflows/android.yml) restores pinned dependencies and checks the host, frontend and Android build. The [0.17 review](MOBILE-REVIEW-0.17.md) and [0.17.1 follow-up](MOBILE-UPDATE-0.17.1.md) distinguish automated checks from the phone and Play-track checks still needed.

## Documentation graphics

The screenshot gallery uses the actual EN/RU web UI assets and the same dictionary as the APK with synthetic, explicitly labeled demo content. They do not invoke a model or show private user data. Native screen-capture protection is not bypassed.

With Playwright and Chromium installed:

```bash
CHAT_QA_BROWSER=/path/to/chromium node scripts/render-marketing.cjs --gallery
```

The renderer writes previews to `docs/media/`. The two cover illustrations and download QR are separate SVG files. Update the QR to point at the matching APK when releasing. These images and demo bridges are documentation assets. They are not packaged in the APK.
