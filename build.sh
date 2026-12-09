#!/usr/bin/env bash
# Builds the DeX+ LSPosed module.
# Signing uses KEYSTORE, KEY_ALIAS, KEYSTORE_PASSWORD, and KEY_PASSWORD.
# Set UNSIGNED=1 to skip signing (e.g. for CI compile checks).
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -z "${TMPDIR:-}" ] && [ -d /data/data/com.termux/files/usr/tmp ]; then
    TMPDIR="/data/data/com.termux/files/usr/tmp"
fi

AUTO_CLEAN_BUILD_DIR=0
if [ -z "${BUILD_DIR:-}" ]; then
    BUILD_DIR="$(mktemp -d "${TMPDIR:-/tmp}/dexplus_build.XXXXXX")"
    AUTO_CLEAN_BUILD_DIR=1
    trap 'if [ "$AUTO_CLEAN_BUILD_DIR" = "1" ]; then rm -rf "$BUILD_DIR"; fi' EXIT
else
    rm -rf "$BUILD_DIR"
    mkdir -p "$BUILD_DIR"
fi

ANDROID_JAR="${ANDROID_JAR:-/data/data/com.termux/files/usr/share/java/android.jar}"
FINAL_APK="${FINAL_APK:-$PROJECT_DIR/DexPlus.apk}"
UNSIGNED="${UNSIGNED:-0}"

if [ -n "${FRAMEWORK_RES:-}" ] && [ -f "$FRAMEWORK_RES" ]; then
    LINK_INPUT="$FRAMEWORK_RES"
else
    LINK_INPUT="$ANDROID_JAR"
fi

if [ ! -f "$ANDROID_JAR" ]; then
    echo "android.jar not found. Set ANDROID_JAR." >&2
    exit 1
fi

if [ "$UNSIGNED" != "1" ]; then
    if [ -z "${KEYSTORE:-}" ]; then
        KEYSTORE="$PROJECT_DIR/keystore.jks"
    fi
    if [ ! -f "$KEYSTORE" ]; then
        echo "Keystore not found. Set KEYSTORE to your signing keystore." >&2
        exit 1
    fi
    if [ -z "${KEYSTORE_PASSWORD:-}" ] || [ -z "${KEY_ALIAS:-}" ] || [ -z "${KEY_PASSWORD:-}" ]; then
        echo "Set KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD." >&2
        exit 1
    fi
fi

mkdir -p "$BUILD_DIR/compiled_res" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

echo "[1/5] Compiling resources..."
aapt2 compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/compiled_res/res.zip"
aapt2 link \
    -I "$LINK_INPUT" \
    --manifest "$PROJECT_DIR/AndroidManifest.xml" \
    -A "$PROJECT_DIR/assets" \
    --java "$BUILD_DIR/gen" \
    -o "$BUILD_DIR/unsigned_unaligned.apk" \
    "$BUILD_DIR/compiled_res/res.zip"

echo "[2/5] Compiling Java..."
mapfile -d '' -t JAVA_SOURCES < <(find "$PROJECT_DIR/src" "$BUILD_DIR/gen" -name "*.java" -print0)
javac \
    -source 11 -target 11 \
    -cp "$ANDROID_JAR" \
    -d "$BUILD_DIR/classes" \
    "${JAVA_SOURCES[@]}"

echo "[3/5] Dexing module classes..."
mapfile -d '' -t DEX_CLASSES < <(find "$BUILD_DIR/classes/com/udunus/dexplus" -name "*.class" -print0)
if command -v d8 >/dev/null 2>&1; then
    d8 --release --lib "$ANDROID_JAR" --min-api 31 --output "$BUILD_DIR/dex" "${DEX_CLASSES[@]}"
else
    if [ -z "${R8_JAR:-}" ] && [ -f /data/data/com.termux/files/usr/share/java/r8.jar ]; then
        R8_JAR="/data/data/com.termux/files/usr/share/java/r8.jar"
    fi
    if [ -z "${R8_JAR:-}" ] || [ ! -f "$R8_JAR" ]; then
        echo "d8 is not on PATH and R8_JAR is not set." >&2
        exit 1
    fi
    java -cp "$R8_JAR" com.android.tools.r8.D8 \
        --release \
        --lib "$ANDROID_JAR" \
        --min-api 31 \
        --output "$BUILD_DIR/dex" \
        "${DEX_CLASSES[@]}"
fi

echo "[4/5] Packaging (uncompressed DEX + zipalign)..."
DEX_FILES=()
for dex in "$BUILD_DIR/dex"/classes*.dex; do
    [ -f "$dex" ] && DEX_FILES+=("$(basename "$dex")")
done
if [ "${#DEX_FILES[@]}" -eq 0 ]; then
    echo "No classes*.dex produced by d8." >&2
    exit 1
fi
# Store classes*.dex uncompressed (-0) so ART can mmap DEX directly with lower RAM usage.
(cd "$BUILD_DIR/dex" && jar -u0f "$BUILD_DIR/unsigned_unaligned.apk" "${DEX_FILES[@]}")
zipalign -f -p 4 "$BUILD_DIR/unsigned_unaligned.apk" "$BUILD_DIR/unsigned_aligned.apk"

if [ "$UNSIGNED" = "1" ]; then
    cp "$BUILD_DIR/unsigned_aligned.apk" "$FINAL_APK"
    echo "[5/5] Skipped signing (UNSIGNED=1)."
    echo "Build successful (unsigned): $FINAL_APK"
    exit 0
fi

echo "[5/5] Signing & verifying..."
export KEYSTORE_PASSWORD KEY_PASSWORD
apksigner sign \
    --v1-signing-enabled true \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --v4-signing-enabled false \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "env:KEYSTORE_PASSWORD" \
    --key-pass "env:KEY_PASSWORD" \
    --out "$FINAL_APK" \
    "$BUILD_DIR/unsigned_aligned.apk"

apksigner verify --verbose "$FINAL_APK" >/dev/null
echo "Build successful: $FINAL_APK"
