#!/usr/bin/env bash
# Builds the native core for the app: Concord's libconcord.so (pinned release) and the app's
# JNI glue libkankibox.so, for every ABI the app ships, into app/src/main/jniLibs.
set -euo pipefail

readonly CONCORD_REPO="https://github.com/concord-net/concord"
readonly CONCORD_TAG="v0.1.0+3"
readonly CONCORD_COMMIT="62ba5f98e7de41dc517dc0166fa4b15f241a26c4"
readonly API_LEVEL=26

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
work="${KB_CORE_WORK:-$root/build/core}"
ndk="${ANDROID_NDK_HOME:-}"
if (($# > 0)); then
  abis=("$@")
else
  abis=(arm64-v8a armeabi-v7a x86_64)
fi

die() { printf 'build-core: %s\n' "$*" >&2; exit 1; }

[[ -n "$ndk" && -d "$ndk/toolchains/llvm/prebuilt/linux-x86_64" ]] \
  || die "ANDROID_NDK_HOME must point to an Android NDK (linux-x86_64)"
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"

triple_of() {
  case "$1" in
    arm64-v8a) echo aarch64-linux-android ;;
    armeabi-v7a) echo armv7-linux-androideabi ;;
    x86_64) echo x86_64-linux-android ;;
    *) die "unknown ABI $1" ;;
  esac
}

clang_of() {
  case "$1" in
    armv7-linux-androideabi) echo "$llvm/armv7a-linux-androideabi${API_LEVEL}-clang" ;;
    *) echo "$llvm/$1${API_LEVEL}-clang" ;;
  esac
}

fetch_concord() {
  local src="$work/concord"
  # Fetched into place rather than cloned: a restored build cache leaves target/ here without the
  # checkout, and git clone refuses a directory that is not empty.
  if [[ ! -d "$src/.git" ]]; then
    mkdir -p "$src"
    git -C "$src" init --quiet
    git -C "$src" fetch --quiet --depth 1 "$CONCORD_REPO" "refs/tags/$CONCORD_TAG"
    git -C "$src" checkout --quiet --detach FETCH_HEAD
  fi
  local head
  head="$(git -C "$src" rev-parse HEAD)"
  [[ "$head" == "$CONCORD_COMMIT" ]] || die "Concord checkout is $head, expected $CONCORD_COMMIT"
}

# Exports the cross-compile environment for one Rust target and ABI.
target_env() {
  local triple="$1" abi="$2" cc under upper toolchain
  cc="$(clang_of "$triple")"
  [[ -x "$cc" ]] || die "missing compiler $cc"
  under="${triple//-/_}"
  upper="$(printf '%s' "$under" | tr '[:lower:]' '[:upper:]')"
  # boring-sys builds its own CMake arguments for Android, which recent CMake rejects; it honours
  # a toolchain file that includes the NDK's instead.
  toolchain="$work/$abi.toolchain.cmake"
  # BoringSSL's tests and benchmarks are not shipped, and their feature probes cannot run when
  # cross-compiling.
  printf 'set(ANDROID_ABI "%s")\nset(ANDROID_PLATFORM "android-%s")\nset(BUILD_TESTING OFF CACHE BOOL "" FORCE)\ninclude("%s")\n' \
    "$abi" "$API_LEVEL" "$ndk/build/cmake/android.toolchain.cmake" > "$toolchain"
  export "CC_$under=$cc" "CXX_$under=$cc++" "AR_$under=$llvm/llvm-ar"
  export "CARGO_TARGET_${upper}_LINKER=$cc"
  export "CMAKE_TOOLCHAIN_FILE_$under=$toolchain"
  # bindgen runs the host's libclang, which does not know the NDK sysroot.
  export "BINDGEN_EXTRA_CLANG_ARGS_$under=--sysroot=$llvm/../sysroot --target=$(basename "$cc" | sed 's/-clang$//')"
  # The APK ships no libc++_shared.so for BoringSSL to load.
  export BORING_BSSL_RUST_CPPLIB=c++_static
  export ANDROID_NDK_HOME="$ndk" ANDROID_NDK_ROOT="$ndk"
}

build_abi() {
  local abi="$1" triple out
  triple="$(triple_of "$abi")"
  out="$root/app/src/main/jniLibs/$abi"
  target_env "$triple" "$abi"
  (cd "$work/concord" && cargo build --locked --release -p concord-android --target "$triple")
  mkdir -p "$out"
  install -m 0644 "$work/concord/target/$triple/release/libconcord.so" "$out/libconcord.so"
  # rustup picks the toolchain from the working directory, so build from core/ to get its pin.
  (cd "$root/core" && KB_CONCORD_LIB_DIR="$work/concord/target/$triple/release" \
    cargo build --locked --release --target "$triple")
  install -m 0644 "$root/core/target/$triple/release/libkankibox.so" "$out/libkankibox.so"
  "$llvm/llvm-strip" --strip-unneeded "$out/libconcord.so" "$out/libkankibox.so"
}

fetch_concord
for abi in "${abis[@]}"; do
  build_abi "$abi"
done
