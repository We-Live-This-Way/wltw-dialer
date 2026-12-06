#!/bin/bash
# Manual APK build (no Gradle daemon) for WLTW Dialer.
#
# Why this exists: Gradle builds its APK by talking to a Gradle daemon
# over a loopback TCP connection. In this VM raw TCP (including
# loopback) is intercepted by the runtime network sandbox, so the
# Gradle client can never reach its daemon ("Could not receive a
# message from the daemon"). The Gradle project files (build.gradle
# etc.) are still in this folder and are the canonical project — on a
# normal machine `gradle assembleDebug` builds the same app (use
# Gradle 8.5: AGP 8.2.2 + Gradle 9.5 breaks once a real dependency
# exists — see LINPHONE_BUILD_NOTES.md).
#
# This script builds the identical APK with the SDK command-line tools
# only: aapt2 -> javac -> d8 -> zipalign -> apksigner. No network needed.
#
# Linphone SDK (VoIP, since v1.11.0): the AAR lives at
# ../wltw-dialer/linphone/linphone-sdk-android-5.4.128.aar. The script
# extracts it (classes.jar on the javac/d8 classpath, assets/ and the
# arm64-v8a + armeabi-v7a .so files into the APK). If the AAR is
# missing the build stops — it never silently builds an APK without
# VoIP in it.
#
# Signing: the app is signed with the persistent keystore at
# ../wltw-dialer/keystore/wltw-dialer.keystore (alias wltw-dialer).
# Its password lives in ../wltw-dialer/keystore/keystore.pass on this
# machine only — it is not in this script, not in the README, and
# never leaves the workspace. If the keystore is missing the build
# STOPS: it must never silently create a new key, because a new key
# would not install over the version Court already has.
#
# NOTE (2026-12-04): v1.10.7 shipped as a Gradle DEBUG build from
# Maushaus, not from this script, so Court's phone currently has the
# debug signature. An APK from this script (release key) will NOT
# install over it — Court would have to uninstall first (and re-enter
# Settings). Ship debug builds from Maushaus until someone decides
# to switch the whole line to the release key.
#
# Usage:  ./build-apk-manual.sh
# Output: ../WeLiveThisWay-Dialer.apk
set -e
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="$(dirname "$ROOT")/WeLiveThisWay-Dialer.apk"
KEYSTORE_DIR="$(dirname "$ROOT")/wltw-dialer/keystore"
KEYSTORE="$KEYSTORE_DIR/wltw-dialer.keystore"
PASSFILE="$KEYSTORE_DIR/keystore.pass"
AAR="$(dirname "$ROOT")/wltw-dialer/linphone/linphone-sdk-android-5.4.128.aar"
SDK="$HOME/Android/Sdk"
BT="$SDK/build-tools/34.0.0"
export JAVA_HOME="$HOME/workspace/tools/jdk-17.0.21+9"
export PATH="$JAVA_HOME/bin:$PATH"
BUILD="$ROOT/build-manual"

if [ ! -f "$AAR" ]; then
  echo "ERROR: Linphone AAR not found at $AAR" >&2
  echo "The dialer needs it since v1.11.0 — fetch it first (see LINPHONE_BUILD_NOTES.md)." >&2
  exit 1
fi
if [ ! -f "$KEYSTORE" ] || [ ! -f "$PASSFILE" ]; then
  echo "ERROR: release keystore not found at $KEYSTORE" >&2
  echo "Refusing to create a new key: it would not install over Court's current build." >&2
  exit 1
fi

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex" "$BUILD/aar"
echo "== 0. Unpack Linphone AAR"
unzip -q -o "$AAR" -d "$BUILD/aar"

echo "== 1. Compile resources (aapt2 compile)"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o "$BUILD/compiled.zip"
"$BT/aapt2" compile --dir "$BUILD/aar/res" -o "$BUILD/compiled-aar.zip"

echo "== 2. Link APK + generate R.java (aapt2 link)"
"$BT/aapt2" link -o "$BUILD/app-unsigned.apk" \
  -I "$SDK/platforms/android-34/android.jar" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -R "$BUILD/compiled.zip" -R "$BUILD/compiled-aar.zip" \
  --java "$BUILD/gen" --auto-add-overlay

echo "== 3. Compile Java (javac)"
find "$BUILD/gen" "$ROOT/app/src/main/java" -name '*.java' > "$BUILD/sources.txt"
javac -encoding UTF-8 \
  -cp "$SDK/platforms/android-34/android.jar:$BUILD/aar/classes.jar" \
  -d "$BUILD/classes" @"$BUILD/sources.txt"

echo "== 4. Dex (d8)"
(cd "$BUILD/classes" && jar --create --file ../classes.jar .)
"$BT/d8" --output "$BUILD/dex" "$BUILD/classes.jar" "$BUILD/aar/classes.jar" \
  --lib "$SDK/platforms/android-34/android.jar"

echo "== 5. Add classes.dex + Linphone assets and native libs to APK"
(cd "$BUILD/dex" && zip -q ../app-unsigned.apk classes.dex)
(cd "$BUILD/aar" && zip -q -r "$BUILD/app-unsigned.apk" assets)
for abi in arm64-v8a armeabi-v7a; do
  mkdir -p "$BUILD/stage/lib/$abi"
  cp "$BUILD/aar/jni/$abi/"*.so "$BUILD/stage/lib/$abi/"
done
(cd "$BUILD/stage" && zip -q -0 -r "$BUILD/app-unsigned.apk" lib)

echo "== 6. Align (zipalign)"
"$BT/zipalign" -f 4 "$BUILD/app-unsigned.apk" "$BUILD/app-aligned.apk"

echo "== 7. Sign (apksigner, WLTW Dialer keystore)"
"$BT/apksigner" sign --ks "$KEYSTORE" \
  --ks-pass "pass:$(cat "$PASSFILE")" --key-pass "pass:$(cat "$PASSFILE")" \
  --out "$OUT" "$BUILD/app-aligned.apk"

echo "== 8. Verify"
"$BT/apksigner" verify "$OUT"
"$BT/aapt" dump badging "$OUT" | head -8
ls -lh "$OUT"
echo "DONE: $OUT"
