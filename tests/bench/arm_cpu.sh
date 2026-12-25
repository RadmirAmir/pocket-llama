#!/usr/bin/env bash
# Native Linux arm64 trials. This runs no Android framework or graphics drivers.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ $(uname -sm) == 'Linux aarch64' ]] || { echo 'Expected a Linux arm64 runner'; exit 1; }
export PYTHONUTF8=1
out="$PWD/build/bench/arm"
ref=build/reference-016
mkdir -p "$out"
case "$1" in
  models)
    python3 scripts/prepare-test-deps.py
    python3 scripts/prepare-speech.py
    python3 scripts/prepare-ocr.py
    python3 scripts/prepare-pokka.py
    python3 tests/bench/prepare_ocr.py --names v5-v5 --without-fonts
    PYTHONPATH=scripts:tests/bench python3 - "$out" <<'PY'
import sys
from pathlib import Path
from host_compare import ORT, JSOUP
from pinned_download import fetch
for path, digest, filename in [
        ('com/microsoft/onnxruntime/onnxruntime/1.23.2/onnxruntime-1.23.2.jar', ORT, 'ort.jar'),
        ('org/jsoup/jsoup/1.21.2/jsoup-1.21.2.jar', JSOUP, 'jsoup.jar')]:
    fetch('https://repo.maven.apache.org/maven2/' + path, Path(sys.argv[1]) / filename, digest)
PY
    ;;
  paired)
    python3 tests/bench/host_compare.py --reference "$ref" --trials 3 --output "$out/paired.json" \
        --ort "$out/ort.jar" --jsoup "$out/jsoup.jar" --ocr-forms \
        --reference-ocr build/bench/ocr-assets/reference \
        --cases speech ocr sse upload rag pcm resample narration export html surya
    python3 -c 'import json, sys; print(json.load(open(sys.argv[1]))["forms"]["counts"])' "$out/paired.json"
    ;;
  reader)
    cmp "$ref/pokka.lock.json" pokka.lock.json
    bash scripts/build-pokka.sh aarch64-unknown-linux-gnu
    bundle=.cache/pokka/$(python3 -c 'import json; print(json.load(open("pokka.lock.json"))["revision"])')
    for mode in stock profiles; do
      extra=()
      if [[ $mode == profiles ]]; then extra+=(--profiles); fi
      python3 tests/bench/spoken.py --holdout --speech app/src/main/assets/speech --pokka "$bundle" \
          --current "$out/pocket-tts" --reference "$out/pocket-tts-reference" --ort "$out/ort.jar" \
          --out "$out/reader" "${extra[@]}"
    done
    ;;
  chat)
    # Only two signed-catalog entries, independently checked against the benchmark pins.
    PYTHONPATH=scripts python3 - "$out" <<'PY'
import base64
import json
from pathlib import Path
import sys
from pinned_download import fetch
spec = json.load(open("tests/bench/chat-candidates.json", encoding="utf8"))
signed = json.load(open("app/src/main/assets/model-catalog/catalog.signed.json", encoding="utf8"))
models = json.loads(base64.b64decode(signed["payload"]))["models"]
for tier in ("fast", "balanced"):
    pin = spec[tier]
    row, = [r for r in models if r["tier"] == tier]
    if any(pin[k] != row[k] for k in ("bytes", "url", "sha256")) or pin["name"] != row["filename"]:
        raise SystemExit("Catalog and benchmark disagree")
    fetch(pin["url"], Path(sys.argv[1]) / pin["name"], pin["sha256"], pin["bytes"], timeout=300)
PY
    bash scripts/bootstrap.sh
    c++ -O2 -march=armv8-a -std=c++17 native/cpu_dispatch.cpp -o "$out/pocket-cpu"
    cmake -S native -B build/arm-server -G Ninja -DCMAKE_BUILD_TYPE=Release \
      -DPOCKET_ARM_BENCH=ON -DGGML_CPU_ARM_ARCH=armv8-a -DGGML_VULKAN=OFF -DGGML_OPENCL=OFF
    cmake --build build/arm-server --target llama-server --parallel 4
    cp "$(find build/arm-server -type f -name llama-server -print -quit)" "$out/libllama_cpu_generic.so"
    export POCKET_LLAMA_CPU_MODE=generic
    python3 tests/bench/chat.py --trials 2 --server "$out/pocket-cpu" --models "$out" \
      --out "$out/answers" --names fast balanced
    model=$(python3 -c 'import json;print(json.load(open("tests/bench/chat-candidates.json"))["balanced"]["name"])')
    for scenario in ru en video-ru video-en; do
      extra=()
      case "$scenario" in
        en) extra+=(--english) ;;
        video-ru) extra+=(--video-fixture tests/fixtures/video-summary-varied-84.json) ;;
        video-en) extra+=(--video-fixture tests/fixtures/video-summary-en-84.json) ;;
      esac
      python3 scripts/test-summary-live.py --context 2048 --server "$out/pocket-cpu" \
        --model "$out/$model" --json-jar build/test-deps/json.jar --out "$out/$scenario" "${extra[@]}"
      grep -F 'Pocket Llama CPU: generic' "$out/$scenario/server.log"
    done
    ;;
  *) echo 'Expected models, paired, reader or chat' >&2; exit 2 ;;
esac
