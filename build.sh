#!/bin/bash
set -e
cd "$(dirname "$0")"
ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}"
BT="$ANDROID_SDK_ROOT/build-tools/35.0.0"
PLATFORM="$ANDROID_SDK_ROOT/platforms/android-35/android.jar"
mkdir -p libs
if [ ! -f libs/api-82.jar ]; then
  curl -fsSL -o libs/api-82.jar https://maven.aliyun.com/repository/public/de/robv/android/xposed/api/82/api-82.jar
fi
rm -rf build && mkdir -p build/classes build/gen build/dex
javac -source 8 -target 8 -encoding UTF-8 -classpath "$PLATFORM:libs/api-82.jar" -d build/classes $(find src -name '*.java')
"$BT/d8" --lib "$PLATFORM" --min-api 26 --output build/dex $(find build/classes -name '*.class')
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PLATFORM" --manifest AndroidManifest.xml --java build/gen build/res.zip
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -u ../unsigned.apk classes.dex)
mkdir -p build/assets && cp assets/xposed_init build/assets/
(cd build/assets && zip -q -u ../unsigned.apk xposed_init)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f keystore.jks ]; then
  keytool -genkeypair -keystore keystore.jks -alias etbooster -keyalg RSA -keysize 2048 -validity 10000 -storepass etbooster123 -keypass etbooster123 -dname "CN=EtBooster Hook" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks keystore.jks --ks-pass pass:etbooster123 --key-pass pass:etbooster123 --out build/EtBoosterHook-v1.1.apk build/aligned.apk
"$BT/apksigner" verify --print-certs build/EtBoosterHook-v1.1.apk | head -5
ls -la build/EtBoosterHook-v1.1.apk
