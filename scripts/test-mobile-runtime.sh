#!/usr/bin/env bash
set -eu
# Keep all three results if one independent probe fails.
failed=0
python3 scripts/test-inference-android.py || failed=1
bash scripts/test-search-android.sh || failed=1
python3 scripts/test-video-android.py --sdk "$ANDROID_HOME" --jdk "$JAVA_HOME" --fixture tests/fixtures/video-tone.m4a || failed=1
exit "$failed"
