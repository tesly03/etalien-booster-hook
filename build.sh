#!/bin/bash
set -e
cd "$(dirname "$0")"
ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}"
BT="$ANDROID_SDK_ROOT/build-tools/35.0.0"
PLATFORM="$ANDROID_SDK_ROOT/platforms/android-35/android.jar"
LIBAPI="libs/libxposed-api-101.0.1.jar"
mkdir -p libs
if [ ! -f "$LIBAPI" ]; then
  curl -fsSL -o libs/api-101.0.1.aar https://repo1.maven.org/maven2/io/github/libxposed/api/101.0.1/api-101.0.1.aar
  unzip -o -q libs/api-101.0.1.aar classes.jar -d libs
  mv libs/classes.jar "$LIBAPI"
fi
rm -rf build && mkdir -p build/classes build/gen build/dex
javac -source 8 -target 8 -encoding UTF-8 -classpath "$PLATFORM:$LIBAPI" -d build/classes $(find src/main/java -name '*.java')
"$BT/d8" --lib "$PLATFORM" --min-api 26 --output build/dex $(find build/classes -name '*.class')
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$PLATFORM" --manifest AndroidManifest.xml --java build/gen build/res.zip
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q -u ../unsigned.apk classes.dex)
(cd src/main/resources && zip -q -u "$OLDPWD/build/unsigned.apk" META-INF/xposed/module.prop META-INF/xposed/java_init.list META-INF/xposed/scope.list)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f keystore.jks ]; then
  keytool -genkeypair -keystore keystore.jks -alias etbooster -keyalg RSA -keysize 2048 -validity 10000 -storepass etbooster123 -keypass etbooster123 -dname "CN=EtBooster Hook" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks keystore.jks --ks-pass pass:etbooster123 --key-pass pass:etbooster123 --out build/EtBoosterHook-v3.0.apk build/aligned.apk
"$BT/apksigner" verify --print-certs build/EtBoosterHook-v3.0.apk | head -5
unzip -l build/EtBoosterHook-v3.0.apk | tail -14
