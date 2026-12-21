#!/usr/bin/env bash
# Manual build with SDK tools only (no Gradle, no dependency downloads).
# Requires ANDROID_HOME (or ANDROID_SDK_ROOT) pointing at an Android SDK
# with build-tools 36.0.0 and platform android-36.
# Signing: set KEYSTORE_PASS to your own keystore password. The keystore
# (keystore.jks) is generated locally on first build and must never be
# committed to version control.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ]; then
  echo "Set ANDROID_HOME to your Android SDK directory." >&2
  exit 1
fi
: "${KEYSTORE_PASS:?Set KEYSTORE_PASS to your keystore password}"
BT="$SDK/build-tools/36.0.0"
ANDROID_JAR="$SDK/platforms/android-36/android.jar"
OUT=build

# dictionary asset: stored in the repo as split gzip+base64 parts
# (dict-data/dict.txt.gz.b64.part*) because of upload size limits;
# assemble it before packaging.
if [ ! -f app/src/main/assets/dict.txt ]; then
  mkdir -p app/src/main/assets
  cat dict-data/dict.txt.gz.b64.part1 dict-data/dict.txt.gz.b64.part2 \
    | base64 -d | gzip -d > app/src/main/assets/dict.txt
fi

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

# resources
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  -A app/src/main/assets \
  --java "$OUT/gen" \
  "$OUT/res.zip"

# java sources
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -encoding UTF-8 -source 8 -target 8 \
  -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" @"$OUT/sources.txt"

# dex
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

# package
cp "$OUT/app-unsigned.apk" "$OUT/app-with-dex.apk"
(cd "$OUT/dex" && zip -q ../app-with-dex.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/app-with-dex.apk" "$OUT/app-aligned.apk"

# signing key (self-signed, generated locally; never commit it)
if [ ! -f keystore.jks ]; then
  keytool -genkeypair -keystore keystore.jks -alias minimalime \
    -keyalg RSA -keysize 2048 -validity 36500 \
    -storepass "$KEYSTORE_PASS" -keypass "$KEYSTORE_PASS" \
    -dname "CN=MinimalIME, O=MinimalIME, C=CN"
fi
APK_OUT="${1:-minimal-ime-26key.apk}"
"$BT/apksigner" sign --ks keystore.jks --ks-pass "pass:$KEYSTORE_PASS" \
  --key-pass "pass:$KEYSTORE_PASS" \
  --out "$APK_OUT" \
  "$OUT/app-aligned.apk"
echo "APK built:"
ls -la "$APK_OUT"
