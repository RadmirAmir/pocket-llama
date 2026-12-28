#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
test_dir="$project_dir/build/voice-core-tests"
mkdir -p "$test_dir"
javac --release 11 -d "$test_dir" "$project_dir"/app/src/main/java/dev/pocketllama/voice/{PcmFile,SignalFeatures,SpeechRegions,SpeakerClusters,SincResampler,ModelLease,GigaAmCtc,SpeechRecognizer,Transcription,SpeakerDiarization,WordSpeakers,ParallelSpeech}.java "$project_dir"/app/src/main/java/dev/pocketllama/security/ChunkedFile.java "$project_dir/tests/VoiceHostProbe.java" "$project_dir/tests/VoiceCoreTests.java" "$project_dir/tests/SignalFeatureTests.java" "$project_dir/tests/SpeechRegionTests.java" "$project_dir/tests/GigaAmCtcTests.java" "$project_dir/tests/TranscriptionTests.java" "$project_dir/tests/SpeakerDiarizationTests.java" "$project_dir/tests/ParallelSpeechTests.java"
if [[ "${VERIFY_VOICE_FRONTEND:-0}" == 1 ]]; then
  java -XX:-UsePerfData -cp "$test_dir" VoiceHostProbe features "$test_dir/reference"
  python3 "$project_dir/tests/validate-frontend.py" "$test_dir/reference"
fi
java -XX:-UsePerfData -cp "$test_dir" VoiceCoreTests
java -XX:-UsePerfData -cp "$test_dir" dev.pocketllama.voice.SignalFeatureTests
java -XX:-UsePerfData -cp "$test_dir" SpeechRegionTests
java -XX:-UsePerfData -cp "$test_dir" dev.pocketllama.voice.GigaAmCtcTests "$project_dir/app/src/main/assets/speech/tokens.txt"
java -XX:-UsePerfData -cp "$test_dir" TranscriptionTests
java -XX:-UsePerfData -cp "$test_dir" SpeakerDiarizationTests
java -XX:-UsePerfData -cp "$test_dir" dev.pocketllama.voice.ParallelSpeechTests
json_jar="${CHAT_JSON_JAR:-$project_dir/build/test-deps/json.jar}"
if [[ -r "$json_jar" ]]; then
  javac --release 11 -encoding UTF-8 -cp "$test_dir:$json_jar" -d "$test_dir" \
    "$project_dir/app/src/main/java/dev/pocketllama/voice/TinyAsrRecognizer.java" \
    "$project_dir/tests/TinyAsrRecognizerTests.java"
  java -XX:-UsePerfData -cp "$test_dir:$json_jar" dev.pocketllama.voice.TinyAsrRecognizerTests
fi
