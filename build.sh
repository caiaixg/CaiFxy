#!/usr/bin/env bash
# 云端构建脚本：不依赖 Gradle，仅使用 API19 平台 + build-tools 19.1 + JDK8
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="$ROOT/.sdk"
TMP="$ROOT/.buildtmp"
OUT="$ROOT/dist"

rm -rf "$TMP"
mkdir -p "$TMP" "$OUT" "$SDK/platforms" "$SDK/build-tools"

echo "== [1/8] restore launcher icon =="
mkdir -p "$ROOT/res/drawable"
base64 -d "$ROOT/tools/ic_launcher.b64" > "$ROOT/res/drawable/ic_launcher.png"

echo "== [2/8] prepare Android API 19 platform =="
if [ -z "$(find "$SDK/platforms" -name android.jar -type f -print -quit)" ]; then
  curl -fsSL --retry 2 -o "$TMP/android19.zip" https://dl.google.com/android/repository/android-19_r04.zip
  unzip -q -o "$TMP/android19.zip" -d "$TMP/platform"
  PDIR="$(dirname "$(find "$TMP/platform" -name android.jar -type f -print -quit)")"
  mkdir -p "$SDK/platforms/android-19"
  cp -R "$PDIR"/. "$SDK/platforms/android-19/"
fi
AJAR="$(find "$SDK/platforms" -name android.jar -type f -print -quit)"
test -n "$AJAR"

echo "== [3/8] prepare build-tools 19.1.0 =="
if [ -z "$(find "$SDK/build-tools" -name aapt -type f -print -quit)" ]; then
  curl -fsSL --retry 2 -o "$TMP/bt.zip" https://dl.google.com/android/repository/build-tools_r19.1-linux.zip
  unzip -q -o "$TMP/bt.zip" -d "$TMP/bt"
  BDIR="$(dirname "$(find "$TMP/bt" -name aapt -type f -print -quit)")"
  mkdir -p "$SDK/build-tools/19.1.0"
  cp -R "$BDIR"/. "$SDK/build-tools/19.1.0/"
fi
BT="$(dirname "$(find "$SDK/build-tools" -name aapt -type f -print -quit)")"
chmod +x "$BT/aapt" "$BT/dx" "$BT/zipalign"

echo "== [4/8] generate R.java =="
mkdir -p "$TMP/gen" "$TMP/classes"
"$BT/aapt" package -f -m -J "$TMP/gen" -M "$ROOT/AndroidManifest.xml" -S "$ROOT/res" -I "$AJAR"

echo "== [5/8] compile Java (source/target 1.7) =="
find "$ROOT/src" "$TMP/gen" -name '*.java' -print > "$TMP/sources.txt"
javac -source 1.7 -target 1.7 -encoding UTF-8 -bootclasspath "$AJAR" \
  -classpath "$AJAR" -d "$TMP/classes" @"$TMP/sources.txt"

echo "== [6/8] dex + package =="
"$BT/dx" --dex --output="$TMP/classes.dex" "$TMP/classes"
"$BT/aapt" package -f -M "$ROOT/AndroidManifest.xml" -S "$ROOT/res" \
  -I "$AJAR" -F "$TMP/unsigned.apk"
(cd "$TMP" && "$BT/aapt" add unsigned.apk classes.dex)
"$BT/zipalign" -f 4 "$TMP/unsigned.apk" "$TMP/aligned.apk"

echo "== [7/8] sign with v1 (jarsigner, Android 4.4 compatible) =="
keytool -genkeypair -alias carkey -keyalg RSA -keysize 2048 -validity 10000 \
  -keystore "$TMP/car.keystore" -storepass car1234 -keypass car1234 \
  -dname "CN=CarHotspot, OU=Personal, O=Personal, L=CN, ST=CN, C=CN" -noprompt >/dev/null 2>&1
jarsigner -verbose -sigalg SHA256withRSA -digestalg SHA256 \
  -keystore "$TMP/car.keystore" -storepass car1234 -keypass car1234 \
  -signedjar "$OUT/CarHotspotSwitch_v1.0.apk" "$TMP/aligned.apk" carkey >/dev/null

echo "== [8/8] verify and emit artifacts =="
jarsigner -verify "$OUT/CarHotspotSwitch_v1.0.apk"
"$BT/aapt" dump badging "$OUT/CarHotspotSwitch_v1.0.apk" > "$OUT/badging.txt" 2>&1 || true
cat "$OUT/badging.txt"
base64 -w 0 "$OUT/CarHotspotSwitch_v1.0.apk" > "$OUT/apk.b64"
rm -f "$OUT"/apk_part_*
split -b 60000 -d -a 2 "$OUT/apk.b64" "$OUT/apk_part_"
ls -lh "$OUT"
