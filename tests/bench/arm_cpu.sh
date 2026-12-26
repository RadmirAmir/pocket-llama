#!/usr/bin/env bash
# Native Linux arm64 trials. This runs no Android framework or graphics drivers.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ $(uname -sm) == 'Linux aarch64' ]] || { echo 'Expected a Linux arm64 runner'; exit 1; }
export PYTHONUTF8=1
out="$PWD/build/bench/arm"
ref=build/reference-016
mkdir -p "$out"
# A separate CMake cache per ISA is essential for the compiler feature checks.
build_worker() {
    local tier="$1" arch="$2" tree="build/arm-server-$1"
    cmake -S native -B "$tree" -G Ninja -DCMAKE_BUILD_TYPE=Release \
      -DPOCKET_ARM_BENCH=ON "-DGGML_CPU_ARM_ARCH=$arch" -DGGML_VULKAN=OFF -DGGML_OPENCL=OFF
    cmake --build "$tree" --target llama-server --parallel 4
    cp "$tree/bin/llama-server" "$out/libllama_cpu_$tier.so"
}
compare_chat() {
    local folder="$out/$1" label="$2"
    echo "Chat flags: $1, weights: ${3:-mmap}"
    python3 tests/bench/chat.py --trials 2 --server "$out/pocket-cpu" --models "$out" \
      --out "$folder" --weights "${3:-mmap}" --names fast balanced
    for log in "$folder"/*.log; do
        grep -F "$label" "$log"
    done
}
compare_replies() {
    python3 - "$out" "$1" <<'PY'
from pathlib import Path
import json
import sys
root = Path(sys.argv[1])
tier = sys.argv[2]
replies = 0
for model in ("fast", "balanced"):
    for run in (1, 2):
        def trial(kind):
            path = root / f"answers-{tier}-{kind}" / f"{model}-{run}.json"
            sample = json.loads(path.read_text(encoding="utf8"))
            if sample["weights"] != kind or sample["seed"] != 41 + run:
                raise ValueError("Trial mismatch")
            return [(r["task"], r["answer"], r["finish"]) for r in sample["answers"]]
        original, current = trial("retain"), trial("mmap")
        if len(original) != 20 or original != current:
            raise ValueError(f"Repacked results changed for {tier}, {model}, {run}")
        replies += len(original)
print("PASS", tier, replies, "replies identical with or without mapped-page advice")
PY
}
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
        ('com/microsoft/onnxruntime/onnxruntime/1.32.0/onnxruntime-1.32.0.jar', ORT, 'ort.jar'),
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
    row, = [r for r in models if r["tier"] == tier and not r.get("manualOnly")]
    if any(pin[k] != row[k] for k in ("bytes", "url", "sha256")) or pin["name"] != row["filename"]:
        raise SystemExit("Catalog and benchmark disagree")
    fetch(pin["url"], Path(sys.argv[1]) / pin["name"], pin["sha256"], pin["bytes"], timeout=300)
PY
    bash scripts/bootstrap.sh
    python3 scripts/apply-native-patches.py
    c++ -O2 -march=armv8-a -std=c++17 native/cpu_dispatch.cpp -o "$out/pocket-cpu"
    build_worker generic armv8-a
    export POCKET_LLAMA_CPU_MODE=generic
    compare_chat answers 'Pocket Llama CPU: generic (selected in settings)'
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
  accelerated)
    # Auto detection is never bypassed. With only the middle worker present
    # even an I8MM host can exercise fallback to the DOTPROD path.
    unset POCKET_LLAMA_CPU_MODE
    build_worker dot armv8.2-a+fp16+dotprod
    "$out/pocket-cpu" --version > "$out/dot-version.log" 2>&1
    if grep -F 'Pocket Llama CPU: fast (FP16 + DOTPROD)' "$out/dot-version.log"; then
        for weights in retain mmap no-repack read; do
            compare_chat "answers-dot-$weights" 'Pocket Llama CPU: fast (FP16 + DOTPROD)' "$weights"
        done
        compare_replies "dot"
    else
        echo 'DOTPROD unavailable on this ARM runner'
    fi
    build_worker fast armv8.2-a+fp16+dotprod+i8mm
    "$out/pocket-cpu" --version > "$out/fast-version.log" 2>&1
    if grep -F 'Pocket Llama CPU: fast (FP16 + DOTPROD + I8MM)' "$out/fast-version.log"; then
        for weights in retain mmap no-repack read; do
            compare_chat "answers-fast-$weights" 'Pocket Llama CPU: fast (FP16 + DOTPROD + I8MM)' "$weights"
        done
        compare_replies "fast"
    else
        echo 'I8MM unavailable on this ARM runner'
    fi
    POCKET_LLAMA_CPU_MODE=generic "$out/pocket-cpu" --version > "$out/forced.log" 2>&1
    grep -F 'Pocket Llama CPU: generic (selected in settings)' "$out/forced.log"
    ;;
  *) echo 'Expected models, paired, reader, chat or accelerated' >&2; exit 2 ;;
esac
