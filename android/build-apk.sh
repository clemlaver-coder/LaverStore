#!/usr/bin/env bash
# Construit l'APK "Laver Store" sans Gradle : aapt2 + javac + d8 + zipalign + apksigner.
# Prérequis : JDK 17, SDK Android (platforms;android-34, build-tools;34.0.0), python3.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK:-${ANDROID_HOME:-/tmp/tools/sdk}}"
JDK="${JAVA_HOME:-/tmp/tools/jdk}"
BT="$SDK/build-tools/34.0.0"
AJ="$SDK/platforms/android-34/android.jar"
export PATH="$JDK/bin:$PATH"

OUT="$ROOT/build"
APK_NAME="LaverStore.apk"
KEYSTORE="$ROOT/keystore/laverstore.jks"
KS_PASS="laverstore"
KS_ALIAS="laverstore"

if [ ! -f "$BT/aapt2" ]; then echo "build-tools introuvables: $BT" >&2; exit 1; fi
if [ ! -f "$AJ" ]; then echo "android.jar introuvable: $AJ" >&2; exit 1; fi

echo "[1/8] Icônes"
python3 "$ROOT/scripts/make_icons.py" >/dev/null

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/keystore"

echo "[2/8] Compilation des ressources"
"$BT/aapt2" compile --dir "$ROOT/res" -o "$OUT/res.zip"

echo "[3/8] Édition des liens"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$AJ" \
  --manifest "$ROOT/AndroidManifest.xml" \
  --java "$OUT" \
  --min-sdk-version 24 \
  --target-sdk-version 34 \
  --auto-add-overlay \
  "$OUT/res.zip"

echo "[4/8] Compilation Java"
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$AJ" -classpath "$AJ" \
  -d "$OUT/classes" \
  $(find "$ROOT/java" "$OUT/com" -name '*.java')

echo "[5/8] Conversion en DEX"
"$BT/d8" --release --lib "$AJ" --min-api 24 --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

echo "[6/8] Assemblage"
cp "$OUT/base.apk" "$OUT/app-unsigned.apk"
(cd "$OUT/dex" && zip -q -j "$OUT/app-unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"

echo "[7/8] Signature"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -keystore "$KEYSTORE" -alias "$KS_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=Laver Store, O=Clemlaver, C=FR" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KS_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$OUT/$APK_NAME" "$OUT/app-aligned.apk"

echo "[8/8] Vérification"
"$BT/apksigner" verify --print-certs "$OUT/$APK_NAME" | head -3
"$BT/aapt2" dump badging "$OUT/$APK_NAME" | grep -E "^(package|application-label|launchable-activity|sdkVersion|targetSdkVersion)"
ls -lh "$OUT/$APK_NAME"
echo "OK -> $OUT/$APK_NAME"
