#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
test_dir="$project_dir/build/core-tests"
mkdir -p "$test_dir/classes" "$test_dir/fixtures"
javac -d "$test_dir/classes" "$project_dir"/app/src/main/java/dev/pocketllama/core/*.java "$project_dir/tests/CoreTests.java" "$project_dir/tests/RuntimeFilesTests.java" "$project_dir/tests/GgufReaderTests.java"
java -cp "$test_dir/classes" CoreTests "$test_dir/fixtures"
java -cp "$test_dir/classes" RuntimeFilesTests
java -Xmx24m -cp "$test_dir/classes" GgufReaderTests
javac --release 11 -d "$test_dir/classes" "$project_dir/app/src/main/java/dev/pocketllama/HistoryQueue.java" "$project_dir/tests/HistoryQueueTests.java"
java -cp "$test_dir/classes" dev.pocketllama.HistoryQueueTests

javac --release 11 -d "$test_dir/classes" "$project_dir"/app/src/main/java/dev/pocketllama/notes/{NoteDraft,NoteText}.java "$project_dir/tests/NoteDraftTests.java"
java -cp "$test_dir/classes" NoteDraftTests
javac --release 11 -d "$test_dir/classes" "$project_dir/app/src/main/java/dev/pocketllama/security/AccessSession.java" "$project_dir/tests/AccessSessionTests.java"
java -cp "$test_dir/classes" dev.pocketllama.security.AccessSessionTests
javac --release 11 -d "$test_dir/classes" "$project_dir/app/src/main/java/dev/pocketllama/photo/OcrBatchPolicy.java" "$project_dir/tests/OcrBatchPolicyTests.java"
java -cp "$test_dir/classes" dev.pocketllama.photo.OcrBatchPolicyTests
javac --release 11 -encoding UTF-8 -d "$test_dir/classes" "$project_dir"/app/src/main/java/dev/pocketllama/photo/{OcrRaster,OcrComponents,OcrGeometry}.java "$project_dir/tests/OcrGeometryTests.java"
java -Xmx32m -cp "$test_dir/classes" dev.pocketllama.photo.OcrGeometryTests
javac --release 11 -encoding UTF-8 -d "$test_dir/classes" "$project_dir"/app/src/main/java/dev/pocketllama/tts/{SpeechText,SpeechFrames,VoiceProfiles,ZonosText,ZonosPolicy}.java "$project_dir/app/src/main/java/dev/pocketllama/photo/EncryptedFiles.java" "$project_dir/tests/PokkaTests.java"
java -cp "$test_dir/classes" dev.pocketllama.tts.PokkaTests
CHAT_JSON_JAR="${CHAT_JSON_JAR:-$project_dir/build/test-deps/json.jar}" bash "$project_dir/scripts/test-rag-core.sh"
