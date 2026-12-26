#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
test_dir="$project_dir/build/server-recovery-tests"
mkdir -p "$test_dir/classes"
javac -d "$test_dir/classes" "$project_dir"/app/src/main/java/dev/pocketllama/core/*.java "$project_dir/tests/ServerRecoveryTests.java" "$project_dir/tests/ServerMonitorTests.java"
java -cp "$test_dir/classes" ServerRecoveryTests
java -Xmx20m -cp "$test_dir/classes" ServerMonitorTests
javac --release 11 -encoding UTF-8 -d "$test_dir/classes" \
  "$project_dir/app/src/main/java/dev/pocketllama/ChatIdlePolicy.java" \
  "$project_dir/tests/ChatIdlePolicyTests.java"
java -cp "$test_dir/classes" dev.pocketllama.ChatIdlePolicyTests
