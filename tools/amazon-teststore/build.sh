#!/bin/bash
# Stand-in Amazon Appstore for an emulator: simulates the store's answers, NOT Amazon's servers.
# Usage: tools/amazon-teststore/build.sh <outdir> <app-amazon-release.apk>
#   -> <outdir>/store.apk and <outdir>/app-test.apk (throwaway key, debug signature; never upload).
# Install both on a throwaway emulator, then pick a scenario before starting the app:
#   adb shell settings put global fake_slow 12000   # ms for account and history answers
#   adb shell settings put global fake_missing 1    # Amazon does not return unlock_pro
#   adb shell settings put global fake_noprice 1    # product without a price
# Logs: adb logcat -s TESTSTORE ScreenDockBilling
# An old AAB becomes an APK with: bundletool build-apks --mode=universal
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; mkdir -p "$1"; OUT="$(cd "$1" && pwd)"; APP="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"; BT="$SDK/build-tools/36.0.0"; PLATFORM="$SDK/platforms/android-36/android.jar"
JAR="$(find "$HOME/.gradle/caches/modules-2" -name 'amazon-appstore-sdk-3.0.8.jar' | head -1)"
SIGN=("$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android)
W="$(mktemp -d)"; cd "$W"; mkdir -p assets out key/assets
openssl genrsa -out k.pem 2048 2>/dev/null
openssl pkcs8 -topk8 -nocrypt -in k.pem -outform DER -out assets/k.der
openssl rsa -in k.pem -pubout -out key/assets/AppstoreAuthenticationKey.pem 2>/dev/null
find "$HERE/src" -name '*.java' -print0 | xargs -0 javac -nowarn -source 8 -target 8 -cp "$PLATFORM:$JAR" -d out
find out -name '*.class' -print0 | xargs -0 "$BT/d8" --min-api 24 --lib "$PLATFORM" --output . "$JAR"
"$BT/aapt2" link -o s.apk --manifest "$HERE/AndroidManifest.xml" -I "$PLATFORM" -A assets
zip -qj s.apk classes.dex; "$BT/zipalign" -f 4 s.apk s2.apk; "${SIGN[@]}" --out "$OUT/store.apk" s2.apk
cp "$APP" a.apk; (cd key && zip -q ../a.apk assets/AppstoreAuthenticationKey.pem); zip -qd a.apk 'META-INF/*' >/dev/null || true
"$BT/zipalign" -f -P 16 4 a.apk a2.apk; "${SIGN[@]}" --out "$OUT/app-test.apk" a2.apk
ls -l "$OUT/store.apk" "$OUT/app-test.apk"
