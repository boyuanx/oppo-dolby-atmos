#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
lab=${1:?Absolute path to local lab}
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
bin="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/darwin-x86_64/bin"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
bash ../runtime/build.sh "$lab"
"$bin/aarch64-linux-android35-clang++" -std=c++17 -DSTORE_WORKER -fno-exceptions -nostdlib++ \
    -isystem "$lab/include" -include "$lab/include/__config_site" worker.cpp ../runtime/interface.cpp \
    "$lab/libc++.so" "$lab/libcodec2_vndk.so" "$lab/libcodec2.so" -ldl -o "$lab/worker"
work=$(mktemp -d "$lab/consumer.XXXXXX")
trap 'rm -rf "$work"' EXIT
jar="$sdk/platforms/android-36/android.jar"
mkdir "$work/assets"
cp "$lab"/{tone,joc,surround}.ec3 "$work/assets/"
javac --release 17 -cp "$jar" -d "$work" Test.java
d8 --lib "$jar" --min-api 35 --output "$work" "$work"/local/audio/storelab/*.class
aapt2 link -I "$jar" --manifest AndroidManifest.xml -A "$work/assets" -o "$work/base.apk"
cd "$work"
zip -q base.apk classes.dex
zipalign -f 4 base.apk aligned.apk
if [ ! -f "$lab/test.jks" ]; then
    keytool -genkeypair -keystore "$lab/test.jks" -storepass android -alias test -keyalg RSA -validity 30 -dname CN=LocalLab
fi
apksigner sign --ks "$lab/test.jks" --ks-pass pass:android --out "$lab/consumer.apk" aligned.apk
apksigner verify "$lab/consumer.apk"
aapt2 dump permissions "$lab/consumer.apk"
