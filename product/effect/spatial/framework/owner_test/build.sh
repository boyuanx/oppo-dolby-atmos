#!/bin/bash
set -euo pipefail
umask 077
common=$(cd "${1:?Common cross lab}" && pwd)
mkdir -p "${2:?Private output directory}"
out=$(cd "$2" && pwd)
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
ndk=${ANDROID_NDK_HOME:-$sdk/ndk/30.0.14904198}
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin:$PATH"
jar="$sdk/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/lib/arm64-v8a"
aarch64-linux-android35-clang++ -std=c++20 -Wall -Werror -fPIC -shared -static-libstdc++ \
    -idirafter "$common/include" trial.cpp -lbinder_ndk -Wl,-z,defs,-z,max-page-size=16384 \
    -o "$tmp/lib/arm64-v8a/libownerlab.so"
javac --release 11 -classpath "$jar" -d "$tmp" Trial.java
d8 --lib "$jar" --min-api 35 --output "$tmp" "$tmp"/local/audio/ownerlab/*.class
aapt2 link -I "$jar" --manifest AndroidManifest.xml -o "$tmp/base.apk"
(cd "$tmp" && zip -q base.apk classes.dex lib/arm64-v8a/libownerlab.so)
zipalign -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
keytool -genkeypair -keystore "$tmp/lab.jks" -storepass android -alias lab \
    -keyalg RSA -validity 1 -dname 'CN=Disposable OwnerLab'
apksigner sign --ks "$tmp/lab.jks" --ks-pass pass:android --v4-signing-enabled false \
    --out "$out/OwnerLab.apk" "$tmp/aligned.apk"
apksigner verify "$out/OwnerLab.apk"
