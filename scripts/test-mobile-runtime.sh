#!/usr/bin/env bash
set -eu
# Keep both results if one independent probe fails. Speech has its own job.
failed=0
bash scripts/test-search-android.sh || failed=1
python3 scripts/test-video-android.py --sdk "$ANDROID_HOME" --jdk "$JAVA_HOME" --fixture tests/fixtures/video-tone.m4a || failed=1
python3 scripts/test-vault-android.py || failed=1
python3 scripts/test-server-jni.py --jdk "$JAVA_HOME" --android || failed=1
exit "$failed"
