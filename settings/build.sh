#!/bin/sh
# Builds and signs build/q25-settings.apk without Gradle. Install: adb install -r --no-incremental build/q25-settings.apk
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
BT=$SDK/build-tools/36.0.0
JAR=$SDK/platforms/android-34/android.jar
KS=${KEYSTORE:-../../keys/q25.keystore}
command rm -rf build
mkdir -p build/stubs build/classes build/dex build/gen
# Changes with the source. Settings' search reads everything again when it does (Hook.hookIndex).
ID=$(find src AndroidManifest.xml -type f ! -name .DS_Store | LC_ALL=C sort | xargs shasum | shasum | cut -c1-12)
echo "package com.q25.settings; final class BuildId { static final String ID = \"$ID\"; }" > build/gen/BuildId.java
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -A assets -o build/unsigned.apk build/res.zip
javac --release 11 -cp "$JAR" -d build/stubs $(find stubs -name '*.java')
javac --release 11 -cp "$JAR:build/stubs" -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --min-api 34 --lib "$JAR" --classpath build/stubs --output build/dex $(find build/classes -name '*.class')
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --v4-signing-enabled false --ks "$KS" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android --out build/q25-settings.apk build/aligned.apk
# "GPU mode" also needs this. Install: ksud module install q25-gpu-mode.zip, as root, then restart.
(cd ksu-module && zip -q ../build/q25-gpu-mode.zip module.prop service.sh)
ls -l build/q25-settings.apk build/q25-gpu-mode.zip
