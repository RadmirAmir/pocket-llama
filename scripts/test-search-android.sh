#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/search-android/evidence
# Keep probe evidence without clearing or archiving unrelated system and app logs.
python3 -u scripts/test-search-android.py 2>&1 | tee build/search-android/evidence/logcat.txt
