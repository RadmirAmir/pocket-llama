#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
android_sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
android_jar="$android_sdk/platforms/android-36/android.jar"
if [[ ! -r "$android_jar" ]]; then android_jar="$android_sdk/platforms/android-35/android.jar"; fi
test -r "$android_jar"
app_classes="$project_dir/build/sdk-apk/classes"
javac_root="$project_dir/app/build/intermediates/javac"
if [[ -d "$javac_root" ]]; then
  compiled="$(find "$javac_root" -path '*/preview/*/classes/dev/pocketllama/security/Vault.class' -print -quit)"
  if [[ -n "$compiled" ]]; then app_classes="${compiled%/dev/pocketllama/security/Vault.class}"; fi
fi
test -r "$app_classes/dev/pocketllama/security/Vault.class" || { echo 'Build APK once before running this host test'; exit 1; }
test_dir="$project_dir/build/vault-tests"
mkdir -p "$test_dir"
classpath="$app_classes:$android_jar:$project_dir/app/libs/sqlcipher-android-4.19.1.jar:$project_dir/app/libs/androidx-sqlite-2.7.0.jar"
javac --release 11 -encoding UTF-8 -cp "$classpath" -d "$test_dir" "$project_dir"/app/src/main/java/dev/pocketllama/security/{ChunkedFile,LegacyWav,PinCrypto,VaultMigration}.java "$project_dir/app/src/main/java/dev/pocketllama/voice/PcmFile.java" "$project_dir/tests/VaultCoreTests.java"
java -XX:-UsePerfData -cp "$test_dir:$classpath" VaultCoreTests
