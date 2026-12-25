#!/bin/sh
# Build + sign the SDV UI Scale Xposed module -> out/sdv-uiscale.apk
set -e
cd "$(dirname "$0")"
SDK=~/Library/Android/sdk; BT=$SDK/build-tools/37.0.0; JAR=$SDK/platforms/android-34/android.jar
command rm -rf build out; mkdir -p build/stubs build/classes build/res out
javac -nowarn -source 11 -target 11 -cp "$JAR" -d build/stubs $(find stubs -name '*.java') 2>&1 | grep -v -E "^warning|^Note|bootstrap" || true
javac -nowarn -source 11 -target 11 -cp "$JAR:build/stubs" -d build/classes $(find src -name '*.java') 2>&1 | grep -v -E "^warning|^Note|bootstrap" || true
test -f build/classes/com/q25/sdvuiscale/Hook.class
$BT/d8 --release --min-api 26 --lib "$JAR" --classpath build/stubs --output build $(find build/classes -name '*.class')
$BT/aapt2 compile --dir res -o build/res.zip
$BT/aapt2 link -o build/unsigned.apk -I "$JAR" --manifest AndroidManifest.xml -A assets build/res.zip
(cd build && zip -q -X unsigned.apk classes.dex)
$BT/zipalign -f -P 16 4 build/unsigned.apk build/aligned.apk
$BT/apksigner sign --v4-signing-enabled false --ks ~/Code/q25/keys/q25.keystore --ks-pass pass:android --key-pass pass:android --out out/sdv-uiscale.apk build/aligned.apk 2>/dev/null
command rm -f out/*.idsig
$BT/apksigner verify out/sdv-uiscale.apk 2>/dev/null && echo "built out/sdv-uiscale.apk"
