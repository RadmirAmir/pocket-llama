#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
target=$1
case "$target" in
  aarch64-linux-android) output="$root/app/src/main/jniLibs/arm64-v8a/libpocket_pokka.so" ;;
  x86_64-linux-android) output="$root/build/pokka-test/pocket-tts" ;;
  *) echo "Expected an Android arm64 or x86_64 Rust target" >&2; exit 2 ;;
esac
revision="$(python3 -c 'import json;print(json.load(open("pokka.lock.json"))["runtime"])')"
src="$root/build/pokka-$target"
mkdir -p "$src" "$(dirname "$output")"
if [[ ! -d "$src/.git" ]]; then git init -q "$src"; fi
if ! git -C "$src" cat-file -e "$revision^{commit}" 2>/dev/null; then
    git -C "$src" fetch --no-tags --depth=1 https://github.com/bgub/pokka.git "$revision"
fi
git -C "$src" checkout --quiet --detach "$revision"
test "$(git -C "$src" rev-parse HEAD)" = "$revision"
mkdir -p "$src/rust/pokka-core/src/bin"
cp native/pocket-tts.rs "$src/rust/pokka-core/src/bin/pocket-tts.rs"
mkdir -p "$src/rust/pokka-core/src/bin/spoken"
cp native/spoken/*.rs "$src/rust/pokka-core/src/bin/spoken/"
ndk="$(dirname "$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -name "$target""29-clang" -print -quit)")"
test -x "$ndk/$target""29-clang"
# The upstream AArch64 DOTPROD intrinsics require stable Rust 1.98+.
toolchain=1.100.1
rustup toolchain install "$toolchain" --profile minimal --target "$target"
if [[ "$target" == "x86_64-linux-android" ]]; then
    cargo "+$toolchain" test --locked --manifest-path "$src/rust/Cargo.toml" -p pokka-core --bin pocket-tts
fi
export RUSTFLAGS="-C linker=$ndk/$target""29-clang -C link-arg=-Wl,-z,max-page-size=16384"
cargo "+$toolchain" build --locked --manifest-path "$src/rust/Cargo.toml" -p pokka-core --release --target "$target" --bin pocket-tts
"$ndk/llvm-strip" --strip-all -o "$output" "$src/rust/target/$target/release/pocket-tts"
chmod 755 "$output"
"$ndk/llvm-readelf" -l "$output" | grep LOAD
