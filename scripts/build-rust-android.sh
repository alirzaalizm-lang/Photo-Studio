#!/usr/bin/env bash
# Build libgraphix_bridge.so (the PhotoCraft engine + Graphix JNI bridge) for Android.
#
# The bridge crate is copied into the pinned upstream checkout (`upstream/photocraft`, a git
# submodule) as `apps/graphix-bridge`, so it compiles as a member of the upstream workspace with
# upstream's Cargo.lock, [patch] table, profiles and rust-toolchain.toml. Upstream files are not
# edited; the copied directory is untracked inside the submodule.
#
# Requirements: rustup, cargo-ndk (`cargo install cargo-ndk --locked`), an Android NDK
# (ANDROID_NDK_HOME or ANDROID_NDK_ROOT), and the Rust Android targets for the upstream toolchain.
#
# Environment:
#   ABIS              space-separated Android ABIs (default: "arm64-v8a x86_64")
#   ANDROID_PLATFORM  minimum API level the native code links against (default: 24)
#   OUT               jniLibs output directory (default: android/app/src/main/jniLibs)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
UP="$ROOT/upstream/photocraft"
ABIS="${ABIS:-arm64-v8a x86_64}"
PLATFORM="${ANDROID_PLATFORM:-24}"
OUT="${OUT:-$ROOT/android/app/src/main/jniLibs}"

if [ ! -f "$UP/Cargo.toml" ]; then
  echo "error: upstream checkout missing; run: git submodule update --init --depth 1" >&2
  exit 1
fi

# Overlay the bridge crate into the upstream workspace.
rm -rf "$UP/apps/graphix-bridge"
cp -R "$ROOT/rust/graphix-bridge" "$UP/apps/graphix-bridge"

cd "$UP"

# Install the Android targets for the toolchain upstream pins (rust-toolchain.toml).
for abi in $ABIS; do
  case "$abi" in
    arm64-v8a) triple=aarch64-linux-android ;;
    armeabi-v7a) triple=armv7-linux-androideabi ;;
    x86_64) triple=x86_64-linux-android ;;
    x86) triple=i686-linux-android ;;
    *) echo "error: unknown ABI $abi" >&2; exit 1 ;;
  esac
  rustup target add "$triple" >/dev/null
done

# Upstream's release profile uses thin LTO with one codegen unit, which roughly triples build
# time. These overrides keep opt-level 3 (pixel code stays fast) while building in parallel.
# Set CARGO_PROFILE_RELEASE_LTO=thin and CARGO_PROFILE_RELEASE_CODEGEN_UNITS=1 to match upstream.
export CARGO_PROFILE_RELEASE_LTO="${CARGO_PROFILE_RELEASE_LTO:-false}"
export CARGO_PROFILE_RELEASE_CODEGEN_UNITS="${CARGO_PROFILE_RELEASE_CODEGEN_UNITS:-16}"
export CARGO_PROFILE_RELEASE_DEBUG="${CARGO_PROFILE_RELEASE_DEBUG:-0}"
export CARGO_PROFILE_RELEASE_STRIP="${CARGO_PROFILE_RELEASE_STRIP:-symbols}"
# 16 KB page alignment (required for Android 15+ devices with 16 KB pages).
for t in AARCH64_LINUX_ANDROID X86_64_LINUX_ANDROID ARMV7_LINUX_ANDROIDEABI I686_LINUX_ANDROID; do
  export "CARGO_TARGET_${t}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
done

args=()
for abi in $ABIS; do args+=(-t "$abi"); done

mkdir -p "$OUT"
cargo ndk "${args[@]}" --platform "$PLATFORM" -o "$OUT" build --release -p graphix-bridge
echo "built: $(find "$OUT" -name 'libgraphix_bridge.so' -printf '%p (%s bytes)\n' | tr '\n' ' ')"
