#!/usr/bin/env python3
"""Run the packaged Android CPython and native search integration probe."""
from emulator_probe import ROOT, exercise

if __name__ == '__main__':
    exercise('dev.pocketllama.test.search', 'dev.pocketllama.searchtest.AndroidSearchProbe',
             lambda _: ROOT / 'build/search-android/probe.apk', 'PocketSearchTest',
             'PASS: native CPython', timeout=120, requires_focus=True)
