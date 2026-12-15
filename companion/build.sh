#!/bin/bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
jar="$sdk/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
out=../build
mkdir -p "$out" "$tmp/classes"
javac --release 11 -classpath "$jar" -d "$tmp/classes" *.java
d8 --lib "$jar" --min-api 33 --output "$tmp" "$tmp"/classes/local/audio/atmos/*.class
aapt2 compile --dir res -o "$tmp/res.zip"
aapt2 link -I "$jar" --manifest AndroidManifest.xml -o "$tmp/base.apk" "$tmp/res.zip"
zip -qj "$tmp/base.apk" "$tmp/classes.dex"
zipalign -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
key="$out/.atmos-eq.jks"
if [[ ! -f "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -alias debug \
        -keyalg RSA -validity 3650 -dname 'CN=Atmos EQ Debug'
fi
apksigner sign --ks "$key" --ks-pass pass:android --v4-signing-enabled false \
    --out "$tmp/AtmosEQ.apk" "$tmp/aligned.apk"
apksigner verify "$tmp/AtmosEQ.apk"
aapt2 dump permissions "$tmp/AtmosEQ.apk"
mv "$tmp/AtmosEQ.apk" "$out/"
