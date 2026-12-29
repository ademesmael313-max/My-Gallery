#!/usr/bin/env bash
# Build the official TDLib JSONJava binding for the two ABIs used by this app.
# Generated source and native outputs stay in .tdlib-build and app/src/main/jniLibs.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TDLIB_REF="${TDLIB_REF:-v1.8.72}"
TDLIB_COMMIT="54c71aa51458b0e4ab6cab2fda1fb61a35ccf607"
EXPECTED_SCHEMA_SHA256="9d1976eb178f1c62adac7397e6b88c70b8975ab1dfe42d2eb6176d22aec6e8ab"
EXPECTED_JSON_CLIENT_SHA256="e92666f288e599d1c55bf5d24774f5e3e890b0999b0629931a7cf627a4323510"
NDK_VERSION="${ANDROID_NDK_VERSION:-23.2.8568313}"
API_LEVEL="26"
ABIS=("arm64-v8a" "armeabi-v7a")
WORK_DIR="${TDLIB_WORK_DIR:-$ROOT_DIR/.tdlib-build}"
SOURCE_DIR="${TDLIB_SOURCE_DIR:-$WORK_DIR/td}"
SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
OPENSSL_DIR="$WORK_DIR/openssl"

fail() {
    echo "error: $*" >&2
    exit 1
}

sha256() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    else
        shasum -a 256 "$1" | awk '{print $1}'
    fi
}

[[ -n "$SDK_ROOT" ]] || fail "Set ANDROID_SDK_ROOT (or ANDROID_HOME) to an Android SDK."
[[ -d "$SDK_ROOT/ndk/$NDK_VERSION" ]] || fail "Install NDK $NDK_VERSION with sdkmanager."
[[ -d "$SDK_ROOT/cmake/3.22.1" ]] || fail "Install CMake 3.22.1 with sdkmanager."

for tool in git java javac javadoc jar make perl php gperf cmake ninja unzip curl awk; do
    command -v "$tool" >/dev/null 2>&1 || fail "Missing required tool: $tool"
done

mkdir -p "$WORK_DIR"
if [[ ! -d "$SOURCE_DIR/.git" ]]; then
    [[ ! -e "$SOURCE_DIR" ]] || fail "$SOURCE_DIR exists but is not a git checkout; choose another TDLIB_SOURCE_DIR."
    git clone --quiet --branch "$TDLIB_REF" --depth 1 \
        https://github.com/tdlib/td.git "$SOURCE_DIR"
fi
actual_commit="$(git -C "$SOURCE_DIR" rev-parse HEAD)"
[[ "$actual_commit" == "$TDLIB_COMMIT" ]] || \
    fail "TDLib source is $actual_commit; expected pinned $TDLIB_COMMIT ($TDLIB_REF)."

schema="$SOURCE_DIR/td/generate/scheme/td_api.tl"
[[ -f "$schema" ]] || fail "Missing pinned TDLib schema: $schema"
[[ "$(sha256 "$schema")" == "$EXPECTED_SCHEMA_SHA256" ]] || \
    fail "TDLib schema hash does not match the verified v1.8.72 schema."
json_client="$ROOT_DIR/app/src/main/java/org/drinkless/tdlib/JsonClient.java"
[[ "$(sha256 "$json_client")" == "$EXPECTED_JSON_CLIENT_SHA256" ]] || \
    fail "JsonClient.java differs from the official v1.8.72 JSONJava binding."

if [[ ! -d "$OPENSSL_DIR" ]]; then
    (
        cd "$SOURCE_DIR/example/android"
        ./build-openssl.sh "$SDK_ROOT" "$NDK_VERSION" "$OPENSSL_DIR" OpenSSL_1_1_1w ""
    )
else
    echo "Using existing generated OpenSSL directory: $OPENSSL_DIR"
fi

(
    cd "$SOURCE_DIR/example/android"
    ./build-tdlib.sh "$SDK_ROOT" "$NDK_VERSION" "$OPENSSL_DIR" \
        c++_static JSONJava "$API_LEVEL" "${ABIS[*]}"
)

readelf_bin="${READELF:-}"
if [[ -z "$readelf_bin" ]]; then
    readelf_bin="$(find "$SDK_ROOT/ndk/$NDK_VERSION/toolchains/llvm/prebuilt" \
        -name llvm-readelf -print -quit 2>/dev/null || true)"
fi
[[ -n "$readelf_bin" && -x "$readelf_bin" ]] || \
    fail "Set READELF to llvm-readelf from the Android NDK."

for abi in "${ABIS[@]}"; do
    built="$SOURCE_DIR/example/android/tdlib/libs/$abi/libtdjsonjava.so"
    [[ -f "$built" ]] || fail "Official build did not produce $built"
    destination="$ROOT_DIR/app/src/main/jniLibs/$abi/libtdjsonjava.so"
    mkdir -p "$(dirname "$destination")"
    cp "$built" "$destination"

    header="$($readelf_bin -h "$destination")"
    if [[ "$abi" == "arm64-v8a" ]]; then
        grep -q 'ELF64' <<<"$header" || fail "$abi is not ELF64"
        grep -q 'AArch64' <<<"$header" || fail "$abi has the wrong machine"
        # TDLib's pinned CMake adds this flag; verify the actual output as well.
        "$readelf_bin" -l "$destination" | awk '$1 == "LOAD" {print $NF}' | \
            grep -qx '0x4000' || fail "arm64-v8a LOAD segments are not 16 KB aligned"
    else
        grep -q 'ELF32' <<<"$header" || fail "$abi is not ELF32"
        grep -q 'ARM' <<<"$header" || fail "$abi has the wrong machine"
    fi
    echo "verified $abi: $destination"
done

echo "TDLib JSONJava native outputs are ready for both requested ABIs."
echo "Build the app with: ./gradlew :app:assembleDebug"
