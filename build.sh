#!/bin/bash
set -eu
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
jar="$sdk/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac --release 11 -classpath "$jar" -d "$tmp" Check.java
d8 --lib "$jar" --min-api 29 --output "$tmp" "$tmp"/local/audio/atmoscheck/*.class
aapt2 link -I "$jar" --manifest AndroidManifest.xml -o "$tmp/base.apk"
zip -qj "$tmp/base.apk" "$tmp/classes.dex"
zipalign -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
keytool -genkeypair -keystore "$tmp/check.jks" -storepass android -alias check -keyalg RSA -validity 3650 -dname CN=AtmosCheck
apksigner sign --ks "$tmp/check.jks" --ks-pass pass:android --out AtmosCheck.apk "$tmp/aligned.apk"
apksigner verify --verbose AtmosCheck.apk
aapt2 dump permissions AtmosCheck.apk
