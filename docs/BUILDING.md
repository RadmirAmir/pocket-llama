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
python3 scripts/build-zonos.py --ndk "$ANDROID_NDK_HOME"
bash scripts/build-native.sh cpu
bash scripts/build-native.sh cpu-dot
bash scripts/build-native.sh cpu-fast
python3 scripts/setup-vulkan.py
bash scripts/build-native.sh vulkan
python3 scripts/build-diarization.py
./gradlew -Ppocket.channel=community :app:assemblePreview
```

The bootstrap verifies pinned runtime, speech and OCR assets. The ARMv8-A dispatcher chooses between the baseline build, FP16 with DOTPROD and FP16 with DOTPROD and I8MM. It requires every feature of a variant in the kernel capability masks. Disabling CPU acceleration selects the baseline build. The non-debuggable `app/build/outputs/apk/preview/app-preview.apk` uses a test certificate and the isolated CI ID `dev.pocketllama.preview.ci410`. Debug builds use a `.preview` suffix. Release IDs follow the table below. Keep all weights, native outputs, caches and signing credentials out of git.

The 4.1 release adds [streaming transcription](STREAMING-ASR.md) and [ZONOS3-Mini](ZONOS.md) to runtime preparation. The community package includes both. Play stages the speech, OCR and ZONOS packs separately. [OpenOCRv2 and OvisOCR3](OCR-UPDATE.md) and catalog LLMs require a one-time user-initiated download. Preserve all three CPU variants and the dispatcher when adding Vulkan. For the signed GitHub build use the standalone SDK packager below.

To measure the FASTDIAR encoder with ORT on Android, run `python3 scripts/test-accelerators-android.py --sdk "$ANDROID_HOME" --jdk "$JAVA_HOME"`. Add `--compile-only` to check compilation without a device. The report at `build/accelerators-android/report.json` separates CPU timing, output parity and evidence of NNAPI delegation. NNAPI traces alone cannot identify the hardware used. The app keeps the portable CPU path for this model.

Pokka Mini Q8 includes the Mimi reference encoder and uses the runtime commit and 12 file hashes in `pokka.lock.json`. The build script installs the pinned Rust toolchain and builds the CPU worker with Cargo's locked dependencies. The community APK contains the models. Play installs them in the speech pack. The initial reader session verifies and copies about 158 MB to the app's private no-backup directory. Compressed dictionaries have a temporary extra suffix in the Android package to preserve their exact bytes.

For playback checks on a fresh Android x86_64 emulator, run `bash scripts/build-pokka.sh x86_64-linux-android` and `python3 scripts/test-tts-android.py`. This creates an isolated test app without network permission and exercises Android audio focus, playback, cancellation and a locked session. The test also exercises the audition, encryption, loading and deletion of one private PKV1 voice profile. Run `python3 scripts/test-inference-android.py` for the separate synthesis and GigaAM round trip. Run `node scripts/test-tts-ui.cjs` with Playwright for the reader, recorded conversation and video views.

The app bundles an additional pinned Q8 speaker model and a
separate portable CPU JNI library. See [DIARIZATION.md](DIARIZATION.md).

## Prepare the speech decoder

Before packaging either Community or Play, build [TinyASR for Android ARM64](../native/tinyasr/README.md) using the locked revision. The Android workflow prepares the executable and source ZIP in a dedicated Windows job. For a local build, see [the exact commands and test procedure](PLAY-TINYASR.md). Both files must be present in build/next/tinyasr. Verification of an already signed APK reads the source ZIP from the APK itself.

## Verify the GitHub APK

Use a checkout of [v4.1.3](https://github.com/RadmirAmir/pocket-llama/tree/v4.1.3), Android build-tools 36.0.0 and JDK 17. The verifier checks the pinned APK digest and signer, app identity, security settings, native alignment, DEX classes, packaged UI and model hashes.

```bash
python3 scripts/verify-community.py --tools "$ANDROID_HOME/build-tools/36.0.0" \
  --apk PocketLlama-4.1.3-community-arm64.apk
```

For release maintainers, after preparing the runtime and native libraries, set the signing variables described in [RELEASE.md](RELEASE.md) privately, then run the following. The packager checks the community certificate before placing an artifact in `artifacts/`. An independent build is not guaranteed byte-identical. Use a separate ID for your own test builds.

```bash
python3 scripts/build-apk.py --channel community --github-release --no-bundled-surya --sdk "$ANDROID_HOME" --jdk "$JAVA_HOME"
```

The previous [4.0.0 reproduction recipe](https://github.com/RadmirAmir/pocket-llama/blob/v4.0.0/docs/BUILDING.md) requires its original sources and public signature. Check out the corresponding tag to run it. No earlier signature can authorize a changed package.

## Play bundle and install-time delivery

Generate an unsigned bundle and check the APK sets selected by the pinned bundletool for Android 10 (Russian) and Android 16 (English). The test signs only temporary split APKs with a throwaway certificate. It uses no publishing credentials.

```bash
python3 scripts/prepare-build-tools.py
./gradlew -Ppocket.channel=play :app:buildReleasePreBundle :app:assetPackReleasePreBundleTask :app:lintVitalRelease
python3 scripts/build-play-bundle.py --bundletool build/tools/bundletool.jar
python3 scripts/test-play-delivery.py --bundletool build/tools/bundletool.jar \
  --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2" artifacts/*-play-unsigned.aab
```

On Windows or a host without Gradle, the SDK path can package the same release Java sources and install-time AI packs. Set `JAVA_HOME` to a full JDK 17, use a new output path and supply the Play upload variables from [RELEASE.md](RELEASE.md) only during signing.

```bash
python3 scripts/prepare-distribution.py --channel play --without-surya
python3 scripts/build-play-bundle.py --sdk "$ANDROID_HOME" --bundletool build/tools/bundletool.jar --sign
python3 scripts/test-play-delivery.py --bundletool build/tools/bundletool.jar \
  --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2" artifacts/PocketLlama-4.1.3-play.aab
```

An unsigned bundle is for structural validation. Upload requires the publisher's signing setup and the remaining checks in [RELEASE.md](RELEASE.md).

| Profile | Application ID | Model delivery |
| --- | --- | --- |
| `community` + `-Ppocket.githubRelease=true` | `dev.pocketllama.community` | GitHub edition with its own signing identity. Same community features and model delivery as below. |
| `community` | `dev.pocketllama` | GigaAM v4 E2E CTC INT8 for RU/EN, Silero VAD, CAM++, Nemotron Q8, Pokka Mini with Mimi and PaddleOCR with bilingual and English-only readers in the APK. Optional Surya weights download on demand. |
| `play` | `dev.pocketllama` | Built-in speech, voice, diarization and OCR models in install-time AI packs. Surya is disabled. |
| `preview` | `dev.pocketllama.preview.ci410` | ARM64 community features with a separate vault and per-build test signature |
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
