#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUST_DIR="$ROOT_DIR/rust"
JNILIBS_DIR="$ROOT_DIR/android/app/src/main/jniLibs"
OUT_KOTLIN="$ROOT_DIR/android/app/src/main/java"

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
NDK_DIR="${ANDROID_NDK_HOME:-$(ls -d "$SDK_DIR"/ndk/*/ 2>/dev/null | sort -V | tail -n 1 | sed 's:/$::')}"
if [ -z "$NDK_DIR" ] || [ ! -d "$NDK_DIR" ]; then
  echo "Android NDK not found under $SDK_DIR/ndk" >&2
  exit 1
fi

TOOLCHAIN="$NDK_DIR/toolchains/llvm/prebuilt/linux-x86_64/bin"
API=26
PROFILE="${1:-release}"
CARGO_FLAG=""
PROFILE_DIR="debug"
if [ "$PROFILE" = "release" ]; then
  CARGO_FLAG="--release"
  PROFILE_DIR="release"
fi

export CARGO_HOME="${CARGO_HOME:-$ROOT_DIR/.cache/cargo}"
OFFLINE_FLAG=""
if [ -d "$ROOT_DIR/.cache/cargo/registry" ]; then
  OFFLINE_FLAG="--offline"
fi

build_target() {
  local rust_target="$1"
  local abi="$2"
  local clang_prefix="$3"
  local target_upper
  target_upper="$(echo "$rust_target" | tr '[:lower:]-' '[:upper:]_')"
  local target_under
  target_under="$(echo "$rust_target" | tr '-' '_')"

  echo "==> Building $rust_target ($abi, $PROFILE)..."
  env \
    "CC_${target_under}=${TOOLCHAIN}/${clang_prefix}${API}-clang" \
    "CXX_${target_under}=${TOOLCHAIN}/${clang_prefix}${API}-clang++" \
    "AR_${target_under}=${TOOLCHAIN}/llvm-ar" \
    "CARGO_TARGET_${target_upper}_LINKER=${TOOLCHAIN}/${clang_prefix}${API}-clang" \
    cargo build --manifest-path "$RUST_DIR/Cargo.toml" $OFFLINE_FLAG $CARGO_FLAG --target "$rust_target" --lib

  mkdir -p "$JNILIBS_DIR/$abi"
  cp "$RUST_DIR/target/$rust_target/$PROFILE_DIR/libmiso_core.so" "$JNILIBS_DIR/$abi/libmiso_core.so"
}

build_target aarch64-linux-android arm64-v8a aarch64-linux-android
build_target armv7-linux-androideabi armeabi-v7a armv7a-linux-androideabi
build_target x86_64-linux-android x86_64 x86_64-linux-android

echo "==> Generating UniFFI Kotlin bindings..."
(
  cd "$RUST_DIR"
  cargo build $OFFLINE_FLAG --lib
  cargo run $OFFLINE_FLAG --features bindgen --bin uniffi-bindgen -- \
    generate --library "$RUST_DIR/target/debug/libmiso_core.so" \
    --language kotlin \
    --no-format \
    --out-dir "$OUT_KOTLIN"
)

echo "==> Done. Shared libraries:"
ls -lh "$JNILIBS_DIR"/*/libmiso_core.so
